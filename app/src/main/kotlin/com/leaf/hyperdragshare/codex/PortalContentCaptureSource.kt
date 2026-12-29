package com.leaf.hyperdragshare.codex

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.Bundle
import java.util.concurrent.atomic.AtomicBoolean

/** Taplus 4.2.1. Never consult the previous static sBitmap or initiate a download. */
internal object PortalContentCaptureSource {
    private val sending = AtomicBoolean()
    class Pick(val metadata: Bundle, val bitmap: Bitmap?)

    // A synchronous web image load belongs only to the enclosing onPickImage invocation.
    // Retain neither the service nor the URL across calls.
    private class Invocation(val result: Any, val observed: Long) {
        var accepted = false
        var url: String? = null
        var bitmap: Bitmap? = null
    }
    private val current = ThreadLocal<Invocation>()

    fun <T> duringImage(context: Context?, result: Any, observed: Long, proceed: () -> T): T {
        val previous = current.get()
        val call = Invocation(result, observed)
        current.set(call)
        try {
            val value = proceed()
            if (call.accepted && context != null) send(context, call)
            return value
        } finally {
            if (previous == null) current.remove() else current.set(previous)
        }
    }

    fun accepted(context: Context, result: Any, observed: Long) {
        val call = current.get()
        if (call == null) send(context, Invocation(result, observed))
        else if (call.result === result) call.accepted = true
    }

    fun loaded(url: String?, bitmap: Bitmap?) {
        val call = current.get() ?: return
        if (call.accepted && url != null && bitmap != null) {
            call.url = url
            call.bitmap = bitmap
        }
    }

    @Suppress("DEPRECATION") // The host uses a nullable second element on single-finger presses.
    fun pick(
        result: Any, observed: Long, reportText: Boolean,
        loadedUrl: String? = null, loadedBitmap: Bitmap? = null,
    ): Pick? {
        fun params(type: String, key: String): Bundle? {
            val items = PortalReflect.callMethod(result, "getParams", type) as? Map<*, *>
            return items?.get(key) as? Bundle
        }
        val image = params("image_pick", "image_pick_mode")
        val loaded = if (loadedUrl != null && loadedBitmap != null) {
            val expected = image?.getString("imgUrl")
            val normalized = if (expected?.startsWith("//") == true) "http:$expected" else expected
            loadedBitmap.takeIf { loadedUrl == normalized && PortalImageBridge.usable(it) }
        } else null
        val bitmap = loaded ?: image?.getParcelable("viewBitmap", Bitmap::class.java)
            ?.takeIf(PortalImageBridge::usable)
        val data = when {
            bitmap != null -> image
            reportText -> params("text_pick", "pick_mode")
                ?.takeIf { HoldMediaRegion.isImageFilename(it.getCharSequence("viewContent")?.toString()) }
            else -> null
        } ?: return null
        val token = PortalReflect.callMethod(result, "getInjectorToken") ?: return null
        val pkg = PortalReflect.callMethod(token, "getPkgName") as? String ?: return null
        val point = data.getParcelableArray("touch_points")?.firstOrNull() as? PointF ?: return null
        val bounds = data.getParcelable("view_rect", Rect::class.java) ?: return null
        return Pick(Bundle().apply {
            putString("source", pkg)
            putLong("observed", observed)
            putParcelable("point", PointF(point.x, point.y))
            putParcelable("bounds", Rect(bounds))
            putBoolean("image", bitmap != null)
        }, bitmap)
    }

    private fun send(context: Context, call: Invocation) {
        if (!sending.compareAndSet(false, true)) return
        try {
            Thread({
                try {
                    transfer(context, call)
                } catch (_: Throwable) {
                    // Reflection/linkage failures or shared memory pressure must not crash Taplus.
                } finally {
                    sending.set(false)
                }
            }, "DragShare-PortalImage").start()
        } catch (_: Throwable) {
            // Thread creation itself can fail. Preserve the host's original return value.
            sending.set(false)
        }
    }

    private fun transfer(context: Context, call: Invocation) {
        val resolver = context.contentResolver
        val uri = ImageStagingClient.BASE_URI
        // No metadata, point or content leaves Taplus without a waiting local hold.
        val gate = resolver.call(uri, PortalImageBridge.PROBE, null, null) ?: return
        if (!gate.getBoolean("waiting")) return
        val pick = pick(call.result, call.observed, gate.getBoolean("debug"), call.url, call.bitmap)
            ?: return
        val token = resolver.call(uri, PortalImageBridge.REQUEST, null, pick.metadata)
            ?.getString(PortalImageBridge.TOKEN) ?: return
        val bitmap = pick.bitmap ?: return
        val shared = bitmap.asShared()
        try {
            val extras = Bundle().apply { putParcelable(PortalImageBridge.BITMAP, shared) }
            resolver.call(uri, PortalImageBridge.OFFER, token, extras)
        } finally {
            if (shared !== bitmap) shared.recycle()
        }
    }
}
