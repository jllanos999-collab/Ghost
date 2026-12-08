package com.ghostdropship.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.random.Random

/** Acciones físicas con variación aleatoria (jitter, duraciones y trayectorias no uniformes). */
class HumanActionExecutor(private val service: AccessibilityService) {

    private fun screen() = ScreenCaptureManager.screenSize(service)

    private suspend fun dispatch(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            fun done(v: Boolean) { if (cont.isActive) cont.resume(v) }
            val ok = try {
                service.dispatchGesture(gesture, object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) = done(true)
                    override fun onCancelled(g: GestureDescription?) = done(false)
                }, null)
            } catch (e: Exception) { false }
            if (!ok) done(false)
        }

    /** Toque con jitter de ±8 px y pulsación de 65–145 ms. */
    suspend fun humanTap(x: Float, y: Float): Boolean {
        val (w, h) = screen()
        val tx = (x + Random.nextInt(-8, 9)).coerceIn(1f, (w - 1).toFloat())
        val ty = (y + Random.nextInt(-8, 9)).coerceIn(1f, (h - 1).toFloat())
        val duration = Random.nextLong(65, 146)
        val path = Path().apply { moveTo(tx, ty); lineTo(tx, ty) }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        return dispatch(g)
    }

    /**
     * direction = hacia dónde quieres avanzar en el contenido:
     * "down" = ver lo de abajo / siguiente video (el dedo sube); "up" = lo contrario;
     * "right"/"left" análogo en horizontal.
     */
    suspend fun humanScroll(direction: String): Boolean {
        val (w, h) = screen()
        val dir = direction.trim().lowercase()
        fun rf(a: Float, b: Float) = a + Random.nextFloat() * (b - a)

        val sx: Float; val sy: Float; val ex: Float; val ey: Float
        when (dir) {
            "up" -> {
                sx = w * rf(0.45f, 0.60f); sy = h * rf(0.28f, 0.36f)
                ex = sx + w * rf(-0.05f, 0.05f); ey = h * rf(0.68f, 0.76f)
            }
            "left" -> { // contenido hacia la izquierda: el dedo va de izquierda a derecha
                sx = w * rf(0.20f, 0.28f); sy = h * rf(0.45f, 0.60f)
                ex = w * rf(0.72f, 0.80f); ey = sy + h * rf(-0.03f, 0.03f)
            }
            "right" -> {
                sx = w * rf(0.72f, 0.80f); sy = h * rf(0.45f, 0.60f)
                ex = w * rf(0.20f, 0.28f); ey = sy + h * rf(-0.03f, 0.03f)
            }
            else -> { // "down" por defecto
                sx = w * rf(0.45f, 0.60f); sy = h * rf(0.68f, 0.76f)
                ex = sx + w * rf(-0.05f, 0.05f); ey = h * rf(0.28f, 0.36f)
            }
        }
        // Curva leve con punto de control desplazado
        val mx = (sx + ex) / 2f + w * rf(-0.06f, 0.06f)
        val my = (sy + ey) / 2f + h * rf(-0.02f, 0.02f)
        val path = Path().apply { moveTo(sx, sy); quadTo(mx, my, ex, ey) }
        val duration = Random.nextLong(350, 751)
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, duration))
            .build()
        return dispatch(g)
    }

    /** Toca el campo, enfoca y escribe en trozos pequeños con pausas aleatorias. */
    suspend fun humanType(node: AccessibilityNodeInfo?, text: String): Boolean {
        val target = node ?: return false
        target.refresh()
        val r = Rect()
        target.getBoundsInScreen(r)
        if (r.width() > 0 && r.height() > 0) {
            humanTap(r.exactCenterX(), r.exactCenterY())
            delay(Random.nextLong(250, 600))
        }
        target.refresh()
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)

        val chunks = if (text.length <= 160) randomChunks(text) else listOf(text)
        var typed = ""
        for (chunk in chunks) {
            typed += chunk
            if (!setText(target, typed)) return pasteFallback(target, text)
            if (chunks.size > 1) delay(Random.nextLong(45, 150))
        }
        return true
    }

    private fun randomChunks(text: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < text.length) {
            val n = Random.nextInt(1, 5)
            out.add(text.substring(i, minOf(text.length, i + n)))
            i += n
        }
        return out
    }

    private fun setText(node: AccessibilityNodeInfo, value: String): Boolean {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun pasteFallback(node: AccessibilityNodeInfo, text: String): Boolean {
        return try {
            val cm = service.getSystemService(ClipboardManager::class.java)
            cm.setPrimaryClip(ClipData.newPlainText("ghost", text))
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (e: Exception) { false }
    }

    /** Busca el campo editable más pequeño que contiene (x,y); si no hay, el campo con foco de entrada. */
    fun findEditableAt(root: AccessibilityNodeInfo, x: Float?, y: Float?): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var bestArea = Long.MAX_VALUE
        if (x != null && y != null) {
            fun dfs(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 60) return
                if (n.isEditable) {
                    val r = Rect(); n.getBoundsInScreen(r)
                    if (x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) {
                        val a = r.width().toLong() * r.height().toLong()
                        if (a < bestArea) { best = n; bestArea = a }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { dfs(it, depth + 1) }
            }
            dfs(root, 0)
        }
        return best ?: root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
    }

    fun pressBack() = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
    fun pressHome() = service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
}
