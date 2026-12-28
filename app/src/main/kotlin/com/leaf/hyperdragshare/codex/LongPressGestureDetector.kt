package com.leaf.hyperdragshare.codex

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.max

/** Pure long-press state machine. Content capture is owned by its caller. */
internal class LongPressGestureDetector(
    timeoutMillis: Long,
    touchSlop: Float,
    private val callback: Callback?,
    clock: Clock?,
    scheduler: Scheduler?,
    private val horizontalDensity: Float? = null,
    private val holdDrag: Boolean = false,
) {
    enum class State {
        IDLE,
        PENDING_LONG_PRESS,
        CAPTURING_CONTENT,
        DRAGGING,
        IGNORED_UNTIL_UP,
    }

    interface Callback {
        fun isLongPressAllowed(): Boolean

        fun onPressStarted(gestureId: Long, downAt: Long) {}

        fun onLongPress(gestureId: Long, stableX: Float, stableY: Float)

        fun onDrag(action: Int, x: Float, y: Float, eventTime: Long)

        fun onGestureCancelled(gestureId: Long)
    }

    fun interface Clock {
        fun now(): Long
    }

    interface Scheduler {
        fun postDelayed(runnable: Runnable, delayMillis: Long)

        fun removeCallbacks(runnable: Runnable)
    }

    private val clock: Clock = clock ?: Clock { SystemClock.uptimeMillis() }
    private val scheduler: Scheduler = scheduler
        ?: HandlerScheduler(Handler(Looper.getMainLooper()))
    private val timeoutMillis: Long = max(1L, timeoutMillis)
    private val touchSlop: Float = max(0f, touchSlop)
    private var timeoutRunnable: Runnable? = null

    // Horizontal mode defers capture until the pull. Hold mode defers preview of the
    // original snapshot until the deadline and must release it on every cancellation.
    private var armedX = 0f
    private var armedY = 0f
    private var downAt = 0L
    private var confirmed = false
    private var deferred: Runnable? = null
    private var discardDeferred: (() -> Unit)? = null
    private var expiry: Runnable? = null
    private val needsConfirmation = horizontalDensity != null || holdDrag

    private var state = State.IDLE
    private var gestureId: Long = 0
    private var downX = 0f
    private var downY = 0f
    private var latestX = 0f
    private var latestY = 0f

    constructor(
        timeoutMillis: Long,
        touchSlop: Float,
        callback: Callback?,
        horizontalDensity: Float? = null,
        holdDrag: Boolean = false,
    ) : this(
        timeoutMillis,
        touchSlop,
        callback,
        Clock { SystemClock.uptimeMillis() },
        HandlerScheduler(Handler(Looper.getMainLooper())),
        horizontalDensity,
        holdDrag,
    )

    @Synchronized
    fun onPointerEvent(action: Int, x: Float, y: Float, eventTime: Long) {
        if (!x.isFinite() || !y.isFinite()) {
            return
        }
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                cancelCurrentLocked()
                gestureId++
                downAt = clock.now()
                downX = x
                downY = y
                latestX = x
                latestY = y
                if (callback != null && callback.isLongPressAllowed()) {
                    state = State.PENDING_LONG_PRESS
                    val id = gestureId
                    callback.onPressStarted(id, downAt)
                    val timer = Runnable { onTimeout(id) }
                    timeoutRunnable = timer
                    scheduler.postDelayed(timer, timeoutMillis)
                } else {
                    state = State.IGNORED_UNTIL_UP
                }
                return
            }
            MotionEvent.ACTION_MOVE -> {
                latestX = x
                latestY = y
                if (state == State.PENDING_LONG_PRESS &&
                    distanceSquared(x, y, downX, downY) > touchSlop * touchSlop
                ) {
                    removeTimeout()
                    state = State.IGNORED_UNTIL_UP
                } else if (state == State.CAPTURING_CONTENT && holdDrag && !confirmed) {
                    // Once the original is frozen, let the user start pulling slightly early.
                    // Only finishHold may confirm it, and UP still discards it before 3 s.
                    val elapsed = clock.now() - downAt
                    val pulling = deferred != null && elapsed >= HOLD_DURATION_MS - PULL_LEAD_MS
                    if (!pulling && elapsed < HOLD_DURATION_MS &&
                        distanceSquared(x, y, downX, downY) > touchSlop * touchSlop
                    ) {
                        rejectGesture()
                        notifyCancelledLocked()
                    }
                } else if (state == State.CAPTURING_CONTENT && horizontalDensity != null && !confirmed) {
                    val dx = abs(x - armedX)
                    val dy = abs(y - armedY)
                    when {
                        clock.now() - downAt >= timeoutMillis + PULL_WINDOW_MS -> rejectGesture()
                        dx >= horizontalDensity * 12f && dx >= dy * 1.6f -> {
                            confirm()
                        }
                        dy >= horizontalDensity * 8f -> rejectGesture()
                    }
                } else if (state == State.DRAGGING && callback != null) {
                    callback.onDrag(action, x, y, eventTime)
                }
                return
            }
            MotionEvent.ACTION_UP -> {
                latestX = x
                latestY = y
                if (state == State.DRAGGING && callback != null) {
                    callback.onDrag(action, x, y, eventTime)
                } else if (state == State.PENDING_LONG_PRESS || state == State.CAPTURING_CONTENT) {
                    notifyCancelledLocked()
                }
                resetConfirmation()
                removeTimeout()
                state = State.IDLE
                return
            }
            MotionEvent.ACTION_CANCEL -> {
                latestX = x
                latestY = y
                if (state != State.IDLE) {
                    notifyCancelledLocked()
                }
                resetConfirmation()
                removeTimeout()
                state = State.IDLE
                return
            }
            else -> return
        }
    }

    /** The continuation must only enqueue work. It may be invoked on the input thread. */
    @Synchronized
    fun afterIntent(id: Long, onDiscard: (() -> Unit)? = null, work: Runnable) {
        if (!isCapturing(id)) {
            onDiscard?.invoke()
        } else if (!needsConfirmation || confirmed) {
            work.run()
        } else {
            discardDeferred?.invoke()
            deferred = work
            discardDeferred = onDiscard
        }
    }

    private fun removeTimeout() {
        timeoutRunnable?.let(scheduler::removeCallbacks)
        timeoutRunnable = null
    }

    private fun confirm() {
        confirmed = true
        expiry?.let(scheduler::removeCallbacks)
        expiry = null
        val next = deferred
        deferred = null
        discardDeferred = null
        next?.run()
    }

    @Synchronized
    private fun finishHold(id: Long) {
        if (!isCapturing(id) || confirmed) return
        if (deferred == null || callback?.isLongPressAllowed() != true) {
            rejectGesture()
            notifyCancelledLocked()
            return
        }
        confirm()
    }

    private fun resetConfirmation() {
        discardDeferred?.invoke()
        discardDeferred = null
        expiry?.let(scheduler::removeCallbacks)
        expiry = null
        confirmed = false
        deferred = null
    }

    private fun rejectGesture() {
        resetConfirmation()
        state = State.IGNORED_UNTIL_UP
    }

    @Synchronized
    private fun expirePull(id: Long) {
        if (isCapturing(id) && !confirmed) rejectGesture()
    }

    @Synchronized
    fun beginDragging(completedGestureId: Long): Boolean {
        if (state != State.CAPTURING_CONTENT || completedGestureId != gestureId ||
            (needsConfirmation && !confirmed)
        ) {
            return false
        }
        state = State.DRAGGING
        return true
    }

    @Synchronized
    fun captureFailed(completedGestureId: Long) {
        if (state == State.CAPTURING_CONTENT && completedGestureId == gestureId) {
            rejectGesture()
        }
    }

    @Synchronized
    fun cancel() = cancelCurrentLocked()

    @Synchronized
    fun cancelCapture(id: Long) {
        if (isCapturing(id) || isDragging(id)) cancelCurrentLocked()
    }

    @Synchronized
    fun state(): State = state

    @Synchronized
    fun currentGestureId(): Long = gestureId

    @Synchronized
    fun isCapturing(expectedGestureId: Long): Boolean =
        state == State.CAPTURING_CONTENT && gestureId == expectedGestureId

    @Synchronized
    fun isDragging(expectedGestureId: Long): Boolean =
        state == State.DRAGGING && gestureId == expectedGestureId

    @Synchronized
    fun latestX(): Float = latestX

    @Synchronized
    fun latestY(): Float = latestY

    @Synchronized
    private fun onTimeout(id: Long) {
        if (state != State.PENDING_LONG_PRESS || id != gestureId) {
            return
        }
        if (callback == null || !callback.isLongPressAllowed()) {
            state = State.IGNORED_UNTIL_UP
            return
        }
        state = State.CAPTURING_CONTENT
        if (holdDrag) {
            val left = HOLD_DURATION_MS - (clock.now() - downAt)
            if (left <= 0) return rejectGesture()
            val timer = Runnable { finishHold(id) }
            expiry = timer
            scheduler.postDelayed(timer, left)
            callback.onLongPress(id, downX, downY)
            return
        }
        if (horizontalDensity != null) {
            val left = timeoutMillis + PULL_WINDOW_MS - (clock.now() - downAt)
            if (left <= 0) return rejectGesture()
            armedX = latestX
            armedY = latestY
            val timer = Runnable { expirePull(id) }
            expiry = timer
            scheduler.postDelayed(timer, left)
        }
        callback.onLongPress(gestureId, latestX, latestY)
    }

    private fun cancelCurrentLocked() {
        resetConfirmation()
        if (state != State.IDLE) {
            notifyCancelledLocked()
        }
        removeTimeout()
        state = State.IDLE
    }

    private fun notifyCancelledLocked() {
        callback?.onGestureCancelled(gestureId)
    }

    private class HandlerScheduler(private val handler: Handler) : Scheduler {
        override fun postDelayed(runnable: Runnable, delayMillis: Long) {
            handler.postDelayed(runnable, delayMillis)
        }

        override fun removeCallbacks(runnable: Runnable) {
            handler.removeCallbacks(runnable)
        }
    }

    companion object {
        const val HOLD_DURATION_MS = 3_000L
        private const val PULL_LEAD_MS = 500L
        private const val PULL_WINDOW_MS = 210L

        private fun distanceSquared(x1: Float, y1: Float, x2: Float, y2: Float): Float {
            val dx = x1 - x2
            val dy = y1 - y2
            return dx * dx + dy * dy
        }
    }
}
