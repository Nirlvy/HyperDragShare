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

    // Window ids are valid only during this hold. Never infer a window's owner from its type.
    val hasSourceWindow get() = sourceWindow >= 0
    var sourcePane = -1
        private set
    // Preview and menu may be different windows. A later passive menu must not
    // replace the focused preview, and removed ids no longer identify our windows.
    val previewOverlays = mutableSetOf<Int>()
    var portalOverlay = -1
    var portalNeedsTitle = false

    fun noteWindow(pkg: String?, windowId: Int) {
        if (windowId < 0 || ownsWindow(windowId)) return
        forgetWindow(windowId)
        if (source != null && source == pkg) sourcePane = windowId
    }

    fun forgetWindow(windowId: Int) {
        if (windowId == sourcePane) sourcePane = -1
        previewOverlays.remove(windowId)
        if (windowId == portalOverlay) {
            portalOverlay = -1
            portalNeedsTitle = false
        }
    }

    fun trackWindow(gesture: Long, windowId: Int) {
        if (gesture == id && source == null && windowId >= 0) sourceWindow = windowId
    }

    fun ownsWindow(windowId: Int): Boolean = windowId >= 0 && windowId == sourceWindow

    fun matchesScene(scene: Long): Boolean = scene == sceneAtDown

    // Only a pick observed before verified Taplus or preview overlays can finish.
    // An unrelated change leaves a gap. Neither node sampling nor cropping uses it.
    @Volatile private var portalScene = sceneAtDown
    @Volatile private var portalCutoff = Long.MAX_VALUE

    fun retainPortalPick(scene: Long, noticedAt: Long) {
        if (scene != portalScene + 1) return
        portalCutoff = minOf(portalCutoff, noticedAt)
        portalScene = scene
    }

    fun permitsPortalPick(scene: Long, observed: Long?): Boolean =
        scene == portalScene && (observed == null || observed <= portalCutoff)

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
