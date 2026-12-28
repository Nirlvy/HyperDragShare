package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.leaf.hyperdragshare.codex.HoldDiagnostics.Outcome
import java.util.concurrent.ExecutorService
import kotlin.math.max

/** Coordinates Root pointer events, one node lookup, and optional one-shot screenshot capture. */
internal class AccessibilityContentCaptureSource(
    private val service: DragShareAccessibilityService,
    private val controller: DragShareController,
    private val inputReady: () -> Boolean,
    private val classifierExecutor: ExecutorService,
    private val screenshotter: RegionCapture,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gestureDetector: LongPressGestureDetector
    private val quickDrag: Boolean
    private val holdDrag: Boolean
    private val cardOwner = Any()
    @Volatile private var diagnostic: HoldDiagnostics? = null
    @Volatile private var origin: HoldOrigin? = null
    private fun sameScene() = !quickDrag || origin?.matchesScene(service.sceneGeneration) == true

    private fun canSample(id: Long): Boolean = (!holdDrag && !quickDrag) ||
        origin?.canSample(id, service.sceneGeneration, SystemClock.uptimeMillis()) == true

    fun onWindowChanged(pkg: String?, removedWindow: Int = -1) {
        val held = origin ?: return
        if ((held.leftSource(pkg) || held.lostWindow(removedWindow)) &&
            (gestureDetector.isCapturing(held.id) || gestureDetector.isDragging(held.id))
        ) {
            diagnostic?.mark(held.id, Outcome.SWITCHED)
            gestureDetector.cancelCapture(held.id)
        }
    }

    init {
        val configuration = ViewConfiguration.get(service)
        val settings = DragShareSettings.readLocal(service)
        quickDrag = settings.quickDrag
        holdDrag = settings.holdDrag
        setDebugEnabled(settings.debugEnabled)
        val density = service.resources.displayMetrics.density
        val tolerantTouchSlop = when {
            quickDrag -> 8f * density
            holdDrag -> 10f * density
            else -> max(
                configuration.scaledTouchSlop * 2f,
                density * 16f,
            ) * settings.accessibilityTouchSlopMultiplier()
        }
        gestureDetector = LongPressGestureDetector(
            settings.resolveAccessibilityLongPressTimeoutMillis(
                ViewConfiguration.getLongPressTimeout(),
            ).toLong(),
            tolerantTouchSlop,
            object : LongPressGestureDetector.Callback {
                override fun isLongPressAllowed(): Boolean =
                    service.isAccessibilityCaptureEnabled() &&
                        inputReady()

                override fun onPressStarted(gestureId: Long, downAt: Long) {
                    if (holdDrag || quickDrag) origin = HoldOrigin(gestureId, downAt, service.sceneGeneration)
                }

                override fun onLongPress(gestureId: Long, stableX: Float, stableY: Float) {
                    service.trace("gesture=" + gestureId + " long press accepted")
                    diagnostic?.mark(gestureId, Outcome.LOOKUP)
                    captureAt(gestureId, stableX, stableY, false)
                }

                override fun onDrag(action: Int, x: Float, y: Float, eventTime: Long) {
                    controller.acceptPointerEvent(action, x, y, eventTime, "root")
                }

                override fun onGestureCancelled(gestureId: Long) {
                    PortalCardGuard.release(cardOwner, gestureId)
                    origin = null
                    service.trace("gesture=" + gestureId + " cancelled")
                    screenshotter.cancelAll()
                    controller.cancelActiveSession()
                }
            },
            horizontalDensity = density.takeIf { quickDrag },
            holdDrag = holdDrag,
        )
    }

    fun setDebugEnabled(enabled: Boolean) {
        if ((diagnostic != null) == (holdDrag && enabled)) return
        diagnostic = if (holdDrag && enabled) HoldDiagnostics() else null
        HoldDiagnostics.reset()
    }

    fun onPointerEvent(action: Int, x: Float, y: Float, eventTime: Long) {
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            diagnostic?.finish(gestureDetector.currentGestureId(), action == MotionEvent.ACTION_CANCEL, controller.isActive())
        }
        val before = gestureDetector.state()
        gestureDetector.onPointerEvent(action, x, y, eventTime)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            PortalCardGuard.release(cardOwner)
            origin = null
        }
        val after = gestureDetector.state()
        if (action == MotionEvent.ACTION_DOWN) {
            diagnostic?.start(gestureDetector.currentGestureId(), after == LongPressGestureDetector.State.PENDING_LONG_PRESS)
            service.trace(
                "gesture=" + gestureDetector.currentGestureId() +
                    " pending=" + (after == LongPressGestureDetector.State.PENDING_LONG_PRESS),
            )
        } else if (action == MotionEvent.ACTION_MOVE &&
            (before == LongPressGestureDetector.State.PENDING_LONG_PRESS ||
                (holdDrag && before == LongPressGestureDetector.State.CAPTURING_CONTENT)) &&
            after == LongPressGestureDetector.State.IGNORED_UNTIL_UP
        ) {
            diagnostic?.mark(gestureDetector.currentGestureId(), Outcome.MOVED)
            service.trace(
                "gesture=" + gestureDetector.currentGestureId() + " rejected movement",
            )
        }
    }

    fun cancel() {
        gestureDetector.cancel()
        PortalCardGuard.release(cardOwner)
        screenshotter.cancelAll()
        controller.cancelActiveSession()
    }

    private fun captureAt(gestureId: Long, stableX: Float, stableY: Float, retried: Boolean) {
        try {
            classifierExecutor.execute {
                if (!gestureDetector.isCapturing(gestureId)) return@execute
                if (!canSample(gestureId)) {
                    fail(gestureId, Outcome.UNSTABLE)
                    return@execute
                }
                val selection = service.selectCandidateAt(
                    stableX,
                    stableY,
                    gestureId,
                    origin,
                )
                if (selection == null || selection.candidate == null) {
                    // A protected control is a final rejection, not a transient empty tree.
                    val retry = selection == null && !retried && canSample(gestureId)
                    service.trace("gesture=" + gestureId + " candidate missing retry=" + retry)
                    if (retry) {
                        mainHandler.postDelayed(
                            { captureAt(gestureId, stableX, stableY, true) },
                            50L,
                        )
                    } else {
                        mainHandler.post {
                            fail(gestureId, when {
                                selection != null -> Outcome.EXCLUDED
                                !canSample(gestureId) -> Outcome.UNSTABLE
                                else -> Outcome.NO_TARGET
                            })
                        }
                    }
                    return@execute
                }
                val settings = DragShareSettings.readLocal(service)
                if (!settings.isAccessibilityCaptureMode() || settings.isPaused() ||
                    settings.holdDrag != holdDrag || settings.quickDrag != quickDrag ||
                    !settings.isSharingEnabled(selection.isImage()) ||
                    !AppRule.resolve(settings, selection.candidate.sourcePackage).allows(selection.isImage())
                ) {
                    service.trace("gesture=" + gestureId + " sharing disabled")
                    mainHandler.post { fail(gestureId, Outcome.EXCLUDED) }
                    return@execute
                }
                val candidate = selection.candidate
                val collect = Runnable {
                    mainHandler.post {
                        if (gestureDetector.isCapturing(gestureId) && sameScene() && canSample(gestureId) &&
                            service.isAccessibilityCaptureEnabled()
                        ) {
                            useCandidate(gestureId, stableX, stableY, candidate, selection.tryOcr)
                        } else {
                            fail(gestureId, if (!canSample(gestureId)) Outcome.UNSTABLE else Outcome.DISABLED)
                        }
                    }
                }
                // A horizontal pull gates capture. A long hold gates presentation of an early capture.
                if (holdDrag) collect.run() else gestureDetector.afterIntent(gestureId, work = collect)
            }
        } catch (error: RuntimeException) {
            DragShareLog.w(TAG, "gesture=" + gestureId + " classifier unavailable", error)
            mainHandler.post { gestureDetector.captureFailed(gestureId) }
        }
    }

    private fun fail(id: Long, reason: Outcome) {
        if (!gestureDetector.isCapturing(id)) return
        PortalCardGuard.release(cardOwner, id)
        diagnostic?.mark(id, reason)
        gestureDetector.captureFailed(id)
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
            deliver(gestureId, content, stableX, stableY, false)
            return
        }
        diagnostic?.mark(gestureId, Outcome.IMAGE)
        screenshotter.capture(
            gestureId,
            candidate.bounds,
            object : RegionCapture.Callback {
                override fun onSuccess(completedGestureId: Long, bitmap: Bitmap?) {
                    if (bitmap == null) {
                        mainHandler.post {
                            fail(completedGestureId, Outcome.IMAGE)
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
                    val content = CapturedContent.image(
                        bitmap,
                        candidate.sourcePackage,
                        candidate.bounds,
                        true,
                    )
                    mainHandler.post { deliver(completedGestureId, content, stableX, stableY, tryOcr) }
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
                        fail(completedGestureId, HoldDiagnostics.imageFailure(error))
                    }
                }
            },
        )
    }

    private fun deliver(id: Long, content: CapturedContent?, x: Float, y: Float, tryOcr: Boolean) {
        if (content == null || !gestureDetector.isCapturing(id) || !sameScene()) {
            content?.recycleIfOwned()
            gestureDetector.captureFailed(id)
            return
        }
        if (holdDrag || quickDrag) {
            val frozen = origin?.freeze(
                id, service.sceneGeneration, SystemClock.uptimeMillis(), content.sourcePackage,
            ) == true
            if (!frozen) {
                content.recycleIfOwned()
                fail(id, Outcome.UNSTABLE)
                return
            }
        }
        if (holdDrag) {
            diagnostic?.mark(id, Outcome.HELD)
            service.trace("gesture=$id original content retained kind=${content.kind}")
            synchronized(gestureDetector) {
                if (gestureDetector.isCapturing(id)) PortalCardGuard.claim(cardOwner, id)
            }
            gestureDetector.afterIntent(id, onDiscard = {
                PortalCardGuard.release(cardOwner, id)
                content.recycleIfOwned()
            }) {
                mainHandler.post { present(id, content, x, y, tryOcr) }
            }
        } else {
            present(id, content, x, y, tryOcr)
        }
    }

    // No OCR, staging, overlay, haptic feedback or background lock before intent is confirmed.
    private fun present(id: Long, content: CapturedContent, x: Float, y: Float, tryOcr: Boolean) {
        val bitmap = content.bitmap
        if (!tryOcr || bitmap == null) {
            showCapturedContent(id, content, x, y)
            return
        }
        val settings = DragShareSettings.readLocal(service)
        if (!gestureDetector.isCapturing(id) || !service.isAccessibilityCaptureEnabled() ||
            !settings.imageSharingEnabled || settings.isAccessibilityPackageBlacklisted(content.sourcePackage) ||
            !AppRule.resolve(settings, content.sourcePackage).allows(true)
        ) {
            PortalCardGuard.release(cardOwner, id)
            content.recycleIfOwned()
            return
        }
        if (!settings.textSharingEnabled || !settings.isTargetVisible(DropTools.OCR) ||
            AppRule.resolve(settings, content.sourcePackage) != AppRule.INHERIT
        ) {
            showCapturedContent(id, content, x, y)
            return
        }
        try {
            classifierExecutor.execute {
                if (!gestureDetector.isCapturing(id) || !sameScene()) {
                    PortalCardGuard.release(cardOwner, id)
                    content.recycleIfOwned()
                    return@execute
                }
                val value = runCatching { LocalScanner.recognize(bitmap) }.getOrNull()
                val text = CapturedContent.text(value, content.sourcePackage, content.sourceBounds)
                if (text != null) content.recycleIfOwned()
                mainHandler.post { showCapturedContent(id, text ?: content, x, y) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            PortalCardGuard.release(cardOwner, id)
            content.recycleIfOwned()
            gestureDetector.captureFailed(id)
        }
    }

    private fun showCapturedContent(
        gestureId: Long,
        content: CapturedContent?,
        stableX: Float,
        stableY: Float,
    ) {
        val settings = DragShareSettings.readLocal(service)
        if (content == null || !sameScene() || !service.isAccessibilityCaptureEnabled() ||
            !gestureDetector.isCapturing(gestureId) ||
            !settings.isSharingEnabled(content.isImage()) || settings.quickDrag != quickDrag ||
            settings.holdDrag != holdDrag || !inputReady() ||
            ((holdDrag || quickDrag) && AccessibilityBlacklist.isBlocked(service, settings, content.sourcePackage)) ||
            !AppRule.resolve(settings, content.sourcePackage).allows(content.isImage()) ||
            settings.isAccessibilityPackageBlacklisted(content.sourcePackage) ||
            !gestureDetector.beginDragging(gestureId)
        ) {
            PortalCardGuard.release(cardOwner, gestureId)
            content?.recycleIfOwned()
            return
        }
        controller.show(content, stableX, stableY, settings) { gestureDetector.isDragging(gestureId) }
        // Account for movement during classification without moving the original anchor.
        controller.onRootDragSessionStarted(gestureDetector.latestX(), gestureDetector.latestY())
        synchronized(gestureDetector) {
            if (gestureDetector.isDragging(gestureId) && controller.hasGesture()) {
                PortalCardGuard.claim(cardOwner, gestureId)
            } else PortalCardGuard.release(cardOwner, gestureId)
        }
        diagnostic?.mark(gestureId, when {
            controller.isActive() -> Outcome.SHOWN
            controller.hasGesture() -> Outcome.RULE
            else -> Outcome.OVERLAY
        })
        service.trace("gesture=" + gestureId + " content ready kind=" + content.kind)
    }

    companion object {
        private const val TAG = "DragShare/Accessibility"
    }
}
