package com.leaf.hyperdragshare.codex

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import kotlin.math.max

/** Pure long-press state machine. Content capture is owned by its caller. */
internal class LongPressGestureDetector(
    timeoutMillis: Long,
    touchSlop: Float,
    private val callback: Callback?,
    clock: Clock?,
    scheduler: Scheduler?,
) {
    enum class State {
        IDLE,
        PENDING_LONG_PRESS,
        CAPTURING_CONTENT,
        DRAGGING,
        IGNORED_UNTIL_UP,
    }

    interface Callback {
        /** Snapshot this contact's delay, or return null if capture is disabled. */
        fun onDown(gestureId: Long, downAt: Long): Long?

        fun isLongPressAllowed(): Boolean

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

    // Freeze the original early. Changes to the delay only apply to the next contact.
    private var downAt = 0L
    private var holdDurationMs = HoldDuration.DEFAULT_MS
    private var confirmed = false
    private var deferred: Runnable? = null
    private var discardDeferred: (() -> Unit)? = null
    private var expiry: Runnable? = null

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
    ) : this(
        timeoutMillis,
        touchSlop,
        callback,
        Clock { SystemClock.uptimeMillis() },
        HandlerScheduler(Handler(Looper.getMainLooper())),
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
                val duration = callback?.onDown(gestureId, downAt)
                if (duration != null) {
                    holdDurationMs = duration
                    state = State.PENDING_LONG_PRESS
                    val id = gestureId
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
                } else if (state == State.CAPTURING_CONTENT && !confirmed) {
                    // Once the original is frozen, let the user start pulling slightly early.
                    // Only finishHold may confirm it. UP still discards it before the deadline.
                    val elapsed = clock.now() - downAt
                    val pullLead = minOf(holdDurationMs / 4, MAX_PULL_LEAD_MS)
                    val pulling = deferred != null && elapsed >= holdDurationMs - pullLead
                    if (!pulling && distanceSquared(x, y, downX, downY) > touchSlop * touchSlop) {
                        rejectGesture()
                        notifyCancelledLocked()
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
        } else if (confirmed) {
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
        val remaining = holdDurationMs - (clock.now() - downAt)
        if (remaining > 0L) {
            expiry?.let { scheduler.postDelayed(it, remaining) }
            return
        }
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
    fun beginDragging(completedGestureId: Long): Boolean {
        if (state != State.CAPTURING_CONTENT || completedGestureId != gestureId || !confirmed) {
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
        val left = holdDurationMs - (clock.now() - downAt)
        if (left <= 0) return rejectGesture()
        val timer = Runnable { finishHold(id) }
        expiry = timer
        scheduler.postDelayed(timer, left)
        callback.onLongPress(id, downX, downY)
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
        const val PREFETCH_MS = 250L
        private const val MAX_PULL_LEAD_MS = 500L

        private fun distanceSquared(x1: Float, y1: Float, x2: Float, y2: Float): Float {
            val dx = x1 - x2
            val dy = y1 - y2
            return dx * dx + dy * dy
        }
    }
}
