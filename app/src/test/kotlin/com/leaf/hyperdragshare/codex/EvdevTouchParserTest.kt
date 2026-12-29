package com.leaf.hyperdragshare.codex

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class EvdevTouchParserTest {
    @Test
    fun changedIdentityInSameSlotCancelsAndDoesNotDropOnTheNewFingersRelease() {
        val actions = mutableListOf<Int>()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }
        pointerDown(parser, 0, 41, 15, 30)
        pointerDown(parser, 0, 42, 15, 30)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        pointerDown(parser, 0, 43, 15, 30)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_DOWN), actions)
    }

    @Test
    fun droppedReportCancelsWithoutSharingAndIgnoresRemainderOfReport() {
        val actions = mutableListOf<Int>()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }
        pointerDown(parser, 0, 41, 15, 30)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_DROPPED, 0)
        pointerDown(parser, 0, 42, 24, 40)
        moveTo(parser, 39, 62)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        pointerDown(parser, 0, 43, 25, 30)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_DOWN), actions)
    }

    @Test
    fun lastAxisBeforeReleaseUpdatesUpWithoutSynthesizingAnotherMove() {
        for (button in listOf(false, true)) {
            val frames = mutableListOf<Triple<Int, Float, Float>>()
            val parser = EvdevTouchParser { action, x, y -> frames.add(Triple(action, x, y)) }
            if (button) parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
            pointerDown(parser, 0, 41, 10, 20)
            parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 80)
            if (button) {
                parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 0)
            } else {
                parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
            }
            parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
            assertEquals(listOf(
                Triple(MotionEvent.ACTION_DOWN, 10f, 20f),
                Triple(MotionEvent.ACTION_UP, 80f, 20f),
            ), frames)
        }
    }

    @Test
    fun emitsStableDownMoveAndUp() {
        val actions: MutableList<Int> = ArrayList()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }

        pointerDown(parser, 0, 42, 10, 20)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 12)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)

        assertEquals(
            listOf(
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_MOVE,
                MotionEvent.ACTION_UP,
            ),
            actions,
        )
    }

    @Test
    fun secondPointerCancelsInsteadOfFinishingShare() {
        val actions: MutableList<Int> = ArrayList()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }

        pointerDown(parser, 0, 42, 10, 20)
        pointerDown(parser, 1, 43, 30, 40)

        assertEquals(
            listOf(
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_CANCEL,
            ),
            actions,
        )
    }

    @Test
    fun adoptsATouchThatWasAlreadyDownWhenTheDeviceWasOpened() {
        val actions: MutableList<Int> = ArrayList()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }
        parser.adoptInProgressGesture()

        // Opening the device mid gesture only ever sees position updates: the tracking id and
        // the button edge of that touch were reported before the device existed for us.
        moveTo(parser, 10, 20)
        moveTo(parser, 12, 24)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)

        assertEquals(
            listOf(
                MotionEvent.ACTION_DOWN,
                MotionEvent.ACTION_MOVE,
                MotionEvent.ACTION_UP,
            ),
            actions,
        )
    }

    @Test
    fun aTouchInProgressIsIgnoredWhenAdoptionWasNotArmed() {
        val actions: MutableList<Int> = ArrayList()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }

        moveTo(parser, 10, 20)
        moveTo(parser, 12, 24)

        assertEquals(emptyList<Int>(), actions)
    }

    @Test
    fun adoptionAppliesToOneGestureInsteadOfEveryLaterFrame() {
        val actions: MutableList<Int> = ArrayList()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }
        parser.adoptInProgressGesture()

        moveTo(parser, 10, 20)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        // A position frame after the lift must not fabricate a second gesture.
        moveTo(parser, 30, 40)

        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), actions)
    }

    @Test
    fun anAdoptedGestureStillCancelsOnASecondFinger() {
        val actions: MutableList<Int> = ArrayList()
        val parser = EvdevTouchParser { action, _, _ -> actions.add(action) }
        parser.adoptInProgressGesture()

        moveTo(parser, 10, 20)
        pointerDown(parser, 1, 43, 30, 40)

        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), actions)
    }

    @Test
    fun firstFrameDistinguishesAMidPressTakeoverFromANewContact() {
        val adopted = mutableListOf<Boolean>()
        lateinit var parser: EvdevTouchParser
        parser = EvdevTouchParser { action, _, _ ->
            if (action == MotionEvent.ACTION_DOWN) adopted.add(parser.isAdoptedContact())
        }
        parser.adoptInProgressGesture()
        moveTo(parser, 10, 20)
        parser.cancel()
        parser.adoptInProgressGesture()
        pointerDown(parser, 0, 42, 10, 20)
        parser.cancel()
        parser.adoptInProgressGesture()
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        moveTo(parser, 10, 20)
        assertEquals(listOf(true, false, false), adopted)
    }

    @Test
    fun buttonReportedAfterPositionStillStartsAStationaryContact() {
        val frames = mutableListOf<Triple<Int, Float, Float>>()
        val parser = EvdevTouchParser { a, x, y -> frames.add(Triple(a, x, y)) }
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, 12)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 10)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_Y, 20)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        assertEquals(listOf(Triple(MotionEvent.ACTION_DOWN, 10f, 20f)), frames)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 0)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP), frames.map { it.first })
    }

    @Test
    fun coordinatesBeforeTheTrackingIdAreValidOnlyInThatReport() {
        val frames = mutableListOf<Triple<Int, Float, Float>>()
        val parser = EvdevTouchParser { a, x, y -> frames.add(Triple(a, x, y)) }
        moveTo(parser, 55, 56)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_Y, 25)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, 7)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        assertTrue(frames.isEmpty())
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 20)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        assertEquals(listOf(Triple(MotionEvent.ACTION_DOWN, 20f, 25f)), frames)
    }

    @Test
    fun trackingAndAxesMayArriveInSuccessiveReports() {
        val frames = mutableListOf<Triple<Int, Float, Float>>()
        val parser = EvdevTouchParser { a, x, y -> frames.add(Triple(a, x, y)) }
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, 9)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 15)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        assertEquals(emptyList<Triple<Int, Float, Float>>(), frames)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_Y, 32)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        assertEquals(listOf(Triple(MotionEvent.ACTION_DOWN, 15f, 32f)), frames)
    }

    @Test
    fun releaseBeforeBothAxesNeverBorrowsAnOldPosition() {
        val actions = mutableListOf<Int>()
        val parser = EvdevTouchParser { a, _, _ -> actions.add(a) }
        moveTo(parser, 10, 20)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 30)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 0)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        moveTo(parser, 50, 60)
        assertEquals(emptyList<Int>(), actions)
    }

    @Test
    fun buttonOnlyDeviceCanStartAnotherGestureAfterRelease() {
        val actions = mutableListOf<Int>()
        val parser = EvdevTouchParser { a, _, _ -> actions.add(a) }
        repeat(2) {
            parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
            moveTo(parser, 10, 20)
            parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 0)
            parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        }
        assertEquals(List(2) { listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP) }.flatten(), actions)
    }

    @Test
    fun trackingReleaseDiscardsPendingAxesEvenBeforeButtonRelease() {
        val actions = mutableListOf<Int>()
        val parser = EvdevTouchParser { a, _, _ -> actions.add(a) }
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, 12)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 10)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_Y, 20)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 0)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        assertEquals(emptyList<Int>(), actions)
    }

    @Test
    fun aDroppedReportOnAButtonDeviceWaitsForAllFingersToLift() {
        val actions = mutableListOf<Int>()
        val parser = EvdevTouchParser { a, _, _ -> actions.add(a) }
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        pointerDown(parser, 0, 1, 12, 34)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_DROPPED, 0)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        pointerDown(parser, 1, 2, 12, 34)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), actions)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 0)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        pointerDown(parser, 0, 3, 12, 34)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_DOWN), actions)
    }

    @Test
    fun aLiftAndNewContactInOneReportCannotDropTheFirstFingerPayload() {
        val actions = mutableListOf<Int>()
        val parser = EvdevTouchParser { a, _, _ -> actions.add(a) }
        pointerDown(parser, 0, 1, 12, 34)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, -1)
        pointerDown(parser, 0, 2, 14, 34)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), actions)
    }

    private companion object {
        private fun moveTo(parser: EvdevTouchParser, x: Int, y: Int) {
            parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, x)
            parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_Y, y)
            parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        }

        private fun pointerDown(
            parser: EvdevTouchParser,
            slot: Int,
            trackingId: Int,
            x: Int,
            y: Int,
        ) {
            parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_SLOT, slot)
            parser.consume(
                EvdevTouchParser.EV_ABS,
                EvdevTouchParser.ABS_MT_TRACKING_ID,
                trackingId,
            )
            parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, x)
            parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_Y, y)
            parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        }
    }
}
