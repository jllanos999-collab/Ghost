package com.ghostdropship.app

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.util.Base64
import android.util.Log
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.math.roundToInt

/** "Ojos híbridos": árbol de accesibilidad compacto + captura de pantalla reducida en Base64. */
class ScreenCaptureManager(private val service: AccessibilityService) {

    companion object {
        private const val TAG = "ScreenCapture"
        const val MAX_WIDTH = 720
        const val JPEG_QUALITY = 65
        private const val MAX_NODES = 140
        private const val MAX_TEXT = 100

        fun screenSize(service: AccessibilityService): Pair<Int, Int> {
            val wm = service.getSystemService(WindowManager::class.java)
            val b = wm.maximumWindowMetrics.bounds
            return b.width() to b.height()
        }
    }

    private class Shot(val b64: String, val origW: Int, val origH: Int, val w: Int, val h: Int)
    private class Tree(val pkg: String, val nodes: List<UiNode>)

    private val shotExecutor = Executors.newSingleThreadExecutor()

    /** Extrae árbol y captura simultáneamente. Nunca lanza: si falla una parte, devuelve la otra. */
    suspend fun capture(): ScreenSnapshot = coroutineScope {
        val shotJob = async { takeScreenshotBase64() }
        val treeJob = async(Dispatchers.Default) { extractTree() }
        val shot = shotJob.await()
        val tree = treeJob.await()

        val (sw, sh) = if (shot != null) shot.origW to shot.origH else screenSize(service)
        ScreenSnapshot(
            packageName = tree.pkg,
            nodes = tree.nodes,
            treeJson = buildTreeJson(tree, sw, sh),
            imageBase64 = shot?.b64,
            screenW = sw,
            screenH = sh,
            imageW = shot?.w ?: 0,
            imageH = shot?.h ?: 0
        )
    }

    // ---------- Árbol UI ----------

    private fun extractTree(): Tree {
        val root = service.rootInActiveWindow ?: return Tree("", emptyList())
        val out = ArrayList<UiNode>()
        try {
            walk(root, out, 0)
        } catch (e: Exception) {
            Log.w(TAG, "Error recorriendo árbol", e)
        } finally {
            recycle(root)
        }
        return Tree(root.packageName?.toString().orEmpty(), out)
    }

    private fun walk(node: AccessibilityNodeInfo, out: MutableList<UiNode>, depth: Int) {
        if (out.size >= MAX_NODES || depth > 60 || !node.isVisibleToUser) return

        val text = node.text?.toString()?.trim().orEmpty().take(MAX_TEXT)
        val desc = node.contentDescription?.toString()?.trim().orEmpty().take(MAX_TEXT)
        val interactive = node.isClickable || node.isEditable || node.isScrollable

        if (text.isNotEmpty() || desc.isNotEmpty() || interactive) {
            val r = Rect()
            node.getBoundsInScreen(r)
            if (r.width() > 0 && r.height() > 0) {
                out.add(
                    UiNode(
                        id = node.viewIdResourceName?.substringAfter(":id/").orEmpty(),
                        text = text,
                        desc = desc,
                        clickable = node.isClickable,
                        editable = node.isEditable,
                        scrollable = node.isScrollable,
                        left = r.left, top = r.top, right = r.right, bottom = r.bottom
                    )
                )
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            try {
                walk(child, out, depth + 1)
            } finally {
                recycle(child)
            }
        }
    }

    private fun buildTreeJson(tree: Tree, w: Int, h: Int): String {
        val obj = JsonObject()
        obj.addProperty("pkg", tree.pkg)
        obj.addProperty("screen_w", w)
        obj.addProperty("screen_h", h)
        val arr = JsonArray()
        for (n in tree.nodes) {
            val o = JsonObject()
            if (n.id.isNotEmpty()) o.addProperty("id", n.id)
            if (n.text.isNotEmpty()) o.addProperty("text", n.text)
            if (n.desc.isNotEmpty()) o.addProperty("desc", n.desc)
            if (n.clickable) o.addProperty("clickable", true)
            if (n.editable) o.addProperty("editable", true)
            if (n.scrollable) o.addProperty("scrollable", true)
            val b = JsonObject()
            b.addProperty("l", n.left); b.addProperty("t", n.top)
            b.addProperty("r", n.right); b.addProperty("b", n.bottom)
            b.addProperty("x", n.cx); b.addProperty("y", n.cy)
            o.add("bounds", b)
            arr.add(o)
        }
        obj.add("nodes", arr)
        return obj.toString()
    }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo) {
        if (Build.VERSION.SDK_INT < 33) {
            try { node.recycle() } catch (_: Exception) {}
        }
    }

    // ---------- Captura de pantalla ----------

    private suspend fun takeScreenshotBase64(): Shot? = suspendCancellableCoroutine { cont ->
        fun finish(value: Shot?) { if (cont.isActive) cont.resume(value) }
        try {
            service.takeScreenshot(
                Display.DEFAULT_DISPLAY,
                shotExecutor,
                object : AccessibilityService.TakeScreenshotCallback {
                    override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                        try {
                            val hw = result.hardwareBuffer
                            val wrapped = Bitmap.wrapHardwareBuffer(hw, result.colorSpace)
                            if (wrapped == null) {
                                hw.close(); finish(null); return
                            }
                            val soft = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                            wrapped.recycle()
                            hw.close()
                            if (soft == null) { finish(null); return }

                            val ow = soft.width
                            val oh = soft.height
                            val scaled = if (ow > MAX_WIDTH) {
                                val nh = (oh * MAX_WIDTH.toFloat() / ow).roundToInt()
                                Bitmap.createScaledBitmap(soft, MAX_WIDTH, nh, true).also { soft.recycle() }
                            } else soft

                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, baos)
                            val w = scaled.width
                            val h = scaled.height
                            scaled.recycle()
                            finish(Shot(Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP), ow, oh, w, h))
                        } catch (e: Exception) {
                            Log.w(TAG, "Error procesando captura", e)
                            finish(null)
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        Log.w(TAG, "takeScreenshot falló: $errorCode")
                        finish(null)
                    }
                }
            )
        } catch (e: Exception) {
            Log.w(TAG, "takeScreenshot lanzó excepción", e)
            finish(null)
        }
    }
}
