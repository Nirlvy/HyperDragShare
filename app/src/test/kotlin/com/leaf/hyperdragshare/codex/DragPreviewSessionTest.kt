package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.os.Bundle
import android.view.MotionEvent.ACTION_CANCEL
import android.view.MotionEvent.ACTION_DOWN
import android.view.MotionEvent.ACTION_MOVE
import android.view.MotionEvent.ACTION_UP
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "mdpi")
class DragPreviewSessionTest {
    private val app = RuntimeEnvironment.getApplication()
    private val controller = DragShareController(app)
    private val text = CapturedContent.text("sample", null, null)
    private val settings = DragShareSettings.fromBundle(Bundle().apply {
        putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        putInt("preview_trigger", DragShareSettings.PREVIEW_AFTER_MOVE)
    })
    private var finishes = 0
    private var time = 0L

    @After
    fun destroy() = controller.destroy()

    private fun pointer(action: Int, x: Int = 100, y: Int = 100, source: String = "root") {
        val finish = if (action == ACTION_UP) Runnable { finishes++ } else null
        controller.acceptPointerEvent(action, x.toFloat(), y.toFloat(), ++time, source, finish)
        shadowMainLooper().idle()
    }

    private fun pick() {
        pointer(ACTION_DOWN)
        controller.reservePortalHostFloatWindowSuppression()
        controller.show(text, 100f, 100f, settings)
        assertTrue(controller.hasGesture())
    }

    @Test
    fun jitterAndEvenAFarUpNeverOpenAPreview() {
        pick()
        assertTrue(controller.shouldSuppressPortalHostFloatWindow())
        repeat(10) { pointer(ACTION_MOVE, if (it % 2 == 0) 112 else 88) }
        assertFalse(controller.isActive())
        pointer(ACTION_UP, 100, 500)
        assertEquals(1, finishes)
        assertFalse(controller.hasGesture())
        assertFalse(controller.shouldSuppressPortalHostFloatWindow())
    }

    @Test
    fun duplicatePickDoesNotResetAnchorAndThresholdMoveOpensOnce() {
        pick()
        pointer(ACTION_MOVE, 100, 120)
        controller.show(text, 100f, 120f, settings)
        pointer(ACTION_MOVE, 100, 124)
        assertTrue(controller.isActive())
        pointer(ACTION_CANCEL)
        assertFalse(controller.hasGesture())
        assertEquals(0, finishes)
    }

    @Test
    fun latePickCannotReuseReleasedContactOrAttachToAnotherFinger() {
        pointer(ACTION_DOWN)
        val old = controller.currentContact()
        pointer(ACTION_UP)
        controller.show(text, 100f, 100f, settings)
        assertFalse(controller.hasGesture())
        pointer(ACTION_DOWN)
        controller.reservePortalHostFloatWindowSuppression()
        controller.show(text, 100f, 100f, settings, old)
        pointer(ACTION_MOVE, 200, 200)
        assertFalse(controller.shouldSuppressPortalHostFloatWindow())
    }

    @Test
    fun queuedMoveAfterPhysicalReleaseDoesNotFlash() {
        pick()
        controller.acceptPointerEvent(ACTION_MOVE, 100f, 200f, ++time, "root")
        controller.acceptPointerEvent(ACTION_UP, 100f, 200f, ++time, "root")
        shadowMainLooper().runOneTask()
        assertFalse(controller.isActive())
        shadowMainLooper().idle()
        assertFalse(controller.hasGesture())
    }

    @Test
    fun cancellationAndNewDownNeverInheritPreviousContent() {
        pick()
        pointer(ACTION_CANCEL)
        assertFalse(controller.shouldSuppressPortalHostFloatWindow())
        pick()
        pointer(ACTION_DOWN, 40, 40)
        pointer(ACTION_MOVE, 100, 400)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun missingFallbackEventsExpireWithoutSharing() {
        controller.show(text, 100f, 100f, settings)
        assertTrue(controller.hasGesture())
        shadowMainLooper().idleFor(3, TimeUnit.SECONDS)
        assertFalse(controller.shouldSuppressPortalHostFloatWindow())
    }

    @Test
    fun fallbackTimeoutResetsWithMotionAndDoesNotApplyToRoot() {
        controller.show(text, 100f, 100f, settings)
        shadowMainLooper().idleFor(2, TimeUnit.SECONDS)
        pointer(ACTION_MOVE, 150, 100, "miui")
        shadowMainLooper().idleFor(2, TimeUnit.SECONDS)
        assertTrue(controller.isActive())
        shadowMainLooper().idleFor(1, TimeUnit.SECONDS)
        assertFalse(controller.hasGesture())
        pick()
        shadowMainLooper().idleFor(4, TimeUnit.SECONDS)
        assertTrue(controller.hasGesture())
    }

    @Test
    fun cancelRecyclesOnlyOwnedScreenshots() {
        for (owned in listOf(true, false)) {
            val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
            controller.show(CapturedContent.image(bitmap, null, null, owned), 100f, 100f, settings)
            controller.cancelActiveSession()
            assertEquals(owned, bitmap.isRecycled)
        }
    }

    @Test
    fun confirmedAccessibilityCaptureDoesNotWaitForAnExtraMove() {
        val service = DragShareController(app, OverlayWindowPolicy.accessibility())
        try {
            service.show(text, 100f, 100f, settings)
            service.onRootDragSessionStarted(100f, 101f)
            assertTrue(service.isActive())
            service.onRootDragSessionStarted(100f, 160f)
            assertTrue(service.isActive())
            service.cancelActiveSession()
            val immediate = settings.toBundle().apply { putInt("preview_trigger", 0) }
            service.show(text, 100f, 100f, DragShareSettings.fromBundle(immediate))
            assertTrue(service.isActive())
        } finally {
            service.destroy()
        }
    }

    @Test
    fun delayedAccessibilityCaptureCannotOpenAfterRelease() {
        val service = DragShareController(app, OverlayWindowPolicy.accessibility())
        try {
            var down = true
            val completion = Runnable { service.show(text, 100f, 100f, settings) { down } }
            down = false
            completion.run()
            service.onRootDragSessionStarted(100f, 160f)
            assertFalse(service.isActive())
        } finally {
            service.destroy()
        }
    }

    @Test
    fun missingInitialPositionUsesFirstMoveAsAnchor() {
        controller.show(text, -1f, -1f, settings)
        pointer(ACTION_MOVE, 260, 330)
        assertFalse(controller.isActive())
        pointer(ACTION_MOVE, 260, 354)
        assertTrue(controller.isActive())
        pointer(ACTION_UP, 260, 354)
        assertFalse(controller.hasGesture())
        assertEquals(1, finishes)
    }

    @Test
    fun pauseDiscardsGestureSuppressesHostAndResumeAllowsNewTouch() {
        pick()
        val paused = DragShareSettings.fromBundle(settings.toBundle().apply {
            putLong("pause_until_millis", System.currentTimeMillis() + 60_000)
        })
        controller.updatePortalPause(paused)
        assertFalse(controller.hasGesture())
        assertTrue(controller.shouldSuppressPortalHostFloatWindow())
        controller.show(text, 100f, 100f, settings)
        assertFalse(controller.hasGesture())
        pointer(ACTION_UP)
        controller.updatePortalPause(settings)
        assertFalse(controller.shouldSuppressPortalHostFloatWindow())
        pick()
        pointer(ACTION_MOVE, 150)
        assertTrue(controller.isActive())
    }

    @Test
    fun modernDragModeWaitsThenFollowsTheSameFinger() {
        pointer(ACTION_DOWN)
        controller.show(text, 100f, 100f, DragShareSettings.fromBundle(Bundle().apply {
            putInt("preview_trigger", DragShareSettings.PREVIEW_AFTER_MOVE)
        }))
        pointer(ACTION_MOVE, 123)
        assertFalse(controller.isActive())
        pointer(ACTION_MOVE, 124)
        assertTrue(controller.isActive())
        pointer(ACTION_UP, 125)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun adoptedRootMotionKeepsPendingAnchorAndIgnoresFallbackFinish() {
        controller.show(text, 100f, 100f, settings)
        controller.finishFromControlEvent()
        controller.onHostTaskCancelled()
        pointer(ACTION_MOVE, 110)
        shadowMainLooper().idleFor(4, TimeUnit.SECONDS)
        assertTrue(controller.hasGesture())
        pointer(ACTION_MOVE, 124)
        assertTrue(controller.isActive())
        pointer(ACTION_UP, 124)
        assertEquals(1, finishes)
    }

    @Test
    fun rapidNewPressAndReleaseClearAnOrphanedGesture() {
        pick()
        controller.acceptPointerEvent(ACTION_DOWN, 10f, 10f, ++time, "root")
        controller.acceptPointerEvent(ACTION_UP, 10f, 10f, ++time, "root")
        shadowMainLooper().idle()
        assertFalse(controller.hasGesture())
    }

    @Test
    fun fallbackControlAndHostCancelBothClearPendingPreview() {
        controller.show(text, 100f, 100f, settings)
        controller.finishFromControlEvent()
        shadowMainLooper().idle()
        assertFalse(controller.hasGesture())
        controller.show(text, 100f, 100f, settings)
        controller.onHostTaskCancelled()
        shadowMainLooper().idleFor(32, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
    }
}
