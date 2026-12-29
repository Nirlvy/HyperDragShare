package com.leaf.hyperdragshare.codex

/**
 * Only a result obtained before the native menu may survive that window change.
 * The time limit bounds work on slow trees. The detector owns the frozen payload.
 */
internal class HoldOrigin(
    val id: Long,
    val downAt: Long,
    private val sceneAtDown: Long,
    val duration: Long = HoldDuration.DEFAULT_MS,
) {
    @Volatile private var source: String? = null
    @Volatile private var sourceWindow = -1

    // Main thread only. A pane with no independent focus must not turn into a cross-app drop.
    enum class DropCheck { NORMAL, VERIFY_FOCUS, CANCELLED }
    var dropCheck = DropCheck.NORMAL

    fun trackWindow(gesture: Long, windowId: Int) {
        if (gesture == id && source == null && windowId >= 0) sourceWindow = windowId
    }

    fun ownsWindow(windowId: Int): Boolean = windowId >= 0 && windowId == sourceWindow

    fun matchesScene(scene: Long): Boolean = scene == sceneAtDown

    fun canSample(gesture: Long, scene: Long, now: Long): Boolean =
        source == null && withinSampleWindow(gesture, scene, now)

    fun withinSampleWindow(gesture: Long, scene: Long, now: Long): Boolean =
        gesture == id && matchesScene(scene) && now - downAt in 0..SAMPLE_LIMIT_MS

    // Called on the main thread, in order with window events.
    fun freeze(gesture: Long, scene: Long, now: Long, pkg: String?): Boolean {
        if (pkg.isNullOrBlank() || !canSample(gesture, scene, now)) return false
        source = pkg
        return true
    }

    fun leftSource(pkg: String?): Boolean = !pkg.isNullOrBlank() && source != null && source != pkg

    companion object {
        private const val SAMPLE_LIMIT_MS = 750L
    }
}
