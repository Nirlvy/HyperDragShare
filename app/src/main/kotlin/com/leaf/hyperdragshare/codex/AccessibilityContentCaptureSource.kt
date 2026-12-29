package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.graphics.PointF
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import com.leaf.hyperdragshare.codex.HoldDiagnostics.Outcome
import java.util.concurrent.ExecutorService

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
    private val cardOwner = Any()
    @Volatile private var diagnostic: HoldDiagnostics? = null
    @Volatile private var origin: HoldOrigin? = null

    private fun canSample(id: Long): Boolean =
        origin?.canSample(id, service.sceneGeneration, SystemClock.uptimeMillis()) == true

    fun onWindowChanged(pkg: String?, id: Int, eventTime: Long) {
        val held = currentHold() ?: return
        held.noteWindow(pkg, id)
        if (!held.leftSource(pkg) || held.dropCheck == HoldOrigin.DropCheck.CANCELLED) return
        held.dropCheck = HoldOrigin.DropCheck.VERIFY_FOCUS
        if (!service.keepAfterNotice(held, id, pkg, eventTime, diagnostic?.traceFor(held.id))) {
            cancelForWindow(held)
        }
    }

    fun onWindowRemoved(id: Int) {
        val held = currentHold() ?: return
        held.forgetWindow(id)
        if (!held.ownsWindow(id)) return
        diagnostic?.traceFor(held.id)?.note(HoldLog.Step.WINDOW_GONE)
        cancelForWindow(held)
    }

    fun onFocusChanged() {
        val held = currentHold() ?: return
        if (held.dropCheck == HoldOrigin.DropCheck.VERIFY_FOCUS && !service.originalStillFocused(held)) {
            diagnostic?.traceFor(held.id)?.note(HoldLog.Step.FOCUS_LOST)
            cancelForWindow(held)
        }
    }

    private fun currentHold() = origin?.takeIf {
        gestureDetector.isCapturing(it.id) || gestureDetector.isDragging(it.id)
    }

    private fun cancelForWindow(held: HoldOrigin) {
        // UP may already have queued delivery and reset the detector during the window read.
        held.dropCheck = HoldOrigin.DropCheck.CANCELLED
        diagnostic?.mark(held.id, Outcome.SWITCHED)
        gestureDetector.cancelCapture(held.id)
    }

    init {
        setDebugEnabled(DragShareSettings.readLocal(service).debugEnabled)
        gestureDetector = LongPressGestureDetector(
            LongPressGestureDetector.PREFETCH_MS,
            10f * service.resources.displayMetrics.density,
            object : LongPressGestureDetector.Callback {
                override fun isLongPressAllowed(): Boolean =
                    service.isAccessibilityCaptureEnabled() &&
                        inputReady()

                override fun onDown(gestureId: Long, downAt: Long): Long? {
                    val settings = DragShareSettings.readLocal(service)
                    val enabled = service.isAccessibilityCaptureEnabled(settings) && inputReady()
                    diagnostic?.start(gestureId, enabled, settings.holdDurationMs, downAt)
                    if (!enabled) return null
                    origin = HoldOrigin(gestureId, downAt, service.sceneGeneration, settings.holdDurationMs)
                    return settings.holdDurationMs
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
                    PortalImageBridge.cancel(cardOwner, gestureId)
                    origin = null
                    service.trace("gesture=" + gestureId + " cancelled")
                    screenshotter.cancelAll()
                    controller.cancelActiveSession()
                }
            },
        )
    }

    fun setDebugEnabled(enabled: Boolean) {
        if ((diagnostic != null) == enabled) return
        diagnostic = if (enabled) HoldDiagnostics() else null
        HoldDiagnostics.reset()
    }

    fun onPointerEvent(action: Int, x: Float, y: Float, eventTime: Long) {
        if (action == MotionEvent.ACTION_MOVE) PortalImageBridge.moved(cardOwner, x, y)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            PortalImageBridge.cancel(cardOwner)
            diagnostic?.finish(gestureDetector.currentGestureId(), action == MotionEvent.ACTION_CANCEL, controller.isActive())
        }
        val before = gestureDetector.state()
        gestureDetector.onPointerEvent(action, x, y, eventTime)
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            PortalCardGuard.release(cardOwner)
            PortalImageBridge.cancel(cardOwner)
            origin = null
        }
        val after = gestureDetector.state()
        if (action == MotionEvent.ACTION_DOWN) {
            service.trace(
                "gesture=" + gestureDetector.currentGestureId() +
                    " pending=" + (after == LongPressGestureDetector.State.PENDING_LONG_PRESS),
            )
        } else if (action == MotionEvent.ACTION_MOVE &&
            (before == LongPressGestureDetector.State.PENDING_LONG_PRESS ||
                before == LongPressGestureDetector.State.CAPTURING_CONTENT) &&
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
        PortalImageBridge.cancel(cardOwner)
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
                var miss = Outcome.NO_TARGET
                var detail: HoldLog.Step? = null
                val selection = service.selectCandidateAt(
                    stableX,
                    stableY,
                    gestureId,
                    origin,
                ) { reason, step ->
                    miss = reason
                    detail = step
                }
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
                            val reason = when {
                                selection?.videoBlocked == true -> Outcome.VIDEO
                                selection != null -> Outcome.EXCLUDED
                                !canSample(gestureId) -> Outcome.UNSTABLE
                                else -> miss
                            }
                            if (reason == Outcome.NO_REGION && gestureDetector.isCapturing(gestureId)) {
                                detail?.let { diagnostic?.traceFor(gestureId)?.note(it) }
                            }
                            fail(gestureId, reason)
                        }
                    }
                    return@execute
                }
                val settings = DragShareSettings.readLocal(service)
                if (settings.isPaused() ||
                    !settings.isSharingEnabled(selection.isImage()) ||
                    !AppRule.resolve(settings, selection.candidate.sourcePackage).allows(selection.isImage())
                ) {
                    service.trace("gesture=" + gestureId + " sharing disabled")
                    mainHandler.post { fail(gestureId, Outcome.EXCLUDED) }
                    return@execute
                }
                val candidate = selection.candidate
                mainHandler.post {
                    if (gestureDetector.isCapturing(gestureId) && canSample(gestureId) &&
                        service.isAccessibilityCaptureEnabled()
                    ) {
                        useCandidate(gestureId, stableX, stableY, candidate, selection.tryOcr, selection.fileScan)
                    } else {
                        fail(gestureId, if (!canSample(gestureId)) Outcome.UNSTABLE else Outcome.DISABLED)
                    }
                }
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
        fileScan: FilenameScan?,
    ) {
        if (candidate.kind == AccessibilityCandidate.Kind.TEXT) {
            service.trace("gesture=" + gestureId + " text captured")
            val content = CapturedContent.text(
                candidate.text,
                candidate.sourcePackage,
                candidate.bounds,
                fileScan?.takeIf {
                    val current = DragShareSettings.readLocal(service)
                    FilenameScan.enabled(current, candidate.sourcePackage) &&
                        !AccessibilityBlacklist.isBlocked(service, current, candidate.sourcePackage)
                },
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
                    if (!gestureDetector.isCapturing(completedGestureId)) {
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

    // The filename is already locked. A slow or unavailable crop never holds up the text menu.
    private fun sampleFileTile(id: Long, scan: FilenameScan) {
        val bounds = scan.bounds ?: return
        screenshotter.capture(id, bounds, object : RegionCapture.Callback {
            override fun onSuccess(gestureId: Long, bitmap: Bitmap?) {
                if (bitmap == null) return onFailure(gestureId, null)
                mainHandler.post {
                    val held = origin
                    if (id != gestureId || held == null || !gestureDetector.isCapturing(id)) {
                        bitmap.recycle()
                    } else if (held.withinSampleWindow(id, service.sceneGeneration, SystemClock.uptimeMillis())) {
                        scan.offer(bitmap)
                    } else {
                        bitmap.recycle()
                        diagnostic?.traceFor(id)?.fileIssue =
                            if (held.matchesScene(service.sceneGeneration)) HoldLog.Step.FILE_LATE
                            else HoldLog.Step.FILE_CHANGED
                    }
                }
            }

            // Keep the text and offer the explicit photo picker instead.
            override fun onFailure(gestureId: Long, error: Throwable?) {
                if (id != gestureId || diagnostic == null) return
                val failure = HoldDiagnostics.imageFailure(error)
                mainHandler.post {
                    val trace = diagnostic?.traceFor(id) ?: return@post
                    trace.fileIssue = HoldLog.Step.FILE_CAPTURE
                    trace.fileFailure = failure
                }
            }
        })
    }

    private fun deliver(id: Long, content: CapturedContent?, x: Float, y: Float, tryOcr: Boolean) {
        if (content == null || !gestureDetector.isCapturing(id)) {
            content?.recycleIfOwned()
            gestureDetector.captureFailed(id)
            return
        }
        val frozen = origin?.freeze(
            id, service.sceneGeneration, SystemClock.uptimeMillis(), content.sourcePackage,
        ) == true
        if (!frozen) {
            content.recycleIfOwned()
            fail(id, Outcome.UNSTABLE)
            return
        }
        diagnostic?.mark(id, Outcome.HELD)
        content.fileScan?.let { sampleFileTile(id, it) }
        service.trace("gesture=$id original content retained kind=${content.kind}")
        val held = origin
        val pkg = content.sourcePackage
        val bounds = content.sourceBounds
        val file = content.fileScan
        val eligible = content.isImage() || file?.allowPortal == true
        val receive = eligible && FilenameScan.enabled(DragShareSettings.readLocal(service), pkg, content.isImage())
        synchronized(gestureDetector) {
            if (gestureDetector.isCapturing(id)) {
                val trace = diagnostic?.traceFor(id)
                PortalCardGuard.claim(cardOwner, id, trace = trace)
                if (receive && held?.id == id && pkg != null && bounds != null &&
                    bounds.contains(x.toInt(), y.toInt())
                ) {
                    // Automatic OCR can produce a different text payload. It keeps the original
                    // cutoff. Only a stable image or filename preview can accept a later result.
                    val receiveFor = held.duration + if (tryOcr) 0L else PORTAL_GRACE_MS
                    PortalImageBridge.begin(
                        cardOwner, id, pkg, bounds, PointF(x, y), 10f * service.resources.displayMetrics.density,
                        held.downAt, receiveFor, content.isImage(), file?.portalBounds, trace,
                    ) { observed ->
                        origin === held && inputReady() && held.permitsPortalPick(service.sceneGeneration, observed)
                    }
                    if (!tryOcr) mainHandler.postAtTime(
                        { PortalImageBridge.expire(cardOwner, id) }, held.downAt + receiveFor,
                    )
                }
                if (content.isImage()) trace?.note(HoldLog.Step.REGION_LOCKED)
            }
        }
        gestureDetector.afterIntent(id, onDiscard = {
            PortalImageBridge.cancel(cardOwner, id)
            PortalCardGuard.release(cardOwner, id)
            content.recycleIfOwned()
        }) {
            mainHandler.post { present(id, content, x, y, tryOcr) }
        }
    }

    // No OCR, staging, overlay, haptic feedback or background lock before intent is confirmed.
    private fun present(id: Long, content: CapturedContent, x: Float, y: Float, tryOcr: Boolean) {
        val portal = if (tryOcr) PortalImageBridge.finish(cardOwner, id) else {
            PortalImageBridge.finish(cardOwner, id) {
                mainHandler.post { receiveAfterPreview(id, content) }
            }
        }
        val alternate = portal?.bitmap
        val scan = content.fileScan
        if (scan?.bounds != null && !scan.hasCrop()) screenshotter.cancelAll()
        if (alternate != null) {
            val latest = DragShareSettings.readLocal(service)
            if (gestureDetector.isCapturing(id) && FilenameScan.enabled(latest, content.sourcePackage, content.isImage()) &&
                !AccessibilityBlacklist.isBlocked(service, latest, content.sourcePackage)
            ) {
                content.preferPortal(alternate)
                diagnostic?.traceFor(id)?.note(HoldLog.Step.PORTAL_BITMAP)
                showCapturedContent(id, content, x, y)
                return
            }
            alternate.recycle()
        } else if (portal != null && gestureDetector.isCapturing(id)) {
            diagnostic?.traceFor(id)?.note(portal.issue)
        }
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
                if (!gestureDetector.isCapturing(id)) {
                    PortalCardGuard.release(cardOwner, id)
                    content.recycleIfOwned()
                    return@execute
                }
                val value = runCatching { LocalScanner.recognize(bitmap) }.getOrNull()
                val text = CapturedContent.text(value, content.sourcePackage, content.sourceBounds)
                if (text != null) content.recycleIfOwned()
                mainHandler.post { showCapturedContent(id, text ?: content, x, y, fromOcr = text != null) }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            PortalCardGuard.release(cardOwner, id)
            content.recycleIfOwned()
            gestureDetector.captureFailed(id)
        }
    }

    private fun receiveAfterPreview(id: Long, content: CapturedContent) {
        val result = PortalImageBridge.finish(cardOwner, id) ?: return
        val trace = diagnostic?.traceFor(id)
        val bitmap = result.bitmap
        if (bitmap == null) {
            trace?.note(result.issue)
            return
        }
        val held = origin
        val settings = DragShareSettings.readLocal(service)
        val rejected = when {
            held?.id != id || !gestureDetector.isDragging(id) -> HoldLog.Step.PORTAL_REJECTED
            !inputReady() || !service.isAccessibilityCaptureEnabled(settings) ||
                !FilenameScan.enabled(settings, content.sourcePackage, content.isImage()) -> HoldLog.Step.PORTAL_DISABLED
            // If there was a notice, the controller's canDrop callback already verifies focus.
            // Also catch a silent switch when a source window id was available at touch-down.
            held.hasSourceWindow && held.dropCheck == HoldOrigin.DropCheck.NORMAL &&
                !service.originalStillFocused(held) -> HoldLog.Step.PORTAL_REJECTED
            !controller.attachScanImage(content, bitmap) { gestureDetector.isDragging(id) } -> HoldLog.Step.PORTAL_REJECTED
            else -> null
        }
        if (rejected != null) {
            bitmap.recycle()
            trace?.note(rejected)
            return
        }
        trace?.note(HoldLog.Step.PORTAL_BITMAP)
        trace?.note(HoldLog.Step.PORTAL_LATE)
    }

    private fun showCapturedContent(
        gestureId: Long,
        content: CapturedContent?,
        stableX: Float,
        stableY: Float,
        fromOcr: Boolean = false,
    ) {
        val settings = DragShareSettings.readLocal(service)
        if (content == null || !service.isAccessibilityCaptureEnabled() ||
            !gestureDetector.isCapturing(gestureId) ||
            !settings.isSharingEnabled(content.isImage()) || !inputReady() ||
            AccessibilityBlacklist.isBlocked(service, settings, content.sourcePackage) ||
            !AppRule.resolve(settings, content.sourcePackage).allows(content.isImage()) ||
            settings.isAccessibilityPackageBlacklisted(content.sourcePackage) ||
            !gestureDetector.beginDragging(gestureId)
        ) {
            PortalImageBridge.cancel(cardOwner, gestureId)
            PortalCardGuard.release(cardOwner, gestureId)
            content?.recycleIfOwned()
            return
        }
        val trace = diagnostic?.traceFor(gestureId)
        if (trace != null) {
            val scan = content.fileScan
            val step = when {
                content.isImage() -> HoldLog.Step.REGION_IMAGE
                scan?.hasPortal == true -> null
                scan != null && FilenameScan.enabled(settings, content.sourcePackage) ->
                    if (scan.hasCrop()) HoldLog.Step.FILE_REGION else HoldLog.Step.FILE_PICK
                fromOcr -> HoldLog.Step.OCR_TEXT
                else -> HoldLog.Step.NODE_TEXT
            }
            if (step != null) trace.note(step)
            if (step == HoldLog.Step.FILE_PICK) trace.note(scan?.unavailable ?: trace.fileIssue, trace.fileFailure)
        }
        // UP may arrive on the input thread while the main thread is preparing the menu.
        controller.show(content, stableX, stableY, settings, trace = trace) {
            gestureDetector.isDragging(gestureId)
        }
        // Account for movement during classification without moving the original anchor.
        // UP clears origin on the input thread before the main thread handles the drop.
        val held = origin?.takeIf { it.id == gestureId }
        controller.onRootDragSessionStarted(gestureDetector.latestX(), gestureDetector.latestY()) {
            gestureDetector.currentGestureId() == gestureId && when (held?.dropCheck) {
                HoldOrigin.DropCheck.NORMAL -> true
                HoldOrigin.DropCheck.VERIFY_FOCUS -> service.originalStillFocused(held)
                HoldOrigin.DropCheck.CANCELLED, null -> false
            }
        }
        synchronized(gestureDetector) {
            if (gestureDetector.isDragging(gestureId) && controller.hasGesture()) {
                PortalCardGuard.claim(cardOwner, gestureId, trace = trace)
            } else {
                PortalImageBridge.cancel(cardOwner, gestureId)
                PortalCardGuard.release(cardOwner, gestureId)
            }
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
        private const val PORTAL_GRACE_MS = 250L
    }
}
