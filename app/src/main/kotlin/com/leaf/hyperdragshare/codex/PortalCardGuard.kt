package com.leaf.hyperdragshare.codex

import android.content.Context
import android.os.SystemClock

/** Local to the module process. The portal can ask only whether to skip its pending float card. */
internal object PortalCardGuard {
    const val METHOD = "is_drag_content_claimed"
    const val CLAIMED = "claimed"
    private const val MAX_AGE_MS = 6_000L

    // A source can be recreated with a gesture counter starting at one. Keep only a token,
    // never a Context, pointer coordinates, a package name or the captured content.
    private data class Claim(val owner: Any, val id: Long, val since: Long, val trace: HoldLog.Trace?)
    @Volatile private var current: Claim? = null

    @Synchronized
    fun claim(owner: Any, id: Long, now: Long = SystemClock.elapsedRealtime(), trace: HoldLog.Trace? = null) {
        current = Claim(owner, id, now, trace)
    }

    @Synchronized
    fun release(owner: Any, id: Long? = null) {
        val live = current ?: return
        if (owner === live.owner && (id == null || live.id == id)) current = null
    }

    fun active(settings: DragShareSettings, now: Long = SystemClock.elapsedRealtime()): Boolean {
        val live = current
        val skip = live != null && settings.isAccessibilityCaptureMode() && !settings.isPaused() &&
            now - live.since in 0 until MAX_AGE_MS
        if (settings.debugEnabled) {
            val decision = if (skip) HoldLog.Step.PORTAL_CARD_SKIPPED else HoldLog.Step.PORTAL_CARD_ALLOWED
            if (live == null) HoldLog.record(decision) else live.trace?.note(decision)
        }
        return skip
    }

    fun shouldSkip(context: Context): Boolean =
        context.contentResolver.call(ImageStagingClient.BASE_URI, METHOD, null, null)
            ?.getBoolean(CLAIMED, false) == true
}
