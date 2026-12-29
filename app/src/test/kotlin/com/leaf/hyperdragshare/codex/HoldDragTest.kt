package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "mdpi")
class HoldDragTest {
    private class Contact : LongPressGestureDetector.Callback, LongPressGestureDetector.Scheduler {
        var now = 0L
        var due = 0L
        var timer: Runnable? = null
        var scene = 0L
        var enabled = true
        var sampled = 0
        var presented = 0
        var moves = 0
        var releases = 0
        lateinit var origin: HoldOrigin
        val detector = LongPressGestureDetector(250, 10f, this, { now }, this)
        val id get() = detector.currentGestureId()

        override fun postDelayed(runnable: Runnable, delayMillis: Long) {
            timer = runnable
            due = now + delayMillis
        }
        override fun removeCallbacks(runnable: Runnable) {
            if (timer === runnable) timer = null
        }
        fun advance(to: Long) {
            now = to
            val next = timer
            if (next != null && due <= to) {
                timer = null
                next.run()
            }
        }
        fun event(action: Int, dx: Float = 0f, dy: Float = 0f) =
            detector.onPointerEvent(action, 100f + dx, 200f + dy, now)
        fun arm() {
            event(ACTION_DOWN)
            advance(now + 250)
        }
        fun window(pkg: String) {
            scene++
            if (origin.leftSource(pkg)) detector.cancelCapture(origin.id)
        }
        fun freeze(owned: CapturedContent? = null) {
            assertTrue(origin.freeze(id, scene, now, "example.app"))
            val contact = id
            detector.afterIntent(contact, onDiscard = {
                releases++
                owned?.recycleIfOwned()
            }) {
                if (detector.beginDragging(contact)) presented++
            }
        }
        override fun isLongPressAllowed() = enabled
        override fun onDown(gestureId: Long, downAt: Long): Long? {
            if (!enabled) return null
            origin = HoldOrigin(gestureId, downAt, scene)
            return HoldDuration.DEFAULT_MS
        }
        override fun onLongPress(gestureId: Long, stableX: Float, stableY: Float) {
            assertEquals(100f, stableX, 0f)
            assertEquals(200f, stableY, 0f)
            sampled++
        }
        override fun onDrag(action: Int, x: Float, y: Float, eventTime: Long) { moves++ }
        override fun onGestureCancelled(gestureId: Long) {}
    }

    @Test
    fun originalImageSurvivesMenuButNeverShowsBeforeTwoSeconds() = with(Contact()) {
        event(ACTION_DOWN)
        advance(249)
        event(ACTION_MOVE, 3f, -4f)
        assertEquals(0, sampled)
        advance(250)
        val frame = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        val original = CapturedContent.image(frame, "example.app", null, true)!!
        advance(380)
        freeze(original)
        advance(1000)
        window("example.app")
        assertFalse(origin.freeze(id, scene, now, "example.app"))
        event(ACTION_MOVE, 5f, 4f)
        advance(1999)
        assertEquals(1, sampled)
        assertEquals(0, presented)
        assertFalse(detector.beginDragging(id))
        advance(2000)
        assertTrue(detector.isDragging(id))
        assertEquals(1, presented)
        assertFalse(frame.isRecycled)
        event(ACTION_MOVE, 90f, 80f)
        event(ACTION_UP)
        assertEquals(2, moves)
        assertEquals(0, releases)
        original.recycleIfOwned()
    }

    @Test
    fun releaseCancelMovementAppSwitchAndInterruptionDisposeOfTheFrame() {
        for (reason in listOf("up", "cancel", "move", "switch", "interrupt", "new", "pause")) {
            with(Contact()) {
                arm()
                val first = id
                val frame = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                freeze(CapturedContent.image(frame, "example.app", null, true))
                val late = timer!!
                advance(if (reason == "move") 1499 else 1999)
                when (reason) {
                    "up" -> event(ACTION_UP)
                    "cancel" -> event(ACTION_CANCEL)
                    "move" -> event(ACTION_MOVE, 0f, 11f)
                    "switch" -> window("another.app")
                    "interrupt" -> detector.cancel()
                    "new" -> event(ACTION_DOWN)
                    "pause" -> enabled = false
                }
                advance(2000)
                late.run()
                assertTrue(reason, frame.isRecycled)
                assertEquals(reason, 1, releases)
                assertFalse(detector.beginDragging(first))
                assertEquals(0, presented)
            }
        }
    }

    @Test
    fun aLatePullWithoutAFrozenTargetStillCancels() = with(Contact()) {
        arm()
        advance(1800)
        event(ACTION_MOVE, 20f)
        assertFalse(detector.isCapturing(id))
    }

    @Test
    fun liftingOrSwitchingDuringTheLastHalfSecondDiscardsTheOriginal() {
        for (reason in listOf("lift", "switch", "cancel")) {
            with(Contact()) {
                arm()
                freeze()
                advance(1500)
                event(ACTION_MOVE, 22f, 18f)
                assertTrue(detector.isCapturing(id))
                assertEquals(0, presented)
                advance(1999)
                when (reason) {
                    "lift" -> event(ACTION_UP)
                    "switch" -> window("other.app")
                    "cancel" -> event(ACTION_CANCEL)
                }
                advance(2000)
                assertEquals(0, presented)
                assertEquals(1, releases)
            }
        }
    }

    @Test
    fun lateClassificationOrMenuBeforeSnapshotCannotSubstituteNewContent() = with(Contact()) {
        arm()
        assertFalse(origin.canSample(id + 1, scene, now))
        assertFalse(origin.freeze(id, scene, now, null))
        window("example.app")
        assertFalse(origin.freeze(id, scene, now, "example.app"))
        assertFalse(HoldOrigin(1, 0, 0).canSample(1, 0, 751))
        advance(2000)
        detector.afterIntent(id, onDiscard = { releases++ }) { error("stale content") }
        assertEquals(1, releases)
        assertFalse(detector.beginDragging(id))
    }

    @Test
    fun timerIsRelativeToDownAndSurvivesALateMainLooper() = with(Contact()) {
        event(ACTION_DOWN)
        advance(358)
        freeze()
        assertEquals(2000L, due)
        now = 2001
        event(ACTION_MOVE, 60f)
        advance(2012)
        assertEquals(1, presented)
        assertEquals(160f, detector.latestX(), 0f)
    }

    @Test
    fun obsoleteSampleAndConfirmCallbacksCannotAttachToTheNextFinger() = with(Contact()) {
        event(ACTION_DOWN)
        val staleSample = timer!!
        event(ACTION_UP)
        arm()
        freeze()
        val staleConfirm = timer!!
        event(ACTION_DOWN)
        staleSample.run()
        assertEquals(1, sampled)
        advance(500)
        freeze()
        staleConfirm.run()
        assertEquals(0, presented)
        advance(2250)
        assertEquals(1, presented)
        assertEquals(1, releases)
    }

    @Test
    fun strictCropNeverExtendsBeyondTheMediaEvenUnderNonIntegerScaling() {
        assertEquals(
            Rect(5, 8, 16, 19),
            ScreenshotRectMapper.mapAndExpand(Rect(3, 5, 11, 13), 100, 200, 150, 300, 2, insideOnly = true),
        )
    }

    @Test
    fun onlyContentRestrictionsCanRejectAConfirmedHold() {
        val app = RuntimeEnvironment.getApplication()
        val controller = DragShareController(app, OverlayWindowPolicy.accessibility())
        val text = CapturedContent.text("original text", "example.app", null)
        try {
            for (rule in listOf("EDGE", "DRAG", "OFF", "IMAGE", "INHERIT", "TEXT")) {
                val settings = DragShareSettings.fromBundle(Bundle().apply {
                    putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
                    putBoolean("hold_drag", true)
                    putString("app_rules", "example.app=$rule")
                })
                controller.show(text, 100f, 200f, settings)
                controller.onRootDragSessionStarted(100f, 200f)
                assertEquals(rule, rule !in setOf("OFF", "IMAGE"), controller.isActive())
                controller.cancelActiveSession()
            }
        } finally {
            controller.destroy()
        }
    }
}
