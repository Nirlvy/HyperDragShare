package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.ViewConfiguration
import java.util.concurrent.ExecutorService
import kotlin.math.max

/** Coordinates Root pointer events, one node lookup, and optional one-shot screenshot capture. */
internal class AccessibilityContentCaptureSource(
    private val service: DragShareAccessibilityService,
    private val controller: DragShareController,
    private val rootTouchSource: RootTouchSource?,
    private val classifierExecutor: ExecutorService,
    private val screenshotter: AccessibilityScreenshotter,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gestureDetector: LongPressGestureDetector
    private val quickDrag: Boolean
    @Volatile private var sceneAtHold = 0L

    private fun sameScene() = !quickDrag || service.sceneGeneration == sceneAtHold

    init {
        val configuration = ViewConfiguration.get(service)
        val settings = DragShareSettings.readLocal(service)
        quickDrag = settings.quickDrag
        val density = service.resources.displayMetrics.density
        val tolerantTouchSlop = if (settings.quickDrag) 8f * density else max(
            configuration.scaledTouchSlop * 2f,
            service.resources.displayMetrics.density * 16f,
        ) * settings.accessibilityTouchSlopMultiplier()
        gestureDetector = LongPressGestureDetector(
            settings.resolveAccessibilityLongPressTimeoutMillis(
                ViewConfiguration.getLongPressTimeout(),
            ).toLong(),
            tolerantTouchSlop,
            object : LongPressGestureDetector.Callback {
                override fun isLongPressAllowed(): Boolean =
                    service.isAccessibilityCaptureEnabled() &&
                        rootTouchSource != null &&
                        rootTouchSource.isReady()

                override fun onLongPress(gestureId: Long, stableX: Float, stableY: Float) {
                    service.trace("gesture=" + gestureId + " long press accepted")
                    sceneAtHold = service.sceneGeneration
                    captureAt(gestureId, stableX, stableY, false)
                }

                override fun onDrag(action: Int, x: Float, y: Float, eventTime: Long) {
                    controller.acceptPointerEvent(action, x, y, eventTime, "root")
                }

                override fun onGestureCancelled(gestureId: Long) {
                    service.trace("gesture=" + gestureId + " cancelled")
                    screenshotter.cancelAll()
                    controller.cancelActiveSession()
                }
            },
            horizontalDensity = density.takeIf { settings.quickDrag },
        )
    }

    fun onPointerEvent(action: Int, x: Float, y: Float, eventTime: Long) {
        val before = gestureDetector.state()
        gestureDetector.onPointerEvent(action, x, y, eventTime)
        val after = gestureDetector.state()
        if (action == MotionEvent.ACTION_DOWN) {
            service.trace(
                "gesture=" + gestureDetector.currentGestureId() +
                    " pending=" + (after == LongPressGestureDetector.State.PENDING_LONG_PRESS),
            )
        } else if (before == LongPressGestureDetector.State.PENDING_LONG_PRESS &&
            after == LongPressGestureDetector.State.IGNORED_UNTIL_UP
        ) {
            service.trace(
                "gesture=" + gestureDetector.currentGestureId() + " rejected movement",
            )
        }
    }

    fun cancel() {
        gestureDetector.cancel()
        screenshotter.cancelAll()
        controller.cancelActiveSession()
    }

    private fun captureAt(gestureId: Long, stableX: Float, stableY: Float, retried: Boolean) {
        try {
            classifierExecutor.execute {
                if (!gestureDetector.isCapturing(gestureId)) {
                    return@execute
                }
                val selection = service.selectCandidateAt(
                    stableX,
                    stableY,
                    gestureId,
                )
                if (selection == null || selection.candidate == null) {
                    // A protected control is a final rejection, not a transient empty tree.
                    val retry = selection == null && !retried
                    service.trace("gesture=" + gestureId + " candidate missing retry=" + retry)
                    if (retry) {
                        mainHandler.postDelayed(
                            { captureAt(gestureId, stableX, stableY, true) },
                            50L,
                        )
                    } else {
                        mainHandler.post { gestureDetector.captureFailed(gestureId) }
                    }
                    return@execute
                }
                val settings = DragShareSettings.readLocal(service)
                if (!settings.isAccessibilityCaptureMode() || settings.isPaused() ||
                    !settings.isSharingEnabled(selection.isImage()) ||
                    !AppRule.resolve(settings, selection.candidate.sourcePackage).allows(selection.isImage())
                ) {
                    service.trace("gesture=" + gestureId + " sharing disabled")
                    mainHandler.post { gestureDetector.captureFailed(gestureId) }
                    return@execute
                }
                val candidate = selection.candidate
                gestureDetector.afterIntent(gestureId) {
                    mainHandler.post {
                        if (gestureDetector.isCapturing(gestureId) && sameScene() && service.isAccessibilityCaptureEnabled()) {
                            useCandidate(gestureId, stableX, stableY, candidate, selection.tryOcr)
                        }
                    }
                }
            }
        } catch (error: RuntimeException) {
            DragShareLog.w(TAG, "gesture=" + gestureId + " classifier unavailable", error)
            mainHandler.post { gestureDetector.captureFailed(gestureId) }
        }
    }

    private fun useCandidate(
        gestureId: Long,
        stableX: Float,
        stableY: Float,
        candidate: AccessibilityCandidate,
        tryOcr: Boolean,
    ) {
        if (candidate.kind == AccessibilityCandidate.Kind.TEXT) {
            service.trace("gesture=" + gestureId + " text captured")
            val content = CapturedContent.text(
                candidate.text,
                candidate.sourcePackage,
                candidate.bounds,
            )
            showCapturedContent(gestureId, content, stableX, stableY)
            return
        }
        screenshotter.capture(
            gestureId,
            candidate.bounds,
            object : AccessibilityScreenshotter.Callback {
                override fun onSuccess(completedGestureId: Long, bitmap: Bitmap?) {
                    if (bitmap == null) {
                        mainHandler.post {
                            gestureDetector.captureFailed(completedGestureId)
                        }
                        return
                    }
                    service.trace(
                        "gesture=" + completedGestureId + " screenshot captured size=" +
                            bitmap.width + "x" + bitmap.height,
                    )
                    if (!gestureDetector.isCapturing(completedGestureId) || !sameScene()) {
                        bitmap.recycle()
                        return
                    }
                    // AccessibilityScreenshotter delivers the software crop on its worker.
                    // Keep normal pictures as images. Empty recognition preserves the crop.
                    if (tryOcr) {
                        val value = runCatching { LocalScanner.recognize(bitmap) }.getOrNull()
                        val text = CapturedContent.text(value, candidate.sourcePackage, candidate.bounds)
                        if (text != null) {
                            bitmap.recycle()
                            mainHandler.post { showCapturedContent(completedGestureId, text, stableX, stableY) }
                            return
                        }
                    }
                    val content = CapturedContent.image(
                        bitmap,
                        candidate.sourcePackage,
                        candidate.bounds,
                        true,
                    )
                    mainHandler.post {
                        showCapturedContent(completedGestureId, content, stableX, stableY)
                    }
                }

                override fun onFailure(completedGestureId: Long, error: Throwable?) {
                    mainHandler.post {
                        DragShareLog.w(
                            TAG,
                            "gesture=" + completedGestureId + " image capture failed",
                            error,
                        )
                        service.trace(
                            "gesture=" + completedGestureId +
                                " screenshot failed=" +
                                (if (error == null) null else error.javaClass.simpleName),
                        )
                        gestureDetector.captureFailed(completedGestureId)
                    }
                }
            },
        )
    }

    private fun showCapturedContent(
        gestureId: Long,
        content: CapturedContent?,
        stableX: Float,
        stableY: Float,
    ) {
        val settings = DragShareSettings.readLocal(service)
        if (content == null || !sameScene() || !service.isAccessibilityCaptureEnabled() ||
            !settings.isSharingEnabled(content.isImage()) || settings.quickDrag != quickDrag ||
            !AppRule.resolve(settings, content.sourcePackage).allows(content.isImage()) ||
            settings.isAccessibilityPackageBlacklisted(content.sourcePackage) ||
            !gestureDetector.beginDragging(gestureId)
        ) {
            content?.recycleIfOwned()
            return
        }
        controller.show(content, stableX, stableY, settings) { gestureDetector.isDragging(gestureId) }
        // Account for movement during classification without moving the original anchor.
        controller.onRootDragSessionStarted(gestureDetector.latestX(), gestureDetector.latestY())
        service.trace("gesture=" + gestureId + " content ready kind=" + content.kind)
    }

    companion object {
        private const val TAG = "DragShare/Accessibility"
    }
}
