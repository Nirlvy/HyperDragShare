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
        val alternate: Rect?,
        val trace: HoldLog.Trace?,
        val sameScene: (Long?) -> Boolean,
    ) {
        var token: String? = null
        var acceptedAt: Long? = null
        var bitmap: Bitmap? = null
        var issue = HoldLog.Step.PORTAL_NONE
        var onReady: (() -> Unit)? = null

        fun report(step: HoldLog.Step) {
            issue = step
            trace?.note(step)
        }

        fun accepts(settings: DragShareSettings, now: Long, observed: Long? = acceptedAt): Boolean {
            val reason = when {
                now - down !in 0 until duration -> HoldLog.Step.PORTAL_EXPIRED
                !sameScene(observed) -> HoldLog.Step.PORTAL_REJECTED
                !FilenameScan.enabled(settings, pkg, image) -> HoldLog.Step.PORTAL_DISABLED
                else -> return true
            }
            if (settings.debugEnabled) report(reason)
            return false
        }

        fun matches(data: Bundle, now: Long): Boolean {
            if (data.getString("source") != pkg || data.getLong("observed", -1) !in down..now) return false
            val p = data.getParcelable("point", PointF::class.java) ?: return false
            val b = data.getParcelable("bounds", Rect::class.java) ?: return false
            // Both providers describe the same view in screen pixels. Merely containing the
            // finger is insufficient: it could be the page, a parent row or a neighbour.
            return abs(p.x - point.x) <= slop && abs(p.y - point.y) <= slop &&
                b.contains(point.x.toInt(), point.y.toInt()) && b.contains(p.x.toInt(), p.y.toInt()) &&
                (aligned(b, bounds) || (alternate != null && aligned(b, alternate)))
        }

        private fun aligned(b: Rect, expected: Rect) =
            abs(b.left.toLong() - expected.left) <= slop && abs(b.top.toLong() - expected.top) <= slop &&
                abs(b.right.toLong() - expected.right) <= slop && abs(b.bottom.toLong() - expected.bottom) <= slop
    }

    class Result(val bitmap: Bitmap?, val issue: HoldLog.Step)
    @Volatile private var active: Slot? = null

    @Synchronized
    fun begin(
        owner: Any, id: Long, pkg: String, bounds: Rect, point: PointF, slop: Float,
        down: Long, duration: Long, image: Boolean, alternate: Rect? = null,
        trace: HoldLog.Trace? = null, sameScene: (Long?) -> Boolean,
    ) {
        active?.bitmap?.recycle()
        active = Slot(owner, id, pkg, Rect(bounds), point, slop, down, duration, image, alternate?.let(::Rect), trace, sameScene)
    }

    @Synchronized
    fun waiting(settings: DragShareSettings): Boolean {
        val slot = active ?: return false
        if (settings.debugEnabled) slot.trace?.note(HoldLog.Step.PORTAL_PROBE)
        val waiting = slot.token == null && slot.accepts(settings, SystemClock.uptimeMillis())
        if (waiting && settings.debugEnabled && slot.issue == HoldLog.Step.PORTAL_NONE) {
            slot.issue = HoldLog.Step.PORTAL_UNSUPPORTED
        }
        return waiting
    }

    @Synchronized
    fun request(settings: DragShareSettings, data: Bundle): String? {
        val slot = active ?: return null
        val now = SystemClock.uptimeMillis()
        val observed = data.getLong("observed", -1)
        if (slot.token != null || !slot.accepts(settings, now, observed)) return null
        if (!slot.matches(data, now)) {
            if (settings.debugEnabled && slot.issue != HoldLog.Step.PORTAL_TEXT) slot.report(HoldLog.Step.PORTAL_MISMATCH)
            return null
        }
        if (!data.getBoolean("image")) {
            if (settings.debugEnabled) slot.report(HoldLog.Step.PORTAL_TEXT)
            return null
        }
        if (settings.debugEnabled) {
            slot.issue = HoldLog.Step.PORTAL_PENDING
            slot.trace?.note(HoldLog.Step.PORTAL_MATCH)
        }
        slot.acceptedAt = observed
        return UUID.randomUUID().toString().also { slot.token = it }
    }

    // Ownership transfers only on success. The host's original Bitmap never belongs to us.
    @Synchronized
    fun offer(settings: DragShareSettings, token: String?, bitmap: Bitmap?): Boolean {
        val slot = active ?: return false
        if (token == null || token != slot.token || slot.bitmap != null ||
            !slot.accepts(settings, SystemClock.uptimeMillis())
        ) return false
        if (!usable(bitmap)) {
            if (settings.debugEnabled) slot.report(HoldLog.Step.PORTAL_INVALID)
            return false
        }
        slot.bitmap = bitmap
        if (settings.debugEnabled) slot.trace?.note(HoldLog.Step.PORTAL_RECEIVED)
        // This callback only enqueues a main-thread check. Cancellation still owns the pixels.
        slot.onReady?.invoke()
        return true
    }

    fun usable(bitmap: Bitmap?): Boolean = bitmap != null && !bitmap.isRecycled &&
        bitmap.width >= 128 && bitmap.height >= 128 && bitmap.allocationByteCount in 1..(32 * 1024 * 1024)

    // An actual pull closes the channel on the input thread, before the queued MOVE can
    // open a menu. Keep a bitmap already accepted while stationary, even on an early pull.
    fun moved(owner: Any, x: Float, y: Float) {
        val slot = active ?: return
        if (slot.owner !== owner) return
        val dx = x - slot.point.x
        val dy = y - slot.point.y
        if (dx * dx + dy * dy <= slot.slop * slot.slop) return
        synchronized(this) {
            if (active !== slot || slot.bitmap != null) return
            active = null
            if (slot.issue != HoldLog.Step.PORTAL_NONE) slot.trace?.note(slot.issue)
            slot.trace?.note(HoldLog.Step.PORTAL_MOVED)
        }
    }

    // Atomically take an early result or arm one notification. There is no gap in which
    // a binder offer can arrive between the preview snapshot and installing the callback.
    @Synchronized
    fun finish(owner: Any, id: Long, onReady: (() -> Unit)? = null): Result? {
        val slot = active ?: return null
        if (slot.owner !== owner || slot.id != id) return null
        if (onReady != null && slot.bitmap == null && SystemClock.uptimeMillis() - slot.down < slot.duration) {
            slot.onReady = onReady
            return null
        }
        active = null
        if (slot.onReady != null && slot.bitmap != null && !slot.sameScene(slot.acceptedAt)) {
            slot.bitmap?.recycle()
            return Result(null, HoldLog.Step.PORTAL_REJECTED)
        }
        return Result(slot.bitmap, slot.issue)
    }

    @Synchronized
    fun expire(owner: Any, id: Long) {
        val slot = active ?: return
        if (slot.owner !== owner || slot.id != id || slot.bitmap != null ||
            SystemClock.uptimeMillis() - slot.down < slot.duration
        ) return
        active = null
        slot.trace?.note(slot.issue)
        slot.trace?.note(HoldLog.Step.PORTAL_EXPIRED)
    }

    @Synchronized
    fun cancel(owner: Any, id: Long? = null) {
        val slot = active ?: return
        if (slot.owner !== owner || (id != null && slot.id != id)) return
        active = null
        slot.bitmap?.recycle()
    }
}
