package com.leaf.hyperdragshare.codex

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowAccessibilityNodeInfo
import org.robolectric.shadows.ShadowAccessibilityRecord
import org.robolectric.shadows.ShadowAccessibilityWindowInfo
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Runs the production timer, candidate lookup, window callbacks and overlay with synthetic nodes. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "mdpi", shadows = [HoldDragServiceTest.FakeWindow::class])
class HoldDragServiceTest {
    @Implements(AccessibilityService::class)
    class FakeWindow : ShadowAccessibilityService() {
        var role = "android.widget.TextView"
        var label = "Original"
        var password = false
        var reads = 0
        var owner: AccessibilityWindowInfo? = null

        @Suppress("DEPRECATION") // Robolectric tracks obtain/recycle pairs even on API 35.
        @Implementation
        fun getRootInActiveWindow(): AccessibilityNodeInfo {
            reads++
            return AccessibilityNodeInfo.obtain().apply {
                packageName = "sample.app"
                className = role
                isVisibleToUser = true
                isPassword = password
                text = label
                owner?.let { Shadow.extract<ShadowAccessibilityNodeInfo>(this).setAccessibilityWindowInfo(it) }
                setBoundsInScreen(Rect(30, 140, 250, 260))
            }
        }
    }

    private val service = Robolectric.buildService(DragShareAccessibilityService::class.java).create().get()
    private val window = Shadow.extract<FakeWindow>(service)
    private val worker = Executors.newSingleThreadExecutor()
    private class FakeRegion : RegionCapture {
        var frame: Bitmap? = null
        var count = 0
        var failCapture = false
        override fun capture(gestureId: Long, sourceBounds: Rect?, callback: RegionCapture.Callback?) {
            assertEquals(Rect(30, 140, 250, 260), sourceBounds)
            count++
            if (failCapture) {
                callback!!.onFailure(gestureId, IllegalStateException())
                return
            }
            frame = Bitmap.createBitmap(220, 120, Bitmap.Config.ARGB_8888)
            callback!!.onSuccess(gestureId, frame)
        }
        override fun cancelAll() {}
    }
    private val screenshots = FakeRegion()
    private val controller = DragShareController(service, OverlayWindowPolicy.accessibility())
    private lateinit var source: AccessibilityContentCaptureSource
    private val main = shadowMainLooper()

    @Before
    fun setup() {
        DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("hold_drag", true)
            putInt("log_level", DragShareSettings.LOG_LEVEL_DEBUG)
            putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        }).saveLocal(service)
        source = AccessibilityContentCaptureSource(service, controller, { true }, worker, screenshots)
        ReflectionHelpers.setField(service, "captureSource", source)
        ReflectionHelpers.setField(service, "controller", controller)
    }

    private fun beginHorizontal(role: String, changeBeforeTimeout: Boolean = false) {
        source.cancel()
        DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("quick_drag", true)
            putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        }).saveLocal(service)
        source = AccessibilityContentCaptureSource(service, controller, { true }, worker, screenshots)
        ReflectionHelpers.setField(service, "captureSource", source)
        window.role = role
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        if (changeBeforeTimeout) {
            service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                packageName = "next.app"
            })
        }
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        assertEquals(if (changeBeforeTimeout) 0 else 1, window.reads)
        assertEquals(0, screenshots.count)
        assertFalse(controller.hasGesture())
    }

    private fun pull(dx: Float = 30f, dy: Float = 0f) {
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f + dx, 200f + dy, 290L)
        main.idle()
    }

    private fun cardClaimed() = PortalCardGuard.active(DragShareSettings.readLocal(service))

    @Test
    fun aFreshDownImmediatelyReleasesThePreviousClaimWithoutAnUp() {
        press("android.widget.ImageView")
        assertTrue(cardClaimed())
        val first = screenshots.frame!!
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 275L)
        assertFalse(cardClaimed())
        assertTrue(first.isRecycled)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        assertEquals(2, screenshots.count)
        assertTrue(cardClaimed())
        source.onPointerEvent(MotionEvent.ACTION_CANCEL, 100f, 200f, 600L)
        assertFalse(cardClaimed())
    }

    @Test
    fun shortHoldSuppressesThePortalCardOnlyWhileOriginalContentIsAvailable() {
        assertFalse(cardClaimed())
        press("android.widget.ImageView")
        assertTrue(cardClaimed())
        openMenu("sample.app")
        assertTrue(cardClaimed())
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 1001L)
        assertFalse(cardClaimed())
        assertFalse(controller.hasGesture())
    }

    @Test
    fun horizontalModeLeavesPortalAloneUntilThePullAndRestoresItOnCancel() {
        beginHorizontal("android.view.TextureView")
        assertFalse(cardClaimed())
        pull()
        assertTrue(cardClaimed())
        source.cancel()
        assertFalse(cardClaimed())
    }

    @Test
    fun failureToCaptureCannotHideTheNativePortalCard() {
        screenshots.failCapture = true
        window.role = "android.widget.ImageView"
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        assertEquals(1, screenshots.count)
        assertFalse(cardClaimed())
    }

    private fun horizontalPayload(): CapturedContent {
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        return ReflectionHelpers.getField(session, "payload")
    }

    @Test
    fun horizontalPullSharesTextWithoutTakingAScreenshot() {
        beginHorizontal("android.widget.TextView")
        pull(-30f)
        assertEquals("Original", horizontalPayload().text)
        assertEquals(0, screenshots.count)
    }

    @Test
    fun horizontalPullSharesTheTouchedPhotoEvenWhenItHasACaption() {
        beginHorizontal("android.widget.ImageView")
        pull()
        val content = horizontalPayload()
        assertEquals("image/png", content.mimeType())
        assertEquals(1, screenshots.count)
        assertSame(screenshots.frame, content.bitmap)
    }

    @Test
    fun horizontalPullSharesOnlyOneBoundedVideoFrameAfterMovement() {
        beginHorizontal("android.view.TextureView")
        pull(-30f)
        val content = horizontalPayload()
        assertEquals("image/png", content.mimeType())
        assertEquals(1, screenshots.count)
        assertSame(screenshots.frame, content.bitmap)
    }

    @Test
    fun verticalMovementOverVideoNeverRequestsACapture() {
        beginHorizontal("android.view.SurfaceView")
        pull(0f, 16f)
        pull()
        assertFalse(controller.hasGesture())
        assertEquals(0, screenshots.count)
    }

    @Test
    fun stationaryPressInHorizontalModeNeverTakesAFrame() {
        beginHorizontal("android.view.SurfaceView")
        main.idleFor(3000, TimeUnit.MILLISECONDS)
        pull()
        assertFalse(controller.hasGesture())
        assertEquals(0, screenshots.count)
    }

    @Test
    fun switchingAppsBeforeThePullNeverCapturesTheNextWindow() {
        beginHorizontal("android.view.TextureView")
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = "next.app"
        })
        pull()
        assertFalse(controller.hasGesture())
        assertEquals(0, screenshots.count)
    }

    @Test
    fun switchingDuringTheInitialPressDoesNotInspectTheNewApp() {
        beginHorizontal("android.view.TextureView", changeBeforeTimeout = true)
        pull()
        assertFalse(controller.hasGesture())
        assertEquals(0, screenshots.count)
    }

    @Test
    fun switchingAppsAfterThePullCancelsThePreviewBeforeDrop() {
        beginHorizontal("android.view.TextureView")
        pull()
        assertTrue(controller.isActive())
        assertTrue(cardClaimed())
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = "next.app"
        })
        main.idle()
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
    }

    private fun press(role: String = "android.widget.TextView") {
        window.role = role
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        assertEquals(1, window.reads)
        val origin = ReflectionHelpers.getField<HoldOrigin>(source, "origin")
        assertTrue("A snapshot must exist before the menu event", origin.leftSource("other.app"))
        assertFalse(controller.hasGesture())
    }

    @After
    fun close() {
        if (::source.isInitialized) source.cancel()
        controller.destroy()
        worker.shutdownNow()
    }

    private fun openMenu(pkg: String) {
        main.idleFor(750, TimeUnit.MILLISECONDS)
        window.label = "Menu command"
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = pkg
        })
    }

    @Test
    fun stationaryPressFromRawInputStillArmsWhenTheButtonIsLastInTheFrame() {
        val parser = EvdevTouchParser { a, x, y -> source.onPointerEvent(a, x, y, 1L) }
        parser.adoptInProgressGesture()
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_TRACKING_ID, 42)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_X, 100)
        parser.consume(EvdevTouchParser.EV_ABS, EvdevTouchParser.ABS_MT_POSITION_Y, 200)
        parser.consume(EvdevTouchParser.EV_KEY, EvdevTouchParser.BTN_TOUCH, 1)
        parser.consume(EvdevTouchParser.EV_SYN, EvdevTouchParser.SYN_REPORT, 0)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        openMenu("sample.app")
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        assertEquals(1, window.reads)
    }

    private fun liftAndCheck(expected: HoldDiagnostics.Outcome) {
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 3001L)
        main.idle()
        assertEquals(expected, HoldDiagnostics.recent.value?.outcome)
    }

    @Test
    fun debugOffErasesResultsWithoutDisablingTheGestureOrRequiringAServiceRestart() {
        press()
        main.idleFor(2750, TimeUnit.MILLISECONDS)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
        DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("hold_drag", true)
            putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        }).saveLocal(service)
        source.setDebugEnabled(false)
        assertNull(HoldDiagnostics.recent.value)
        window.reads = 0
        press()
        main.idleFor(2750, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 6500L)
        main.idle()
        assertNull(HoldDiagnostics.recent.value)
    }

    @Test
    fun aFailedImageIsReportedAndAShortTapDoesNotReplaceIt() {
        window.role = "android.widget.ImageView"
        screenshots.failCapture = true
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(2750, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.IMAGE)
        val result = HoldDiagnostics.recent.value
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 3100L)
        main.idleFor(110, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 3210L)
        assertSame(result, HoldDiagnostics.recent.value)
    }

    @Test
    fun protectedFieldsNeverRequestAnImageEvenWhenExposedAsMedia() {
        window.role = "android.widget.ImageView"
        window.password = true
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(2750, TimeUnit.MILLISECONDS)
        assertEquals(0, screenshots.count)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.EXCLUDED)
    }

    @Test
    fun theFrameworkCaptureErrorIsReportedWithoutRecapturingTheMenu() {
        window.role = "android.widget.ImageView"
        val bridge = AccessibilityScreenshotter(service, worker, exactRegion = true)
        source = AccessibilityContentCaptureSource(service, controller, { true }, worker, bridge)
        ReflectionHelpers.setField(service, "captureSource", source)
        try {
            val cases = listOf(
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT to HoldDiagnostics.Outcome.IMAGE_INTERVAL,
                AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS to HoldDiagnostics.Outcome.IMAGE_ACCESS,
                AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW to HoldDiagnostics.Outcome.IMAGE_PROTECTED,
                AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR to HoldDiagnostics.Outcome.IMAGE,
            )
            for ((code, outcome) in cases) {
                window.reads = 0
                window.setTakeScreenshotErrorCode(code)
                source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
                main.idleFor(250, TimeUnit.MILLISECONDS)
                worker.submit {}.get(5, TimeUnit.SECONDS)
                main.idle()
                worker.submit {}.get(5, TimeUnit.SECONDS)
                main.idle()
                openMenu("sample.app")
                main.idleFor(2000, TimeUnit.MILLISECONDS)
                assertFalse(controller.hasGesture())
                assertEquals(1, window.reads)
                liftAndCheck(outcome)
            }
        } finally {
            window.unsetTakeScreenshotErrorCode()
            bridge.close()
        }
    }

    @Test
    fun anEarlyWindowChangeReportsSamplingFailureWithoutReadingTheMenu() {
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = "sample.app"
        })
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(2750, TimeUnit.MILLISECONDS)
        assertEquals(0, window.reads)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.UNSTABLE)
    }

    @Test
    fun anEmptyTargetIsReportedAfterOneRetry() {
        // The point is outside the only node. A blank but bounded View may still support OCR.
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 20f, 125f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(50, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(2700, TimeUnit.MILLISECONDS)
        assertEquals(2, window.reads)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.NO_TARGET)
    }

    @Test
    fun movementBeforeTheDeadlineReleasesTheFrameAndExplainsTheFailure() {
        press("android.widget.ImageView")
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 150f, 200f, 260L)
        main.idleFor(2750, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.MOVED)
    }

    @Test
    fun aPullAtTwoPointSevenSecondsKeepsTheImageUnderTheMenuUntilThreeSeconds() {
        press("android.widget.ImageView")
        val original = screenshots.frame!!
        openMenu("sample.app")
        main.idleFor(1700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 80f, 225f, 2700L)
        main.idleFor(299, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 50f, 285f, 2999L)
        assertFalse(controller.hasGesture())
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertSame(original, content.bitmap)
        assertEquals(1, window.reads)
        assertEquals(1, screenshots.count)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
    }

    @Test
    fun pullingIntoTheMenuBeforeThePreviewCannotChooseATargetOnRelease() {
        val edge = service.resources.displayMetrics.heightPixels - 16f
        press()
        openMenu("sample.app")
        main.idleFor(1700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, edge, 2700L)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        assertFalse(ReflectionHelpers.getField<Boolean>(controller, "menuShown"))
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 101f, edge, 3010L)
        main.idle()
        assertFalse(ReflectionHelpers.getField<Boolean>(controller, "menuShown"))
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        source.onPointerEvent(MotionEvent.ACTION_UP, 101f, edge, 3020L)
        main.idle()
        assertTrue(ReflectionHelpers.getField<Boolean>(session, "cancelled"))
        assertNull(ReflectionHelpers.getField<Any?>(session, "pendingTarget"))
        assertFalse(controller.hasGesture())
    }

    @Test
    fun continuingThePullAfterThePreviewStillOpensTheShareMenu() {
        val edge = service.resources.displayMetrics.heightPixels - 16f
        press()
        openMenu("sample.app")
        main.idleFor(1700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, edge - 30f, 2700L)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, edge, 3100L)
        main.idle()
        assertTrue(ReflectionHelpers.getField<Boolean>(controller, "menuShown"))
        source.onPointerEvent(MotionEvent.ACTION_CANCEL, 100f, edge, 3120L)
        main.idle()
        assertFalse(controller.hasGesture())
    }

    @Test
    fun menuAfterOneSecondDoesNotReplaceTheOriginalText() {
        press()
        openMenu("sample.app")
        main.idleFor(1850, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 115f, 224f, 2850L)
        main.idleFor(149, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertEquals("Original", content.text)
        assertEquals(1, window.reads)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun originalVideoFrameIsUsedOnceEvenWhenMenuCoversThePlayer() {
        press("android.view.TextureView")
        val original = screenshots.frame!!
        window.role = "android.widget.TextView"
        openMenu("sample.app")
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertSame(original, content.bitmap)
        assertEquals("image/png", content.mimeType())
        assertEquals(1, window.reads)
        assertEquals(1, screenshots.count)
    }

    @Test
    fun latePullReleasedJustBeforeThreeSecondsReportsTheActualDuration() {
        press("android.widget.ImageView")
        openMenu("sample.app")
        main.idleFor(1700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 50f, 285f, 2700L)
        main.idleFor(299, TimeUnit.MILLISECONDS)
        liftAndCheck(HoldDiagnostics.Outcome.SHORT)
        assertEquals(2999L, HoldDiagnostics.recent.value!!.durationMs)
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun releasingDuringAnImageMenuDiscardsTheCropWithoutShowingAnything() {
        press("android.widget.ImageView")
        openMenu("sample.app")
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 1001L)
        main.idleFor(2500, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        assertEquals(1, screenshots.count)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun defaultStyleStillCreatesAPreviewWithDebugDisabled() {
        val defaults = DragShareSettings.fromBundle(Bundle().apply { putBoolean("hold_drag", true) })
        assertTrue(defaults.isModernStyle())
        assertFalse(defaults.debugEnabled)
        defaults.saveLocal(service)
        source.setDebugEnabled(false)
        press("android.widget.ImageView")
        openMenu("sample.app")
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val preview = ReflectionHelpers.getField<ModernOverlayWindow>(controller, "modernPreviewWindow")
        assertTrue(preview.isShowing())
        assertNull(HoldDiagnostics.recent.value)
    }

    @Test
    @Suppress("DEPRECATION")
    fun onlyRemovingTheOriginalWindowCancelsAFrozenImageInTheSameApp() {
        fun removed(id: Int) {
            val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
            Shadow.extract<ShadowAccessibilityRecord>(event).setWindowId(id)
            ReflectionHelpers.setField(event, "mWindowChangeTypes", AccessibilityEvent.WINDOWS_CHANGE_REMOVED)
            service.onAccessibilityEvent(event)
        }
        val owner = AccessibilityWindowInfo.obtain()
        try {
            Shadow.extract<ShadowAccessibilityWindowInfo>(owner).setId(17)
            window.owner = owner
            press("android.widget.ImageView")
            openMenu("sample.app")
            removed(28)
            assertFalse(screenshots.frame!!.isRecycled)
            removed(17)
            assertTrue(screenshots.frame!!.isRecycled)
            main.idleFor(2100, TimeUnit.MILLISECONDS)
            assertFalse(controller.hasGesture())
            assertEquals(1, window.reads)
            liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
        } finally {
            owner.recycle()
        }
    }

    @Test
    @Suppress("DEPRECATION")
    fun ourOverlayDoesNotCancelItsOwnDragButOpeningOurActivityDoes() {
        press()
        main.idleFor(2750, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        fun notifyWindow(id: Int, type: Int) {
            val info = AccessibilityWindowInfo.obtain()
            Shadow.extract<ShadowAccessibilityWindowInfo>(info).apply {
                setId(id)
                setType(type)
            }
            window.setWindows(listOf(info))
            val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
            Shadow.extract<ShadowAccessibilityRecord>(event).setWindowId(id)
            event.packageName = service.packageName
            service.onAccessibilityEvent(event)
            main.idle()
            window.setWindows(emptyList())
        }
        notifyWindow(73, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY)
        assertTrue(controller.isActive())
        notifyWindow(74, AccessibilityWindowInfo.TYPE_APPLICATION)
        assertFalse(controller.hasGesture())
        assertEquals(1, window.reads)
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun leavingAfterRejectedMovementKeepsTheFirstReason() {
        press()
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 150f, 200f, 260L)
        openMenu("other.app")
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.MOVED)
    }

    @Test
    fun switchingAppsAfterThePreviewAppearsEndsTheGestureBeforeDrop() {
        press()
        openMenu("sample.app")
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = "other.app"
        })
        main.idle()
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun switchingToAnotherAppAndBackCancelsThePendingHold() {
        press()
        openMenu("other.app")
        openMenu("sample.app")
        main.idleFor(2, TimeUnit.SECONDS)
        assertFalse(controller.hasGesture())
        assertEquals(1, window.reads)
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }
}
