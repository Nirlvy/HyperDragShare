package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import java.util.UUID
import kotlin.math.abs

/** One optional image for recognition. No files, previous results or input events in this channel. */
internal object PortalImageBridge {
    const val PROBE = "awaiting_portal_image"
    const val REQUEST = "match_portal_image"
    const val OFFER = "offer_portal_image"
    const val TOKEN = "request"
    const val BITMAP = "bitmap"

    private class Slot(
        val owner: Any,
        val id: Long,
        val pkg: String,
        val bounds: Rect,
        val point: PointF,
        val slop: Float,
        val down: Long,
        val duration: Long,
        val image: Boolean,
        val sameScene: () -> Boolean,
    ) {
        var token: String? = null
        var bitmap: Bitmap? = null
        var sawText = false

        fun accepts(settings: DragShareSettings, now: Long) =
            now - down in 0 until duration && sameScene() &&
                FilenameScan.enabled(settings, pkg, image)

        fun matches(data: Bundle, now: Long): Boolean {
            if (data.getString("source") != pkg || data.getLong("observed", -1) !in down..now) return false
            val p = data.getParcelable("point", PointF::class.java) ?: return false
            val b = data.getParcelable("bounds", Rect::class.java) ?: return false
            // Both providers describe the same view in screen pixels. Merely containing the
            // finger is insufficient: it could be the page, a parent row or a neighbour.
            return abs(p.x - point.x) <= slop && abs(p.y - point.y) <= slop &&
                b.contains(point.x.toInt(), point.y.toInt()) && b.contains(p.x.toInt(), p.y.toInt()) &&
                abs(b.left.toLong() - bounds.left) <= slop && abs(b.top.toLong() - bounds.top) <= slop &&
                abs(b.right.toLong() - bounds.right) <= slop && abs(b.bottom.toLong() - bounds.bottom) <= slop
        }
    }

    class Result(val bitmap: Bitmap?, val sawText: Boolean)
    private var active: Slot? = null

    @Synchronized
    fun begin(
        owner: Any, id: Long, pkg: String, bounds: Rect, point: PointF, slop: Float,
        down: Long, duration: Long, image: Boolean, sameScene: () -> Boolean,
    ) {
        active?.bitmap?.recycle()
        active = Slot(owner, id, pkg, Rect(bounds), point, slop, down, duration, image, sameScene)
    }

    @Synchronized
    fun waiting(settings: DragShareSettings): Boolean {
        val slot = active ?: return false
        return slot.token == null && slot.accepts(settings, SystemClock.uptimeMillis())
    }

    @Synchronized
    fun request(settings: DragShareSettings, data: Bundle): String? {
        val slot = active ?: return null
        val now = SystemClock.uptimeMillis()
        if (slot.token != null || !slot.accepts(settings, now) || !slot.matches(data, now)) return null
        if (!data.getBoolean("image")) {
            if (settings.debugEnabled) slot.sawText = true
            return null
        }
        return UUID.randomUUID().toString().also { slot.token = it }
    }

    // Ownership transfers only on success. The host's original Bitmap never belongs to us.
    @Synchronized
    fun offer(settings: DragShareSettings, token: String?, bitmap: Bitmap?): Boolean {
        val slot = active ?: return false
        if (token == null || token != slot.token || slot.bitmap != null ||
            !slot.accepts(settings, SystemClock.uptimeMillis()) || !usable(bitmap)
        ) return false
        slot.bitmap = bitmap
        return true
    }

    fun usable(bitmap: Bitmap?): Boolean = bitmap != null && !bitmap.isRecycled &&
        bitmap.width >= 128 && bitmap.height >= 128 && bitmap.allocationByteCount in 1..(32 * 1024 * 1024)

    @Synchronized
    fun finish(owner: Any, id: Long): Result? {
        val slot = active ?: return null
        if (slot.owner !== owner || slot.id != id) return null
        active = null
        return Result(slot.bitmap, slot.sawText)
    }

    @Synchronized
    fun cancel(owner: Any, id: Long? = null) {
        val slot = active ?: return
        if (slot.owner !== owner || (id != null && slot.id != id)) return
        active = null
        slot.bitmap?.recycle()
    }
}
