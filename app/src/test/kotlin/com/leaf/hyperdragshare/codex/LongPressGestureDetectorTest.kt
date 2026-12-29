package com.leaf.hyperdragshare.codex

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class LongPressGestureDetectorTest {
    @Test
    fun timeoutStartsCaptureAndKeepsLatestPointerForDrag() {
        val callback = FakeCallback()
        val scheduler = FakeScheduler()
        var now = 0L
        val detector = LongPressGestureDetector(250L, 10f, callback, { now }, scheduler)

        detector.onPointerEvent(MotionEvent.ACTION_DOWN, 10f, 20f, 0L)
        now = 250L
        scheduler.runPending()
        assertEquals(1, callback.longPressCount)
        val id = detector.currentGestureId()
        assertFalse(detector.beginDragging(id))
        detector.afterIntent(id) { assertTrue(detector.beginDragging(id)) }
        now = 2000L
        scheduler.runPending()
        detector.onPointerEvent(MotionEvent.ACTION_MOVE, 30f, 40f, 3200L)
        detector.onPointerEvent(MotionEvent.ACTION_UP, 30f, 40f, 3220L)

        assertEquals(2, callback.dragCount)
        assertEquals(LongPressGestureDetector.State.IDLE, detector.state())
    }

    @Test
    fun movementPastSlopCancelsBeforeTimeout() {
        val callback = FakeCallback()
        val scheduler = FakeScheduler()
        val detector = LongPressGestureDetector(
            500L, 10f, callback, { 0L }, scheduler,
        )

        detector.onPointerEvent(MotionEvent.ACTION_DOWN, 0f, 0f, 0L)
        detector.onPointerEvent(MotionEvent.ACTION_MOVE, 11f, 0f, 10L)
        scheduler.runPending()

        assertEquals(0, callback.longPressCount)
        assertEquals(LongPressGestureDetector.State.IGNORED_UNTIL_UP, detector.state())
    }

    @Test
    fun captureCompletionAfterUpCannotStartDragging() {
        val callback = FakeCallback()
        val scheduler = FakeScheduler()
        val detector = LongPressGestureDetector(
            500L, 10f, callback, { 0L }, scheduler,
        )

        detector.onPointerEvent(MotionEvent.ACTION_DOWN, 0f, 0f, 0L)
        scheduler.runPending()
        val gesture = detector.currentGestureId()
        detector.onPointerEvent(MotionEvent.ACTION_UP, 0f, 0f, 600L)

        assertFalse(detector.beginDragging(gesture))
        assertTrue(callback.cancelledCount > 0)
    }

    private class Press {
        val callback = FakeCallback()
        val timers = FakeScheduler()
        var now = 0L
        val detector = LongPressGestureDetector(250L, 8f, callback, { now }, timers)
        val id: Long get() = detector.currentGestureId()
        fun down() = event(MotionEvent.ACTION_DOWN)
        fun arm() {
            down()
            now += 250L
            timers.runPending()
        }
        fun event(action: Int, dx: Float = 0f, dy: Float = 0f) =
            detector.onPointerEvent(action, 100f + dx, 100f + dy, now)
    }

    @Test
    fun noDirectionCanConfirmAShortPress() {
        for ((dx, dy) in listOf(30f to 0f, -30f to 0f, 0f to 25f, 0f to -25f)) with(Press()) {
            arm()
            var discarded = 0
            detector.afterIntent(id, { discarded++ }) { error("premature confirmation") }
            event(MotionEvent.ACTION_MOVE, dx, dy)
            assertEquals(1, discarded)
            assertFalse(detector.beginDragging(id))
            assertEquals(LongPressGestureDetector.State.IGNORED_UNTIL_UP, detector.state())
        }
    }

    @Test
    fun evenAnEarlyTimerMustWaitUntilTwoSeconds() = with(Press()) {
        arm()
        var count = 0
        detector.afterIntent(id) { count++ }
        now = 1999L
        timers.runPending()
        assertEquals(0, count)
        assertFalse(detector.beginDragging(id))
        now++
        timers.runPending()
        assertEquals(1, count)
        assertTrue(detector.beginDragging(id))
    }

    @Test
    fun delayIsFixedAtDownAndOnlyTheNextPressUsesTheNewSetting() = with(Press()) {
        callback.holdDurationMs = 500L
        down()
        callback.holdDurationMs = 3000L
        assertEquals(250L, timers.delayMs)
        now = 270L
        timers.runPending()
        assertEquals(230L, timers.delayMs)
        detector.afterIntent(id) { assertTrue(detector.beginDragging(id)) }
        now = 499L
        timers.runPending()
        assertFalse(detector.isDragging(id))
        assertEquals(1L, timers.delayMs)
        now = 500L
        timers.runPending()
        assertTrue(detector.isDragging(id))
        event(MotionEvent.ACTION_UP)

        arm()
        assertEquals(2750L, timers.delayMs)
        detector.afterIntent(id) { assertTrue(detector.beginDragging(id)) }
        callback.holdDurationMs = 500L
        now = 2500L
        timers.runPending()
        assertFalse(detector.isDragging(id))
        assertEquals(1000L, timers.delayMs)
        now = 3500L
        timers.runPending()
        assertTrue(detector.isDragging(id))
    }

    @Test
    fun aFrozenTargetAllowsPullingOnlyInTheLastQuarterUpToHalfASecond() {
        for ((duration, earliest) in listOf(500L to 375L, 1200L to 900L, 3000L to 2500L)) {
            with(Press()) {
                callback.holdDurationMs = duration
                arm()
                var discarded = false
                detector.afterIntent(id, { discarded = true }) { error("early movement") }
                now = earliest - 1
                event(MotionEvent.ACTION_MOVE, 12f)
                assertTrue(discarded)
                assertFalse(detector.isCapturing(id))
            }
            with(Press()) {
                callback.holdDurationMs = duration
                arm()
                detector.afterIntent(id) { assertTrue(detector.beginDragging(id)) }
                now = earliest
                event(MotionEvent.ACTION_MOVE, 12f)
                assertTrue(detector.isCapturing(id))
                assertFalse(detector.beginDragging(id))
                now = duration
                timers.runPending()
                assertTrue(detector.isDragging(id))
            }
        }
    }

    @Test
    fun aDelayedTimerCannotAcceptAScrollBeforeContentWasFrozen() = with(Press()) {
        callback.holdDurationMs = 500L
        arm()
        now = 501L
        event(MotionEvent.ACTION_MOVE, 12f)
        assertFalse(detector.isCapturing(id))
        detector.afterIntent(id) { error("used unfrozen content after a scroll") }
        timers.runPending()
        assertFalse(detector.isDragging(id))
    }

    @Test
    fun turningAfterAnEarlyScrollCannotRearmTheHold() = with(Press()) {
        arm()
        event(MotionEvent.ACTION_MOVE, 0f, 15f)
        now = 1900L
        event(MotionEvent.ACTION_MOVE, 100f, 15f)
        now = 2000L
        timers.runPending()
        assertFalse(detector.beginDragging(id))
    }

    @Test
    fun noContentByTheDeadlineRejectsALateResult() = with(Press()) {
        arm()
        now = 3100L
        timers.runPending()
        var discarded = false
        detector.afterIntent(id, { discarded = true }) { error("used late result") }
        assertTrue(discarded)
        assertFalse(detector.beginDragging(id))
    }

    @Test
    fun releaseCancelAndNextContactDiscardDeferredCallbacks() {
        for (action in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_DOWN)) {
            with(Press()) {
                arm()
                var discarded = 0
                val previous = id
                detector.afterIntent(id, { discarded++ }) { error("stale preview") }
                val expired = timers.pending!!
                event(action)
                now = 3100L
                expired.run()
                assertEquals(1, discarded)
                assertFalse(detector.beginDragging(previous))
            }
        }
    }

    @Test
    fun onlyTheMostRecentDeferredPayloadCanBeDelivered() = with(Press()) {
        arm()
        var discarded = 0
        var confirmed = 0
        detector.afterIntent(id, { discarded++ }) { error("replaced payload") }
        detector.afterIntent(id, { discarded++ }) { confirmed++ }
        now = 2000L
        timers.runPending()
        assertEquals(1, discarded)
        assertEquals(1, confirmed)
    }

    @Test
    fun serviceDisconnectionDiscardsTheHoldAndRemovesItsTimer() = with(Press()) {
        arm()
        var discarded = 0
        detector.afterIntent(id, { discarded++ }) { error("stopped") }
        detector.cancel()
        detector.cancel()
        assertEquals(1, discarded)
        assertTrue(timers.pending == null)
        assertEquals(LongPressGestureDetector.State.IDLE, detector.state())
    }

    private class FakeCallback : LongPressGestureDetector.Callback {
        var longPressCount = 0
        var dragCount = 0
        var cancelledCount = 0
        var holdDurationMs = HoldDuration.DEFAULT_MS

        override fun onDown(gestureId: Long, downAt: Long): Long = holdDurationMs

        override fun isLongPressAllowed(): Boolean = true

        override fun onLongPress(gestureId: Long, stableX: Float, stableY: Float) {
            longPressCount++
        }

        override fun onDrag(action: Int, x: Float, y: Float, eventTime: Long) {
            dragCount++
        }

        override fun onGestureCancelled(gestureId: Long) {
            cancelledCount++
        }
    }

    private class FakeScheduler : LongPressGestureDetector.Scheduler {
        var pending: Runnable? = null
        var delayMs = 0L

        override fun postDelayed(runnable: Runnable, delayMillis: Long) {
            pending = runnable
            delayMs = delayMillis
        }

        override fun removeCallbacks(runnable: Runnable) {
            if (pending === runnable) {
                pending = null
            }
        }

        fun runPending() {
            val runnable = pending
            pending = null
            runnable?.run()
        }
    }
}
