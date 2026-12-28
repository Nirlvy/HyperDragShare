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
    private data class Claim(val owner: Any, val id: Long, val since: Long)
    @Volatile private var current: Claim? = null

    @Synchronized
    fun claim(owner: Any, id: Long, now: Long = SystemClock.elapsedRealtime()) {
        current = Claim(owner, id, now)
    }

    @Synchronized
    fun release(owner: Any, id: Long? = null) {
        val live = current ?: return
        if (owner === live.owner && (id == null || live.id == id)) current = null
    }

    fun active(settings: DragShareSettings, now: Long = SystemClock.elapsedRealtime()): Boolean {
        val live = current ?: return false
        return settings.isAccessibilityCaptureMode() && !settings.isPaused() &&
            now - live.since in 0 until MAX_AGE_MS
    }

    fun shouldSkip(context: Context): Boolean =
        context.contentResolver.call(ImageStagingClient.BASE_URI, METHOD, null, null)
            ?.getBoolean(CLAIMED, false) == true
}
