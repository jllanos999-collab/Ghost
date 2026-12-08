package com.ghostdropship.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.random.Random

/** Bucle principal: observar → pensar → actuar → pausa humana aleatoria. */
class AgentRunner(private val ctx: Context, private val listener: Listener) {

    interface Listener {
        fun onStatus(text: String)
        fun onStateChanged(state: State)
        /** Oculta/restaura el panel flotante (para capturas y gestos). */
        fun setOverlayGhost(ghost: Boolean)
    }

    enum class State { IDLE, RUNNING, PAUSED_FOR_HUMAN }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var alertJob: Job? = null
    private val storage = ProductStorage(ctx)

    val isRunning: Boolean get() = job?.isActive == true

    fun start(goal: String, provider: Provider, apiKey: String, model: String) {
        if (isRunning) return
        alertJob?.cancel()
        setState(State.RUNNING)
        job = scope.launch {
            try {
                runLoop(goal, AgentBrain(provider, apiKey, model))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("AgentRunner", "Error inesperado", e)
                finish(State.IDLE, "✖ Error inesperado: ${e.message}")
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        alertJob?.cancel()
        setState(State.IDLE)
        status("■ Detenido por el usuario")
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    // ---------- Bucle ----------

    private suspend fun runLoop(goal: String, brain: AgentBrain) {
        val service = GhostAccessibilityService.instance
        if (service == null) {
            finish(State.IDLE, "✖ Activa el Servicio de Accesibilidad en la app.")
            return
        }
        val capture = ScreenCaptureManager(service)
        val executor = HumanActionExecutor(service)
        val history = ArrayDeque<String>()
        var errors = 0
        var sinceReading = 0
        var readingEvery = Random.nextInt(6, 9)
        var saved = 0

        while (currentCoroutineContext().isActive) {
            if (GhostAccessibilityService.instance !== service) {
                finish(State.IDLE, "✖ El servicio de accesibilidad se desconectó.")
                return
            }

            status("👁 Observando pantalla…")
            val snap = withGhost { capture.capture() }

            if (SafetyGuard.isPaymentScreen(snap)) {
                pauseForHuman("Pantalla de pago/tarjeta detectada. Necesito intervención humana.")
                return
            }

            status("🧠 Pensando…")
            val d = try {
                brain.decide(goal, snap, history.toList())
            } catch (e: BrainException) {
                if (e.fatal) { finish(State.IDLE, "✖ ${e.message}"); return }
                errors++
                if (errors >= 5) { finish(State.IDLE, "✖ Demasiados errores seguidos: ${e.message}"); return }
                status("⚠ ${e.message} — reintentando…")
                delay(5000)
                continue
            }
            errors = 0
            status(d.reason.ifBlank { d.action })

            when (d.action) {
                "tap" -> {
                    val x = d.x; val y = d.y
                    if (x == null || y == null) { errors++; status("⚠ La IA no dio coordenadas") }
                    else {
                        if (SafetyGuard.isForbiddenTap(snap, x, y)) {
                            pauseForHuman("Bloqueado: el toque apunta a un botón de pago/gasto.")
                            return
                        }
                        val ok = withGhost { executor.humanTap(x, y) }
                        if (!ok) status("⚠ El toque no se completó")
                    }
                }
                "type" -> {
                    if (SafetyGuard.looksLikeCardData(d.text)) {
                        pauseForHuman("Bloqueado: el texto parece un número de tarjeta.")
                        return
                    }
                    val root = service.rootInActiveWindow
                    val node = root?.let { executor.findEditableAt(it, d.x, d.y) }
                    if (node == null) { errors++; status("⚠ No encontré un campo editable") }
                    else {
                        val ok = withGhost { executor.humanType(node, d.text) }
                        if (!ok) status("⚠ No pude escribir en el campo")
                    }
                }
                "scroll" -> withGhost { executor.humanScroll(d.text.ifBlank { "down" }) }
                "back" -> executor.pressBack()
                "home" -> executor.pressHome()
                "save_product" -> {
                    val p = d.product
                    if (p == null || p.name.isBlank()) { errors++; status("⚠ save_product sin datos") }
                    else {
                        val exported = try { storage.save(p) } catch (e: Exception) {
                            Log.e("AgentRunner", "Error guardando", e); false
                        }
                        saved++
                        status("💾 Guardado: ${p.name} (total sesión: $saved)" +
                            if (exported) "" else " ⚠ no se pudo copiar a Documents")
                    }
                }
                "pause_for_human" -> {
                    pauseForHuman(d.reason.ifBlank { "La IA solicita intervención humana." })
                    return
                }
                "done" -> {
                    finish(State.IDLE, "✔ Tarea completada. ${d.reason}".trim())
                    return
                }
            }

            history.addLast(describe(d))
            while (history.size > 3) history.removeFirst()

            // ---- Pausas humanas aleatorias ----
            sinceReading++
            if (sinceReading >= readingEvery) {
                sinceReading = 0
                readingEvery = Random.nextInt(6, 9)
                status("📖 Pausa de lectura…")
                delay(Random.nextLong(8000, 12001))
            } else {
                delay(Random.nextLong(2500, 6501))
            }
        }
    }

    private fun describe(d: AgentDecision): String {
        val pos = if (d.x != null && d.y != null) "(${d.x.toInt()},${d.y.toInt()})" else ""
        val txt = if (d.text.isNotBlank()) " '${d.text.take(40)}'" else ""
        return "${d.action}$pos$txt — ${d.reason.take(80)}"
    }

    private suspend fun <T> withGhost(block: suspend () -> T): T {
        listener.setOverlayGhost(true)
        try {
            delay(120)
            return block()
        } finally {
            listener.setOverlayGhost(false)
        }
    }

    // ---------- Estado / alerta ----------

    private fun pauseForHuman(msg: String) {
        status("⚠ $msg")
        setState(State.PAUSED_FOR_HUMAN)
        startAlert()
    }

    private fun finish(state: State, msg: String) {
        status(msg)
        setState(state)
    }

    private fun status(t: String) = listener.onStatus(t)
    private fun setState(s: State) = listener.onStateChanged(s)

    private fun startAlert() {
        alertJob?.cancel()
        alertJob = scope.launch(Dispatchers.Default) {
            val tone = try { ToneGenerator(AudioManager.STREAM_ALARM, 100) } catch (e: Exception) { null }
                ?: return@launch
            try {
                repeat(10) {
                    tone.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600)
                    delay(900)
                }
            } finally {
                tone.release()
            }
        }
    }
}
