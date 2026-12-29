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
                captureSource?.onWindowChanged(event.packageName?.toString(), event.windowId)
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
    internal fun keepAfterNotice(held: HoldOrigin, id: Int, own: Boolean, trace: HoldLog.Trace?): Boolean {
        val preview = controller?.isActive() == true
        trace?.note(if (own) HoldLog.Step.OWN_NOTICE else HoldLog.Step.FOREIGN_NOTICE)
        return checkWindows(trace) { current ->
            val announced = current.firstOrNull { id >= 0 && it.id == id }
            if (current.hasOtherForeground(held)) {
                trace?.note(HoldLog.Step.FOCUS_TRANSFER)
                return@checkWindows false
            }
            if (preview && own && announced?.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                trace?.note(HoldLog.Step.OWN_OVERLAY)
                return@checkWindows true
            }
            if (!current.originalFocused(held)) {
                trace?.note(HoldLog.Step.FOCUS_LOST)
                return@checkWindows false
            }
            when (announced?.type) {
                AccessibilityWindowInfo.TYPE_INPUT_METHOD,
                AccessibilityWindowInfo.TYPE_SYSTEM,
                AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> {
                    trace?.note(HoldLog.Step.TRANSIENT)
                    return@checkWindows true
                }
            }
            if (!preview) {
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
        current.originalFocused(held) && !current.hasOtherForeground(held)
    }

    private fun List<AccessibilityWindowInfo>.originalFocused(held: HoldOrigin) = any {
        held.ownsWindow(it.id) && it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused
    }

    private fun List<AccessibilityWindowInfo>.hasOtherForeground(held: HoldOrigin) = any {
        !held.ownsWindow(it.id) &&
            (it.isFocused || (it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive))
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
        onMiss: (Outcome) -> Unit,
    ): AccessibilityCandidateSelector.Selection? {
        if (!isAccessibilityCaptureEnabled()) {
            onMiss(Outcome.DISABLED)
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
            onMiss(Outcome.WINDOW_READ_FAILED)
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
                onMiss(when {
                    budget.exhausted -> Outcome.TREE_LIMIT
                    snapshots.any { it.visible && it.bounds.contains(x.toInt(), y.toInt()) } -> Outcome.NO_REGION
                    else -> Outcome.NO_TARGET
                })
            }
            val candidate = selection?.candidate ?: return selection
            if (candidate.sourcePackage != source) return AccessibilityCandidateSelector.Selection(null)
            trace("gesture=$gestureId selected=${candidate.kind} nodes=${snapshots.size}")
            val fileScan = FilenameScan.forText(
                candidate, snapshots, screen[0], screen[1], density, settings, complete = !budget.exhausted && !budget.incomplete,
            )
            return if (fileScan == null) selection else AccessibilityCandidateSelector.Selection(
                candidate, fileScan = fileScan,
            )
        } catch (error: RuntimeException) {
            onMiss(Outcome.WINDOW_READ_FAILED)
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
