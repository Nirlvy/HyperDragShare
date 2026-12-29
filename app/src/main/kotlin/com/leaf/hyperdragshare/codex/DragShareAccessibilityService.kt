package com.leaf.hyperdragshare.codex

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.view.accessibility.AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
import android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
import android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD
import android.view.accessibility.AccessibilityWindowInfo.TYPE_SYSTEM
import androidx.core.content.ContextCompat
import com.leaf.hyperdragshare.codex.HoldDiagnostics.Outcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Accessibility-mode runtime owner. Events only update window state; capture starts after a long press. */
class DragShareAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val rootReadyReporter: Runnable = object : Runnable {
        override fun run() {
            if (!runtimeStarted || connectedService.get() !== this@DragShareAccessibilityService) return
            val source = rootTouchSource
            val ready = source != null && source.isReady()
            AccessibilityRuntimeStatus.setRootInputReady(ready, source?.hasReceivedDown() == true)
            if (ready != lastReportedRootReady) {
                lastReportedRootReady = ready
                trace("root ready=" + ready)
            }
            if (ready) {
                rootNotReadySince = 0L
                rootRestartCount = 0
            } else {
                val now = SystemClock.uptimeMillis()
                if (rootNotReadySince == 0L) {
                    rootNotReadySince = now
                } else if (now - rootNotReadySince >= ROOT_RETRY_DELAY_MILLIS &&
                    rootRestartCount < MAX_ROOT_RESTARTS &&
                    source != null
                ) {
                    rootRestartCount++
                    HoldLog.record(HoldLog.Step.INPUT_RETRY)
                    rootNotReadySince = now
                    DragShareLog.w(
                        TAG,
                        "restarting unavailable Root input attempt=" + rootRestartCount,
                    )
                    restartInput(source)
                }
            }
            updateRetryAvailability()
            val delay = when {
                ready -> 1_000L
                retriesExhausted() -> ROOT_RETRY_DELAY_MILLIS
                else -> 400L
            }
            mainHandler.postDelayed(this, delay)
        }
    }

    private var settingsObserver: ContentObserver? = null
    private var screenReceiver: BroadcastReceiver? = null

    @Volatile
    private var screenInteractive = true

    @Volatile
    internal var sceneGeneration: Long = 0L
        private set
    private var rootNotReadySince = 0L
    private var rootRestartCount = 0
    private var lastReportedRootReady = false
    private var runtimeStarted = false
    @Volatile private var rootTouchSource: RootTouchSource? = null
    internal var startReader: (RootTouchSource) -> Unit = RootTouchSource::start
    private var controller: DragShareController? = null
    @Volatile private var captureSource: AccessibilityContentCaptureSource? = null
    private var classifierExecutor: ExecutorService? = null
    private var screenshotter: AccessibilityScreenshotter? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        connectedService.get()?.takeUnless { it === this }?.disconnect()
        connectedService = WeakReference(this)
        mutableRetryAvailable.value = false
        AccessibilityTrace.reset(this)
        AccessibilityRuntimeStatus.setConnected(true)
        HoldLog.record(HoldLog.Step.BOUND)
        screenInteractive = isScreenInteractive()
        trace(
            "service connected mode=" +
                DragShareSettings.readLocal(this).contentCaptureMode +
                " interactive=" + screenInteractive +
                " locked=" + isDeviceLocked() +
                " sdk=" + Build.VERSION.SDK_INT,
        )
        registerSettingsObserver()
        registerScreenReceiver()
        applyMode()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && screenReceiver != null && screenInteractive) {
            // Some builds deliver SCREEN_ON while the keyguard is still up, or omit USER_PRESENT.
            // A later window announcement is enough to re-check the lock, without reading any node.
            if (!runtimeStarted && !isDeviceLocked()) startRuntime()
            else if (controller?.hasGesture() == true && isDeviceLocked()) stopRuntime()
        }
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            sceneGeneration++
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                captureSource?.onWindowChanged(event.packageName?.toString(), event.windowId, event.eventTime)
            }
        }
        if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            val changes = event.windowChanges
            if (changes and AccessibilityEvent.WINDOWS_CHANGE_REMOVED != 0) {
                captureSource?.onWindowRemoved(event.windowId)
            }
            if (changes and (AccessibilityEvent.WINDOWS_CHANGE_FOCUSED or
                    AccessibilityEvent.WINDOWS_CHANGE_ACTIVE) != 0
            ) {
                captureSource?.onFocusChanged()
            }
        }
    }

    // Only inspect window metadata. The event may announce a pane that has no window
    // in the interactive list, including a non-touchable preview owned by this app.
    internal fun keepAfterNotice(
        held: HoldOrigin, id: Int, pkg: String?, eventTime: Long, trace: HoldLog.Trace?,
    ): Boolean {
        val preview = controller?.isActive() == true
        val own = pkg == packageName
        val portal = pkg == PORTAL_PACKAGE
        val now = SystemClock.uptimeMillis()
        val noticedAt = eventTime.takeIf { it in 1..now } ?: now
        trace?.note(when {
            own -> HoldLog.Step.OWN_NOTICE
            portal -> HoldLog.Step.PORTAL_NOTICE
            else -> HoldLog.Step.FOREIGN_NOTICE
        })
        return checkWindows(trace) { current ->
            val announced = current.firstOrNull { id >= 0 && it.id == id }
            if (own && announced?.type == TYPE_APPLICATION) {
                trace?.note(HoldLog.Step.OWN_ACTIVITY)
                return@checkWindows false
            }
            val ownOverlay = preview && own && announced?.type == TYPE_ACCESSIBILITY_OVERLAY
            if (ownOverlay) {
                held.previewOverlays.add(id)
                trace?.note(HoldLog.Step.OWN_OVERLAY)
                // Without an original id a passive preview alone can stay up, but cannot authorize a drop.
                if (!held.hasSourceWindow && current.size == 1 && !current.single().isFocused) {
                    return@checkWindows true
                }
            }
            // A pane id can be absent, point to a passive layer, or come from our preview above a card.
            // Distinguish the known card from other system dialogs on every recheck.
            val portalOverlay = portal && announced?.type == TYPE_SYSTEM
            val card = if (portalOverlay || (portal && announced == null) || (own && preview)) {
                current.singleOrNull { it.isFocused }?.takeIf { (!portalOverlay || it !== announced) && it.isPortalCard() }
            } else null
            if (card != null) {
                if (card.id != held.portalOverlay) {
                    held.portalOverlay = card.id
                    held.portalNeedsTitle = true
                }
            } else if (portalOverlay && current.none {
                    it.id == held.portalOverlay && it.type == TYPE_SYSTEM && it.isFocused
                }
            ) {
                held.portalOverlay = id
                held.portalNeedsTitle = false
                trace?.note(HoldLog.Step.PORTAL_OVERLAY)
            }
            if (!current.retainsSource(held, trace)) return@checkWindows false
            if ((ownOverlay && id in held.previewOverlays) || (portal && (portalOverlay || card != null))) {
                held.retainPortalPick(sceneGeneration, noticedAt)
            }
            if (ownOverlay || portalOverlay || card != null) return@checkWindows true
            when (announced?.type) {
                TYPE_INPUT_METHOD, TYPE_SYSTEM, TYPE_ACCESSIBILITY_OVERLAY -> {
                    trace?.note(HoldLog.Step.TRANSIENT)
                    return@checkWindows true
                }
            }
            // An early Taplus pane may not have an interactive window at all.
            // Keep only the already frozen content while the original alone owns
            // focus and activity. This grants no overlay identity or image callback.
            if (!preview && (!portal || announced != null || !current.sourceAloneInFront(held))) {
                trace?.note(HoldLog.Step.EARLY_NOTICE)
                return@checkWindows false
            }
            // The source also checks focus at delivery for every retained notice.
            trace?.note(when {
                id < 0 -> HoldLog.Step.PANE_NO_ID
                announced == null -> HoldLog.Step.PANE_UNLISTED
                else -> HoldLog.Step.PANE_PASSIVE
            })
            true
        }
    }

    internal fun originalStillFocused(held: HoldOrigin): Boolean = checkWindows(null) { current ->
        current.retainsSource(held)
    }

    private fun List<AccessibilityWindowInfo>.sourceAloneInFront(held: HoldOrigin): Boolean {
        val front = singleOrNull { it.isFocused || it.isActive } ?: return false
        return front.isFocused && front.isActive && front.type == TYPE_APPLICATION && held.ownsWindow(front.id)
    }

    // Portal 4.2.1. Compare the window metadata in place, never store or log the title.
    private fun AccessibilityWindowInfo.isPortalCard() =
        id >= 0 && type == TYPE_SYSTEM && title?.let { "TaplusMainFloatView".contentEquals(it) } == true

    // Input focus can move to a known overlay while the touched application remains active.
    // Apply the same checks on the initial notice, later focus changes and the actual drop.
    private fun List<AccessibilityWindowInfo>.retainsSource(held: HoldOrigin, trace: HoldLog.Trace? = null): Boolean {
        val original = firstOrNull { held.ownsWindow(it.id) && it.type == TYPE_APPLICATION }
        held.previewOverlays.removeAll { id ->
            none { it.id == id && it.type == TYPE_ACCESSIBILITY_OVERLAY && it.displayId == original?.displayId }
        }
        var overlayFocused = false
        var portalInFront = false
        for (window in this) {
            if (window === original) continue
            if (!window.isFocused && !(window.type == TYPE_APPLICATION && window.isActive)) continue
            if (window.id >= 0 && window.type == TYPE_APPLICATION && window.id == held.sourcePane &&
                !window.isFocused && original?.isFocused == true
            ) {
                trace?.note(HoldLog.Step.SOURCE_PANE)
                continue
            }
            val knownOverlay = when (window.type) {
                TYPE_ACCESSIBILITY_OVERLAY -> window.id in held.previewOverlays && none { it !== window && it.isFocused }
                TYPE_SYSTEM -> window.id == held.portalOverlay && (!held.portalNeedsTitle ||
                    original?.isActive == true && none { it !== window && it.isFocused } && window.isPortalCard())
                else -> false
            }
            if (window.id >= 0 && knownOverlay) {
                if (window.type == TYPE_SYSTEM && held.portalNeedsTitle) trace?.note(HoldLog.Step.PORTAL_CARD)
                // Some systems give the same window both focus and active status. Only a
                // matching Taplus event can identify it here. Never infer ownership from a
                // title alone, and reject another application even if it is currently passive.
                if (window.type == TYPE_SYSTEM && !held.portalNeedsTitle && window.isActive &&
                    original != null && window.layer > original.layer && window.displayId == original.displayId &&
                    none { it !== original && it.type == TYPE_APPLICATION } &&
                    none { it !== window && (it.isFocused || it.isActive) }
                ) {
                    portalInFront = true
                    trace?.note(HoldLog.Step.PORTAL_FRONT)
                }
                overlayFocused = true
                continue
            }
            trace?.note(when (window.type) {
                TYPE_APPLICATION -> HoldLog.Step.OTHER_APPLICATION
                TYPE_SYSTEM -> HoldLog.Step.OTHER_SYSTEM
                TYPE_ACCESSIBILITY_OVERLAY -> HoldLog.Step.OTHER_PREVIEW
                TYPE_INPUT_METHOD -> HoldLog.Step.OTHER_INPUT
                else -> HoldLog.Step.FOCUS_TRANSFER
            })
            trace?.note(HoldLog.Step.FOCUS_TRANSFER)
            return false
        }
        if (!portalInFront && original?.isFocused != true && !(overlayFocused && original?.isActive == true)) {
            trace?.note(HoldLog.Step.FOCUS_LOST)
            return false
        }
        if (overlayFocused && !portalInFront) trace?.note(HoldLog.Step.OVERLAY_FOCUS)
        return true
    }

    private inline fun checkWindows(
        trace: HoldLog.Trace?,
        check: (List<AccessibilityWindowInfo>) -> Boolean,
    ): Boolean {
        if (!screenInteractive || isDeviceLocked()) return false
        var current: List<AccessibilityWindowInfo> = emptyList()
        return try {
            current = windows.orEmpty()
            if (current.isEmpty()) {
                trace?.note(HoldLog.Step.WINDOW_UNREADABLE)
                false
            } else check(current)
        } catch (_: RuntimeException) {
            trace?.note(HoldLog.Step.WINDOW_UNREADABLE)
            false
        } finally {
            current.forEach { recycleWindow(it) }
        }
    }

    override fun onInterrupt() {
        HoldLog.record(HoldLog.Step.INTERRUPT)
        // Android interrupts accessibility feedback, not the authoritative touch stream.
        // Drop work that hasn't been shown yet. A confirmed drag still ends on UP/CANCEL.
        if (controller?.isActive() != true) captureSource?.cancel()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        HoldLog.record(HoldLog.Step.UNBOUND)
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        HoldLog.record(HoldLog.Step.DESTROYED)
        disconnect()
        super.onDestroy()
    }

    private fun disconnect() {
        unregisterSettingsObserver()
        unregisterScreenReceiver()
        stopRuntime()
        if (connectedService.get() === this) {
            connectedService.clear()
            AccessibilityRuntimeStatus.setConnected(false)
        }
    }

    internal fun isAccessibilityCaptureEnabled(
        settings: DragShareSettings = DragShareSettings.readLocal(this),
    ): Boolean {
        return isAccessibilityRuntimeEnabled(settings) &&
            (settings.imageSharingEnabled || settings.textSharingEnabled) &&
            !settings.isPaused() &&
            settings.isAccessibilityRecognitionEnabledForOrientation(
                resources.configuration.orientation,
            )
    }

    private fun isAccessibilityRuntimeEnabled(): Boolean =
        isAccessibilityRuntimeEnabled(DragShareSettings.readLocal(this))

    private fun isAccessibilityRuntimeEnabled(settings: DragShareSettings): Boolean =
        screenInteractive &&
            !isDeviceLocked() &&
            settings.isAccessibilityCaptureMode()

    internal fun selectCandidateAt(
        x: Float,
        y: Float,
        gestureId: Long,
        origin: HoldOrigin?,
        onMiss: (Outcome, HoldLog.Step?) -> Unit,
    ): AccessibilityCandidateSelector.Selection? {
        if (!isAccessibilityCaptureEnabled()) {
            onMiss(Outcome.DISABLED, null)
            trace("gesture=" + gestureId + " selection skipped disabled")
            return null
        }
        val settings = DragShareSettings.readLocal(this)
        // Only the active root can supply the held content. Never look through a blocked foreground.
        val root = try {
            rootInActiveWindow
        } catch (_: RuntimeException) {
            null
        } ?: run {
            onMiss(Outcome.WINDOW_READ_FAILED, null)
            return null
        }
        try {
            val source = root.packageName?.toString()
            if (source.isNullOrBlank() || source == packageName || AppRule.resolve(settings, source) == AppRule.OFF ||
                AccessibilityBlacklist.isBlocked(this, settings, source)
            ) return AccessibilityCandidateSelector.Selection(null)

            origin?.trackWindow(gestureId, root.windowId)
            val budget = TraversalBudget()
            val snapshots = snapshotTree(root, Int.MAX_VALUE, budget)
            if (AccessibilityCandidateSelector.isProtectedControl(
                    snapshots, x, y, settings.accessibilitySkipEditableControls,
                )
            ) {
                trace("gesture=$gestureId skipped protected control")
                return AccessibilityCandidateSelector.Selection(null)
            }
            val screen = screenSize()
            val density = resources.displayMetrics.density
            val buckets = AccessibilityNodeClassifier(density, screen[0], screen[1]).classify(snapshots)
            val selection = QuickDragRegion.select(
                AccessibilityCandidateSelector.select(buckets, x, y),
                snapshots, x, y, screen[0], screen[1], density, settings,
            )
            if (selection == null && settings.debugEnabled) {
                // Use the existing snapshot only. Do not log identifiers, labels or geometry.
                val hits = snapshots.filter { it.visible && it.bounds.contains(x.toInt(), y.toInt()) }
                val smallest = hits.minOfOrNull { it.bounds.width().toLong() * it.bounds.height() }
                when {
                    budget.exhausted -> onMiss(Outcome.TREE_LIMIT, null)
                    smallest == null -> onMiss(Outcome.NO_TARGET, null)
                    else -> onMiss(Outcome.NO_REGION, when {
                        budget.incomplete -> HoldLog.Step.REGION_PARTIAL
                        smallest >= screen[0].toLong() * screen[1] / 2 -> HoldLog.Step.REGION_PAGE
                        hits.none { it.leaf } -> HoldLog.Step.REGION_CONTAINER
                        hits.any { it.leaf && !it.viewId.isNullOrBlank() } -> HoldLog.Step.REGION_TAGGED
                        else -> HoldLog.Step.REGION_BLANK
                    })
                }
            }
            val candidate = selection?.candidate ?: return selection
            if (candidate.sourcePackage != source) return AccessibilityCandidateSelector.Selection(null)
            val complete = !budget.exhausted && !budget.incomplete
            FilenameScan.forIcon(
                candidate, snapshots, screen[0], screen[1], density, settings, complete,
            )?.let {
                trace("gesture=$gestureId selected=${it.candidate?.kind} nodes=${snapshots.size}")
                return it
            }
            trace("gesture=$gestureId selected=${candidate.kind} nodes=${snapshots.size}")
            val fileScan = FilenameScan.forText(
                candidate, snapshots, screen[0], screen[1], density, settings, complete,
            )
            return if (fileScan == null) selection else AccessibilityCandidateSelector.Selection(
                candidate, fileScan = fileScan,
            )
        } catch (error: RuntimeException) {
            onMiss(Outcome.WINDOW_READ_FAILED, null)
            DragShareLog.w(TAG, "gesture=$gestureId window snapshot failed", error)
            return null
        } finally {
            recycleNode(root)
        }
    }

    private fun applyMode() {
        if (isAccessibilityRuntimeEnabled()) {
            startRuntime()
            updateRetryAvailability()
        } else {
            stopRuntime()
        }
    }

    private fun startRuntime() {
        if (runtimeStarted) {
            return
        }
        runtimeStarted = true
        rootNotReadySince = 0L
        rootRestartCount = 0
        lastReportedRootReady = false
        val executor = Executors.newSingleThreadExecutor { runnable ->
            val thread = Thread(runnable, "drag-share-accessibility-classifier")
            thread.isDaemon = true
            thread
        }
        classifierExecutor = executor
        val activeController = DragShareController(
            this,
            OverlayWindowPolicy.accessibility(),
        )
        controller = activeController
        val activeScreenshotter = AccessibilityScreenshotter(this, executor, exactRegion = true)
        screenshotter = activeScreenshotter
        captureSource = AccessibilityContentCaptureSource(
            this,
            activeController,
            { rootTouchSource?.isReady() == true },
            executor,
            activeScreenshotter,
        )
        startInput()
        mainHandler.removeCallbacks(rootReadyReporter)
        mainHandler.post(rootReadyReporter)
        DragShareLog.i(TAG, "accessibility runtime started")
        trace("runtime started")
    }

    private fun startInput() {
        val target = captureSource ?: return
        lateinit var input: RootTouchSource
        input = RootTouchSource(applicationContext) { action, x, y, eventTime ->
            if (rootTouchSource === input && captureSource === target) {
                if (action != MotionEvent.ACTION_MOVE) {
                    trace("root action=" + MotionEvent.actionToString(action))
                }
                target.onPointerEvent(action, x, y, eventTime)
            }
        }
        HoldLog.record(HoldLog.Step.INPUT_WAIT)
        rootTouchSource = input
        startReader(input)
    }

    private fun restartInput(source: RootTouchSource) {
        // Invalidate the old callback before stop can emit EOF or CANCEL.
        rootTouchSource = null
        source.stop()
        captureSource?.cancel()
        startInput()
    }

    // Give the last automatic attempt (and each manual attempt) its full connection window.
    private fun retriesExhausted(): Boolean =
        rootRestartCount >= MAX_ROOT_RESTARTS && rootNotReadySince != 0L &&
            SystemClock.uptimeMillis() - rootNotReadySince >= ROOT_RETRY_DELAY_MILLIS

    private fun updateRetryAvailability() {
        if (connectedService.get() !== this) return
        val available = runtimeStarted && retriesExhausted() &&
            AccessibilityRuntimeStatus.input.value.connected && captureSource != null &&
            rootTouchSource?.isReady() == false && isScreenInteractive() &&
            DragShareSettings.readLocal(this).let { isAccessibilityRuntimeEnabled(it) && !it.isPaused() }
        if (available && !mutableRetryAvailable.value) HoldLog.record(HoldLog.Step.INPUT_FAILED)
        mutableRetryAvailable.value = available
    }

    private fun retryCurrentInput(): Boolean {
        updateRetryAvailability()
        val source = rootTouchSource ?: return false
        if (!mutableRetryAvailable.value) return false
        HoldLog.record(HoldLog.Step.INPUT_MANUAL)
        // A click buys one attempt. Only a ready reader resets the automatic retry budget.
        mutableRetryAvailable.value = false
        rootNotReadySince = SystemClock.uptimeMillis()
        restartInput(source)
        mainHandler.removeCallbacks(rootReadyReporter)
        mainHandler.post(rootReadyReporter)
        return true
    }

    private fun stopRuntime() {
        if (connectedService.get() === this) {
            mutableRetryAvailable.value = false
            AccessibilityRuntimeStatus.setRootInputReady(false)
        }
        if (!runtimeStarted && controller == null && rootTouchSource == null) return
        runtimeStarted = false
        rootNotReadySince = 0L
        rootRestartCount = 0
        lastReportedRootReady = false
        mainHandler.removeCallbacks(rootReadyReporter)
        val source = captureSource
        captureSource = null
        source?.cancel()
        val activeScreenshotter = screenshotter
        screenshotter = null
        activeScreenshotter?.close()
        val input = rootTouchSource
        rootTouchSource = null
        input?.stop()
        val executor = classifierExecutor
        classifierExecutor = null
        executor?.shutdownNow()
        val activeController = controller
        controller = null
        activeController?.destroy()
        DragShareLog.i(TAG, "accessibility runtime stopped")
        trace("runtime stopped")
    }

    private fun snapshotTree(
        root: AccessibilityNodeInfo,
        layer: Int,
        budget: TraversalBudget,
    ): List<AccessibilityNodeSnapshot> {
        val snapshots = ArrayList<AccessibilityNodeSnapshot>()
        traverse(root, 0, false, layer, snapshots, budget)
        if (budget.exhausted) {
            DragShareLog.w(TAG, "node traversal budget exhausted nodes=" + budget.nodeCount)
        }
        return snapshots
    }

    private fun traverse(
        node: AccessibilityNodeInfo?,
        depth: Int,
        inheritedWebView: Boolean,
        layer: Int,
        snapshots: MutableList<AccessibilityNodeSnapshot>,
        budget: TraversalBudget,
    ) {
        if (budget.exhausted) return
        if (node == null || depth > MAX_NODE_DEPTH) {
            budget.incomplete = true
            return
        }
        budget.nodeCount++
        if (budget.nodeCount > MAX_NODE_COUNT ||
            SystemClock.uptimeMillis() - budget.startedAt > NODE_BUDGET_MILLIS
        ) {
            budget.exhausted = true
            return
        }
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val className = asString(node.className)
        val insideWebView = inheritedWebView || "android.webkit.WebView" == className
        val childCount = node.childCount
        snapshots.add(
            AccessibilityNodeSnapshot(
                bounds = bounds,
                packageName = asString(node.packageName),
                className = className,
                viewId = node.viewIdResourceName,
                text = if (node.isPassword) null else asString(node.text),
                contentDescription = if (node.isPassword) null else asString(node.contentDescription),
                visible = node.isVisibleToUser,
                editable = node.isEditable,
                password = node.isPassword,
                clickable = node.isClickable,
                longClickable = node.isLongClickable,
                important = node.isImportantForAccessibility,
                leaf = childCount == 0,
                insideWebView = insideWebView,
                depth = depth,
                windowLayer = layer,
                traversalOrder = budget.nodeCount,
            ),
        )
        var index = 0
        while (index < childCount && !budget.exhausted) {
            var child: AccessibilityNodeInfo? = null
            try {
                child = node.getChild(index)
                traverse(child, depth + 1, insideWebView, layer, snapshots, budget)
            } finally {
                recycleNode(child)
            }
            index++
        }
    }

    private fun screenSize(): IntArray {
        val metrics = resources.displayMetrics
        return intArrayOf(metrics.widthPixels, metrics.heightPixels)
    }

    private fun registerSettingsObserver() {
        unregisterSettingsObserver()
        val observer: ContentObserver = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                if (settingsObserver !== this) return
                val settings = DragShareSettings.readLocal(
                    this@DragShareAccessibilityService,
                )
                captureSource?.setDebugEnabled(settings.debugEnabled)
                if (settings.isPaused()) captureSource?.cancel()
                applyMode()
            }
        }
        settingsObserver = observer
        contentResolver.registerContentObserver(
            DragShareSettings.settingsUri(),
            false,
            observer,
        )
    }

    private fun unregisterSettingsObserver() {
        val observer = settingsObserver ?: return
        try {
            contentResolver.unregisterContentObserver(observer)
        } catch (ignored: Throwable) {
            // Service teardown can race the resolver.
        }
        settingsObserver = null
    }

    private fun registerScreenReceiver() {
        if (screenReceiver != null) {
            return
        }
        val receiver: BroadcastReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (screenReceiver !== this) return
                val action = intent?.action
                if (Intent.ACTION_SCREEN_OFF == action) {
                    HoldLog.record(HoldLog.Step.SCREEN_OFF)
                    screenInteractive = false
                    stopRuntime()
                } else if (Intent.ACTION_USER_PRESENT == action ||
                    Intent.ACTION_SCREEN_ON == action
                ) {
                    HoldLog.record(if (action == Intent.ACTION_USER_PRESENT) HoldLog.Step.UNLOCK else HoldLog.Step.SCREEN_ON)
                    screenInteractive = isScreenInteractive()
                    applyMode()
                }
            }
        }
        screenReceiver = receiver
        val filter = IntentFilter()
        filter.addAction(Intent.ACTION_SCREEN_OFF)
        filter.addAction(Intent.ACTION_SCREEN_ON)
        filter.addAction(Intent.ACTION_USER_PRESENT)
        ContextCompat.registerReceiver(
            this,
            receiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    private fun unregisterScreenReceiver() {
        val receiver = screenReceiver ?: return
        try {
            unregisterReceiver(receiver)
        } catch (ignored: Throwable) {
            // Already unregistered during platform shutdown.
        }
        screenReceiver = null
    }

    private fun isScreenInteractive(): Boolean {
        val manager = getSystemService(Context.POWER_SERVICE) as PowerManager?
        return manager == null || manager.isInteractive
    }

    private fun isDeviceLocked(): Boolean {
        val manager = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager?
        return manager != null && manager.isKeyguardLocked
    }

    fun trace(message: String) {
        AccessibilityTrace.record(this, message)
    }

    private class TraversalBudget {
        val startedAt: Long = SystemClock.uptimeMillis()

        var nodeCount: Int = 0

        var exhausted: Boolean = false
        var incomplete: Boolean = false
    }

    companion object {
        private var connectedService = WeakReference<DragShareAccessibilityService>(null)
        private val mutableRetryAvailable = MutableStateFlow(false)
        val retryAvailable: StateFlow<Boolean> = mutableRetryAvailable.asStateFlow()

        /** Invoked by the home screen. Success means a reader was started, not a decoded touch. */
        fun retryInput(): Boolean {
            if (Looper.myLooper() !== Looper.getMainLooper() || !mutableRetryAvailable.value) return false
            val service = connectedService.get() ?: run {
                mutableRetryAvailable.value = false
                return false
            }
            return service.retryCurrentInput()
        }

        private const val TAG = "DragShare/Accessibility"
        private const val MAX_NODE_COUNT = 4_000
        private const val MAX_NODE_DEPTH = 64
        private const val NODE_BUDGET_MILLIS = 120L
        private const val ROOT_RETRY_DELAY_MILLIS = 5_000L
        private const val MAX_ROOT_RESTARTS = 3

        private fun asString(value: CharSequence?): String? =
            if (value == null) null else value.toString()

        @Suppress("DEPRECATION")
        private fun recycleNode(node: AccessibilityNodeInfo?) {
            if (node != null) {
                node.recycle()
            }
        }

        @Suppress("DEPRECATION")
        private fun recycleWindow(window: AccessibilityWindowInfo?) {
            if (window != null) {
                window.recycle()
            }
        }
    }
}
