package com.ghostdropship.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

class OverlayService : Service(), AgentRunner.Listener {

    companion object {
        const val ACTION_STOP = "com.ghostdropship.app.STOP"
        private const val CHANNEL_ID = "ghost_agent"
        private const val NOTIF_ID = 42
    }

    private class Preset(val label: String, val goal: String?)

    private val presets = listOf(
        Preset(
            "🔥 Cazador Viral",
            "Busca productos tendencia en TikTok o Instagram Reels: desplázate por el feed, identifica videos de productos físicos " +
                "con alto engagement (muchos likes, comentarios y compartidos), abre el producto o su enlace, busca un proveedor " +
                "equivalente en AliExpress o Temu (solo navegar y comparar, JAMÁS comprar) y, cuando tengas nombre, enlace y precio " +
                "del proveedor, ejecuta save_product. Repite con el siguiente producto."
        ),
        Preset(
            "🎬 Fábrica CapCut",
            "Abre CapCut, crea un proyecto nuevo con los clips más recientes de la galería, añade un texto de gancho comercial " +
                "en español al inicio, activa los subtítulos automáticos y exporta o guarda el borrador (no publiques nada)."
        ),
        Preset(
            "💬 Soporte DM",
            "Revisa los mensajes sin leer en Instagram, TikTok y WhatsApp y responde únicamente consultas básicas sobre envío y " +
                "precios con un tono amable y breve. Si alguien pide reembolso, se queja, o el tema implica pagos, usa pause_for_human."
        ),
        Preset("✍ Orden Libre", null)
    )

    private var selected = 0
    private lateinit var wm: WindowManager
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var root: LinearLayout
    private lateinit var header: LinearLayout
    private lateinit var selectorBox: LinearLayout
    private lateinit var presetButtons: List<Button>
    private lateinit var etFree: EditText
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var tvStatus: TextView
    private var viewAdded = false

    private lateinit var runner: AgentRunner
    private var wakeLock: PowerManager.WakeLock? = null
    private var state = AgentRunner.State.IDLE

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startAsForeground()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        runner = AgentRunner(this, this)
        buildOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP && ::runner.isInitialized) runner.stop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (::runner.isInitialized) runner.destroy()
        releaseWake()
        if (viewAdded) runCatching { wm.removeView(root) }
        super.onDestroy()
    }

    // ---------- Foreground ----------

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Agente GhostDropship", NotificationManager.IMPORTANCE_LOW)
        )
        val stopIntent = PendingIntent.getService(
            this, 0, Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("GhostDropship activo")
            .setContentText("Panel flotante disponible")
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, android.R.drawable.ic_delete), "STOP", stopIntent
                ).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    // ---------- UI ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radiusDp).toFloat()
    }

    private fun makeButton(label: String, bg: Int, sizeSp: Float = 13f): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = sizeSp
        setTextColor(Color.WHITE)
        background = rounded(bg, 10)
        minHeight = 0; minimumHeight = 0
        setPadding(dp(10), dp(8), dp(10), dp(8))
    }

    private fun buildOverlay() {
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.parseColor("#F2161B22"), 16)
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }

        // Cabecera (arrastrable)
        header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "👻 GhostDropship"
            setTextColor(Color.WHITE); textSize = 14f; setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "✕"; setTextColor(Color.LTGRAY); textSize = 16f
            setPadding(dp(10), dp(2), dp(4), dp(2))
            setOnClickListener { runner.stop(); stopSelf() }
        })
        root.addView(header)

        // Selector de presets + modo libre
        selectorBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        presetButtons = presets.mapIndexed { i, p ->
            makeButton(p.label, Color.parseColor("#2A3140")).also { b ->
                b.setOnClickListener { selected = i; refreshUi() }
                selectorBox.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
            }
        }
        etFree = EditText(this).apply {
            hint = "Escribe tu instrucción…"
            setHintTextColor(Color.GRAY); setTextColor(Color.WHITE); textSize = 13f
            background = rounded(Color.parseColor("#0F1319"), 8)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            maxLines = 4
            imeOptions = EditorInfo.IME_ACTION_DONE
            setRawInputType(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE)
            setOnTouchListener { v, e ->
                if (e.action == MotionEvent.ACTION_DOWN) setPanelFocusable(true)
                false
            }
            setOnEditorActionListener { v, _, _ -> releaseFocus(); true }
        }
        selectorBox.addView(etFree, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        root.addView(selectorBox)

        btnStart = makeButton("▶  Iniciar", Color.parseColor("#2E7D32"), 15f).apply {
            setOnClickListener { onStartClicked() }
        }
        root.addView(btnStart, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        tvStatus = TextView(this).apply {
            setTextColor(Color.parseColor("#B0BEC5")); textSize = 11f
            maxLines = 4; ellipsize = TextUtils.TruncateAt.END
            text = "Listo. Elige un modo e inicia."
        }
        root.addView(tvStatus, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        btnStop = makeButton("■  STOP", Color.parseColor("#D32F2F"), 20f).apply {
            setTypeface(typeface, Typeface.BOLD)
            setOnClickListener { runner.stop() }
        }
        root.addView(btnStop, LinearLayout.LayoutParams(-1, dp(60)).apply { topMargin = dp(8) })

        params = WindowManager.LayoutParams(
            dp(270), WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12); y = dp(90)
        }

        // Arrastrar desde la cabecera
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f
        header.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = params.x; sy = params.y; tx = e.rawX; ty = e.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    params.x = sx + (e.rawX - tx).toInt()
                    params.y = sy + (e.rawY - ty).toInt()
                    runCatching { wm.updateViewLayout(root, params) }
                    true
                }
                else -> false
            }
        }

        wm.addView(root, params)
        viewAdded = true
        refreshUi()
    }

    /** El EditText necesita foco para el teclado: se quita FLAG_NOT_FOCUSABLE solo mientras se escribe. */
    private fun setPanelFocusable(focusable: Boolean) {
        if (!viewAdded) return
        params.flags = if (focusable) params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        else params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        runCatching { wm.updateViewLayout(root, params) }
        if (focusable) {
            etFree.requestFocus()
            etFree.post {
                getSystemService(InputMethodManager::class.java).showSoftInput(etFree, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun releaseFocus() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(etFree.windowToken, 0)
        etFree.clearFocus()
        setPanelFocusable(false)
    }

    private fun refreshUi() {
        val running = state == AgentRunner.State.RUNNING
        selectorBox.visibility = if (running) View.GONE else View.VISIBLE
        btnStart.visibility = if (running) View.GONE else View.VISIBLE
        btnStop.visibility = if (running) View.VISIBLE else View.GONE
        etFree.visibility = if (selected == presets.lastIndex) View.VISIBLE else View.GONE
        presetButtons.forEachIndexed { i, b ->
            b.background = rounded(Color.parseColor(if (i == selected) "#1565C0" else "#2A3140"), 10)
        }
        btnStart.text = if (state == AgentRunner.State.PAUSED_FOR_HUMAN) "▶  Reanudar / Reiniciar" else "▶  Iniciar"
    }

    private fun onStartClicked() {
        releaseFocus()
        val goal = presets[selected].goal ?: etFree.text.toString().trim()
        if (goal.isBlank()) { onStatus("✖ Escribe una instrucción en Orden Libre."); return }
        val provider = Prefs.provider(this)
        val key = Prefs.apiKey(this, provider)
        if (key.isBlank()) { onStatus("✖ Falta la API Key de ${provider.label}. Configúrala en la app."); return }
        if (GhostAccessibilityService.instance == null) {
            onStatus("✖ El Servicio de Accesibilidad está inactivo. Actívalo en la app."); return
        }
        runner.start(goal, provider, key, Prefs.model(this, provider))
    }

    // ---------- AgentRunner.Listener ----------

    override fun onStatus(text: String) {
        if (::tvStatus.isInitialized) tvStatus.text = text
    }

    override fun onStateChanged(state: AgentRunner.State) {
        this.state = state
        if (state == AgentRunner.State.RUNNING) acquireWake() else releaseWake()
        if (viewAdded) refreshUi()
    }

    override fun setOverlayGhost(ghost: Boolean) {
        if (!viewAdded) return
        root.alpha = if (ghost) 0f else 1f
        params.flags = if (ghost) params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        else params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        runCatching { wm.updateViewLayout(root, params) }
    }

    // ---------- WakeLock ----------

    @Suppress("DEPRECATION")
    private fun acquireWake() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "GhostDropship:agent"
        ).apply { acquire(10 * 60 * 60 * 1000L) }
    }

    private fun releaseWake() {
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        wakeLock = null
    }
}
