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
        val detector = LongPressGestureDetector(
            500L, 10f, callback, { 0L }, scheduler,
        )

        detector.onPointerEvent(MotionEvent.ACTION_DOWN, 10f, 20f, 0L)
        scheduler.runPending()
        assertEquals(1, callback.longPressCount)
        assertTrue(detector.beginDragging(detector.currentGestureId()))
        detector.onPointerEvent(MotionEvent.ACTION_MOVE, 30f, 40f, 600L)
        detector.onPointerEvent(MotionEvent.ACTION_UP, 30f, 40f, 620L)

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

    private class Pull {
        val callback = FakeCallback()
        val timers = FakeScheduler()
        var now = 0L
        val detector = LongPressGestureDetector(250L, 8f, callback, { now }, timers, 1f)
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
    fun shortHoldCapturesButRequiresHorizontalMovementBeforeActivating() {
        for (direction in listOf(-1, 1)) with(Pull()) {
            arm()
            assertEquals(1, callback.longPressCount)
            var count = 0
            detector.afterIntent(id) { count++ }
            assertFalse(detector.beginDragging(id))
            event(MotionEvent.ACTION_MOVE, 11f * direction, 2f)
            assertEquals(0, count)
            event(MotionEvent.ACTION_MOVE, 12f * direction, 2f)
            event(MotionEvent.ACTION_MOVE, 18f * direction, 3f)
            assertEquals(1, count)
            assertTrue(detector.beginDragging(id))
            event(MotionEvent.ACTION_UP)
            assertEquals(1, callback.dragCount)
        }
    }

    @Test
    fun horizontalMotionDuringClassificationIsRememberedUntilTheContentArrives() = with(Pull()) {
        arm()
        event(MotionEvent.ACTION_MOVE, 21f)
        now += 350
        timers.runPending()
        var ran = false
        detector.afterIntent(id) { ran = true }
        assertTrue(ran)
        assertTrue(detector.beginDragging(id))
    }

    @Test
    fun verticalScrollCannotBecomeAShareByTurningSidewaysLater() = with(Pull()) {
        arm()
        detector.afterIntent(id) { error("scroll triggered a share") }
        event(MotionEvent.ACTION_MOVE, 5f, 8f)
        event(MotionEvent.ACTION_MOVE, 50f, 9f)
        assertFalse(detector.beginDragging(id))
        assertEquals(LongPressGestureDetector.State.IGNORED_UNTIL_UP, detector.state())
    }

    @Test
    fun nativeHoldWinsIncludingWhenExpiryHandlerRunsLate() {
        for (fire in listOf(true, false)) with(Pull()) {
            arm()
            now = 460L
            if (fire) timers.runPending()
            event(MotionEvent.ACTION_MOVE, 60f)
            assertFalse(detector.beginDragging(id))
            detector.afterIntent(id) { error("long hold triggered a share") }
        }
    }

    @Test
    fun releaseCancelAndNextContactDiscardDeferredTextAndImageCallbacks() {
        for (action in listOf(MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_DOWN)) {
            with(Pull()) {
                arm()
                val first = id
                val staleTimer = timers.pending
                detector.afterIntent(first) { error("stale work") }
                event(action, 20f)
                assertFalse(detector.beginDragging(first))
                arm()
                staleTimer?.run()
                event(MotionEvent.ACTION_MOVE, 16f)
                detector.afterIntent(first) { error("previous contact accepted") }
                assertTrue(detector.beginDragging(id))
            }
        }
    }

    @Test
    fun ordinaryDragModeRequiresNoExtraMotionConfirmation() {
        val timers = FakeScheduler()
        val d = LongPressGestureDetector(500L, 8f, FakeCallback(), { 0L }, timers)
        d.onPointerEvent(MotionEvent.ACTION_DOWN, 0f, 0f, 0L)
        timers.runPending()
        var ready = false
        d.afterIntent(d.currentGestureId()) { ready = true }
        assertTrue(ready)
    }

    @Test
    fun serviceInterruptionDiscardsPullAndRemovesItsTimer() = with(Pull()) {
        arm()
        detector.afterIntent(id) { error("cancelled") }
        detector.cancel()
        assertEquals(null, timers.pending)
        event(MotionEvent.ACTION_MOVE, 20f)
        assertFalse(detector.beginDragging(id))
    }

    private class FakeCallback : LongPressGestureDetector.Callback {
        var longPressCount = 0
        var dragCount = 0
        var cancelledCount = 0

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

        override fun postDelayed(runnable: Runnable, delayMillis: Long) {
            pending = runnable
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
