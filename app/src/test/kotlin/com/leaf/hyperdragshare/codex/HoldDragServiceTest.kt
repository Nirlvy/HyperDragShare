package com.leaf.hyperdragshare.codex

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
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
import org.robolectric.Shadows.shadowOf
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
        var viewId: String? = null
        var role = "android.widget.TextView"
        var label = "Original"
        var description: String? = null
        var frameBounds = Rect(30, 140, 250, 260)
        var password = false
        var longClick = false
        var withAttachmentChildren = false
        var withCoverLayer = false
        var unavailable = false
        var reads = 0
        var owner: AccessibilityWindowInfo? = null
        var beforeWindowRead: (() -> Unit)? = null

        @Implementation
        override fun getWindows(): List<AccessibilityWindowInfo> {
            val callback = beforeWindowRead
            beforeWindowRead = null
            callback?.invoke()
            return super.getWindows()
        }

        @Suppress("DEPRECATION") // Robolectric tracks obtain/recycle pairs even on API 35.
        @Implementation
        fun getRootInActiveWindow(): AccessibilityNodeInfo? {
            reads++
            if (unavailable) return null
            return AccessibilityNodeInfo.obtain().apply {
                packageName = "sample.app"
                className = role
                viewIdResourceName = viewId
                isVisibleToUser = true
                isPassword = password
                isLongClickable = longClick
                text = label
                contentDescription = description
                owner?.let { Shadow.extract<ShadowAccessibilityNodeInfo>(this).setAccessibilityWindowInfo(it) }
                setBoundsInScreen(frameBounds)
                if (withCoverLayer) {
                    Shadow.extract<ShadowAccessibilityNodeInfo>(this).addChild(AccessibilityNodeInfo.obtain().apply {
                        packageName = "sample.app"
                        className = "android.widget.FrameLayout"
                        isVisibleToUser = true
                        setBoundsInScreen(frameBounds)
                    })
                }
                if (withAttachmentChildren) {
                    val parent = Shadow.extract<ShadowAccessibilityNodeInfo>(this)
                    fun add(role: String, rect: Rect, label: String? = null) {
                        parent.addChild(AccessibilityNodeInfo.obtain().apply {
                            packageName = "sample.app"
                            className = role
                            isVisibleToUser = true
                            text = label
                            setBoundsInScreen(rect)
                        })
                    }
                    add("android.widget.ImageView", Rect(78, 178, 120, 220))
                    add("android.widget.TextView", Rect(130, 178, 272, 220), "attachment.png")
                }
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
        var deferred = false
        var reply: (() -> Unit)? = null
        var busy = false
        override fun capture(gestureId: Long, sourceBounds: Rect?, callback: RegionCapture.Callback?) {
            assertEquals(Rect(30, 140, 250, 260), sourceBounds)
            count++
            if (failCapture || busy) {
                callback!!.onFailure(gestureId, IllegalStateException())
                return
            }
            frame = Bitmap.createBitmap(220, 120, Bitmap.Config.ARGB_8888)
            if (deferred) {
                busy = true
                val original = frame
                reply = {
                    busy = false
                    callback!!.onSuccess(gestureId, original)
                }
            } else callback!!.onSuccess(gestureId, frame)
        }
        override fun cancelAll() { busy = false }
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

    private fun loadLegacyGesture(trigger: Int = 3, quick: Boolean = true, rule: String = "DRAG") {
        source.cancel()
        val prefs = service.getSharedPreferences("drag_share_settings", 0)
        prefs.edit().putBoolean("quick_drag", quick).putBoolean("hold_drag", false)
            .putInt("content_capture_mode", 0).putInt("preview_trigger", trigger)
            .putString("app_rules", "sample.app=$rule").apply()
        source = AccessibilityContentCaptureSource(service, controller, { true }, worker, screenshots)
        ReflectionHelpers.setField(service, "captureSource", source)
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
    fun cancelledLegacyHorizontalGestureCannotKeepAPortalClaim() {
        loadLegacyGesture()
        press("android.view.TextureView")
        assertTrue(cardClaimed())
        source.cancel()
        assertFalse(cardClaimed())
        assertTrue(screenshots.frame!!.isRecycled)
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

    @Test
    fun legacyHorizontalPullCannotShowOrShareAnythingEarly() {
        loadLegacyGesture()
        press()
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 148f, 200f, 295L)
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
        assertEquals(0, screenshots.count)
        liftAndCheck(HoldDiagnostics.Outcome.MOVED)
    }

    @Test
    fun legacyHorizontalGestureNowShowsTheOriginalPictureAtExactlyTwoSeconds() {
        loadLegacyGesture()
        press("android.widget.ImageView")
        main.idleFor(1749, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertSame(screenshots.frame, content.bitmap)
        assertEquals(1, screenshots.count)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
    }

    @Test
    fun allLegacyTriggersAndExtraAppGesturesShowOnceAndStayVisibleWhileCrossingTheCenter() {
        for (trigger in 0..3) {
            window.reads = 0
            loadLegacyGesture(trigger, false, if (trigger % 2 == 0) "DRAG" else "EDGE")
            press()
            main.idleFor(1749, TimeUnit.MILLISECONDS)
            assertFalse(controller.isActive())
            main.idleFor(1, TimeUnit.MILLISECONDS)
            assertTrue("old trigger $trigger", controller.isActive())
            val metrics = service.resources.displayMetrics
            val centerX = metrics.widthPixels / 2f
            val centerY = metrics.heightPixels / 2f
            source.onPointerEvent(MotionEvent.ACTION_MOVE, centerX, centerY, 3100L)
            main.idle()
            assertTrue(controller.isActive())
            assertEquals(centerX, ReflectionHelpers.getField<Float>(controller, "lastX"))
            assertEquals(centerY, ReflectionHelpers.getField<Float>(controller, "lastY"))
            liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
            assertFalse(controller.hasGesture())
            main.idleFor(200, TimeUnit.MILLISECONDS)
        }
    }

    @Test
    fun aVerticalScrollStillDiscardsTheEarlySurfaceCrop() {
        loadLegacyGesture()
        press("android.view.SurfaceView")
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, 216f, 280L)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 170f, 216f, 320L)
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
    }

    @Test
    fun switchingDuringTheInitialPressDoesNotInspectTheNewApp() {
        loadLegacyGesture()
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = "next.app"
        })
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertEquals(0, window.reads)
        assertEquals(0, screenshots.count)
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
    }

    @Test
    fun aDisabledApplicationIsNeverCropped() {
        loadLegacyGesture(rule = "OFF")
        window.role = "android.widget.ImageView"
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(2000, TimeUnit.MILLISECONDS)
        assertEquals(0, screenshots.count)
        assertFalse(controller.isActive())
        assertFalse(cardClaimed())
    }

    @Test
    fun switchingAfterTheFirstMoveCancelsTheVisibleTexture() {
        loadLegacyGesture()
        press("android.view.TextureView")
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 141f, 210f, 3100L)
        main.idle()
        assertTrue(controller.isActive())
        openMenu("other.app")
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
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
        HoldLog.configure(service, false)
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
        main.idleFor(1000, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        assertEquals(1, window.reads)
    }

    private fun liftAndCheck(expected: HoldDiagnostics.Outcome) {
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 2001L)
        main.idle()
        assertEquals(expected, HoldDiagnostics.recent.value?.outcome)
    }

    @Test
    fun debugOffErasesResultsWithoutDisablingTheGestureOrRequiringAServiceRestart() {
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
        DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("hold_drag", true)
            putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        }).saveLocal(service)
        source.setDebugEnabled(false)
        assertNull(HoldDiagnostics.recent.value)
        window.reads = 0
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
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
        main.idleFor(1750, TimeUnit.MILLISECONDS)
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
        main.idleFor(1750, TimeUnit.MILLISECONDS)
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
                AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW to
                    if (Build.VERSION.SDK_INT >= 34) HoldDiagnostics.Outcome.IMAGE_PROTECTED
                    else HoldDiagnostics.Outcome.IMAGE,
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
                main.idleFor(1000, TimeUnit.MILLISECONDS)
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
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        assertEquals(0, window.reads)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.UNSTABLE)
    }

    @Test
    fun unmarkedTilesAreReportedSeparatelyFromMissingWindows() {
        window.role = "android.widget.FrameLayout"
        window.label = ""
        for (unavailable in listOf(false, true)) {
            window.reads = 0
            window.unavailable = unavailable
            source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
            main.idleFor(250, TimeUnit.MILLISECONDS)
            worker.submit {}.get(5, TimeUnit.SECONDS)
            main.idleFor(50, TimeUnit.MILLISECONDS)
            worker.submit {}.get(5, TimeUnit.SECONDS)
            main.idleFor(1700, TimeUnit.MILLISECONDS)
            source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 2001L)
            main.idle()
            assertEquals(2, window.reads)
            assertFalse(controller.hasGesture())
            assertEquals(0, screenshots.count)
            val reason = if (unavailable) HoldDiagnostics.Outcome.WINDOW_READ_FAILED else HoldDiagnostics.Outcome.NO_REGION
            assertEquals(reason, HoldDiagnostics.recent.value?.outcome)
            val log = HoldLog.entries.value.filter { it.number == HoldDiagnostics.recent.value!!.number }
            if (!unavailable) {
                assertTrue(log.any { it.step == HoldLog.Step.REGION_BLANK && it.elapsed < 1000L })
                assertFalse(cardClaimed())
            }
        }
    }

    @Test
    fun anEmptyTargetIsReportedAfterOneRetry() {
        // The point is outside the only node. A blank but bounded View may still support OCR.
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 20f, 125f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(50, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idleFor(1700, TimeUnit.MILLISECONDS)
        assertEquals(2, window.reads)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.NO_TARGET)
    }

    @Test
    fun movementBeforeTheDeadlineReleasesTheFrameAndExplainsTheFailure() {
        press("android.widget.ImageView")
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 150f, 200f, 260L)
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.MOVED)
    }

    @Test
    fun aPullAtOnePointSevenSecondsKeepsTheImageUnderTheMenuUntilTwoSeconds() {
        press("android.widget.ImageView")
        val original = screenshots.frame!!
        openMenu("sample.app")
        main.idleFor(700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 80f, 225f, 1700L)
        main.idleFor(299, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 50f, 285f, 1999L)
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
        main.idleFor(700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, edge, 1700L)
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
        main.idleFor(700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, edge - 30f, 1700L)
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
        main.idleFor(850, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 115f, 224f, 1850L)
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
    fun aPlayerLongPressLeavesTheOriginalGestureAloneWithoutCapturingOrClaimingTheCard() {
        window.role = "android.widget.VideoView"
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        assertFalse(cardClaimed())
        window.role = "android.widget.ImageView"
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        assertEquals(1, window.reads)
        assertEquals(0, screenshots.count)
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
        liftAndCheck(HoldDiagnostics.Outcome.VIDEO)
    }

    @Test
    fun originalTextureIsUsedOnceEvenWhenMenuCoversTheSurface() {
        press("android.view.TextureView")
        val original = screenshots.frame!!
        window.role = "android.widget.TextView"
        openMenu("sample.app")
        main.idleFor(1000, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertSame(original, content.bitmap)
        assertEquals("image/png", content.mimeType())
        assertEquals(1, window.reads)
        assertEquals(1, screenshots.count)
    }

    @Test
    fun latePullReleasedJustBeforeTwoSecondsReportsTheActualDuration() {
        press("android.widget.ImageView")
        openMenu("sample.app")
        main.idleFor(700, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 50f, 285f, 1700L)
        main.idleFor(299, TimeUnit.MILLISECONDS)
        liftAndCheck(HoldDiagnostics.Outcome.SHORT)
        assertEquals(1999L, HoldDiagnostics.recent.value!!.durationMs)
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun releasingDuringAnImageMenuDiscardsTheCropWithoutShowingAnything() {
        press("android.widget.ImageView")
        openMenu("sample.app")
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 1001L)
        main.idleFor(1500, TimeUnit.MILLISECONDS)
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
        main.idleFor(1000, TimeUnit.MILLISECONDS)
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
        main.idleFor(1750, TimeUnit.MILLISECONDS)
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

    @Suppress("DEPRECATION")
    private fun surface(id: Int, type: Int, focused: Boolean = false, active: Boolean = focused): AccessibilityWindowInfo =
        AccessibilityWindowInfo.obtain().also { info ->
            Shadow.extract<ShadowAccessibilityWindowInfo>(info).apply {
                setId(id)
                setType(type)
                setFocused(focused)
                setActive(active)
            }
        }

    private fun announce(id: Int, pkg: String, vararg surfaces: AccessibilityWindowInfo) {
        window.setWindows(surfaces.toList())
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        Shadow.extract<ShadowAccessibilityRecord>(event).setWindowId(id)
        event.packageName = pkg
        service.onAccessibilityEvent(event)
        main.idle()
        window.setWindows(emptyList())
    }

    @Test
    fun aCoverWithoutAnImageRoleUsesOnlyItsOwnBounds() {
        window.label = ""
        window.viewId = "sample.app:id/video_cover"
        press("android.widget.FrameLayout")
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        assertEquals(1, screenshots.count)
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        assertSame(screenshots.frame, ReflectionHelpers.getField<CapturedContent>(session, "payload").bitmap)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
    }

    @Test
    fun aFeedCoverClaimsBothPortalCardRequestsBeforePreviewAndReleasesOnUp() {
        service.getSharedPreferences("drag_share_settings", 0).edit().putLong("hold_duration_ms", 1200L).commit()
        window.label = ""
        window.viewId = "sample.app:id/cover_layout"
        window.withCoverLayer = true
        press("android.widget.FrameLayout")
        advanceHoldTo(392)
        assertTrue(cardClaimed())
        advanceHoldTo(422)
        assertTrue(cardClaimed())
        assertFalse(controller.hasGesture())
        val image = portalBitmap()
        assertTrue(portalOffer(requireNotNull(portalRequest()), image))
        advanceHoldTo(1200)
        assertTrue(controller.isActive())
        assertSame(screenshots.frame, previewContent().bitmap)
        assertTrue(previewContent().fileScan?.hasCrop() == true)
        assertEquals(1, dragToMenu().count { it.key() == DropTools.RECOGNIZE })
        val lock = HoldLog.entries.value.single { it.step == HoldLog.Step.REGION_LOCKED }
        assertTrue(lock.elapsed < 392L)
        // The two queries above are independent. The log intentionally coalesces each step.
        assertEquals(1, HoldLog.entries.value.count { it.step == HoldLog.Step.PORTAL_CARD_SKIPPED })
        source.onPointerEvent(MotionEvent.ACTION_UP, 112f, 200f, 3400L)
        assertFalse(cardClaimed())
        main.idle()
        assertFalse(controller.hasGesture())
        assertEquals(1, screenshots.count)
    }

    private fun holdNamedPicture() {
        window.label = "image.png"
        window.longClick = true
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press("android.view.View")
        main.idleFor(2524, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
    }

    private fun windowsChanged(id: Int, changes: Int, vararg surfaces: AccessibilityWindowInfo) {
        window.setWindows(surfaces.toList())
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        Shadow.extract<ShadowAccessibilityRecord>(event).setWindowId(id)
        ReflectionHelpers.setField(event, "mWindowChangeTypes", changes)
        service.onAccessibilityEvent(event)
        main.idle()
        window.setWindows(emptyList())
    }

    private fun touchedSource() = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, active = true)
    private fun focusedPreview() = surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, true, false)
    private fun focusedSystem(id: Int) = surface(id, AccessibilityWindowInfo.TYPE_SYSTEM, true, false)
    private fun focusedCard() = focusedSystem(72).also {
        Shadow.extract<ShadowAccessibilityWindowInfo>(it).setTitle("TaplusMainFloatView")
    }

    @Test
    fun aPortalPaneWithoutAWindowBeforePreviewKeepsOnlyTheLockedPicture() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        window.label = ""
        window.viewId = "sample.app:id/video_cover"
        press("android.widget.FrameLayout")
        val token = requireNotNull(portalRequest())
        main.idleFor(300, TimeUnit.MILLISECONDS)
        announce(-1, PORTAL_PACKAGE, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true))
        assertTrue(cardClaimed())
        assertFalse(portalOffer(token, portalBitmap()))
        assertFalse(controller.isActive())
        main.idleFor(1450, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 142f, 315f, 2120L)
        main.idle()
        assertEquals(315f, ReflectionHelpers.getField<Float>(controller, "lastY"))
        assertEquals(1, window.reads)
        assertEquals(1, screenshots.count)
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PANE_NO_ID })
        windowsChanged(72, AccessibilityEvent.WINDOWS_CHANGE_FOCUSED, touchedSource(), focusedSystem(72))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aMissingPortalWindowCannotStandInForAnInactiveSourceBeforePreview() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press()
        main.idleFor(300, TimeUnit.MILLISECONDS)
        announce(72, PORTAL_PACKAGE, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true, false))
        assertFalse(cardClaimed())
        main.idleFor(1450, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun ourMenuDoesNotReplaceTheFocusedPreviewOrAuthorizeAnUnrelatedOverlay() {
        holdNamedPicture()
        val held = ReflectionHelpers.getField<HoldOrigin>(source, "origin")
        val observed = SystemClock.uptimeMillis()
        main.idleFor(2, TimeUnit.MILLISECONDS)
        announce(91, service.packageName, touchedSource(), focusedPreview())
        announce(92, service.packageName, touchedSource(), focusedPreview(),
            surface(92, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertTrue(controller.isActive())
        assertTrue(held.permitsPortalPick(service.sceneGeneration, observed))
        main.idleFor(2, TimeUnit.MILLISECONDS)
        assertFalse(held.permitsPortalPick(service.sceneGeneration, SystemClock.uptimeMillis()))
        windowsChanged(92, AccessibilityEvent.WINDOWS_CHANGE_FOCUSED, touchedSource(),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY),
            surface(92, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY, true, false))
        assertTrue(controller.isActive())
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 160f, 320f, 2850L)
        main.idle()
        assertEquals(320f, ReflectionHelpers.getField<Float>(controller, "lastY"))
        windowsChanged(91, AccessibilityEvent.WINDOWS_CHANGE_REMOVED)
        windowsChanged(91, AccessibilityEvent.WINDOWS_CHANGE_FOCUSED, touchedSource(), focusedPreview())
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun theImageStillFollowsTheFingerWhenOurPreviewReportsFocusAtTwoSeconds() {
        service.getSharedPreferences("drag_share_settings", 0).edit().putLong("hold_duration_ms", 1200L).commit()
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press("android.widget.ImageView")
        main.idleFor(950, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        main.idleFor(844, TimeUnit.MILLISECONDS)
        announce(91, service.packageName, touchedSource(), focusedPreview())
        windowsChanged(91, AccessibilityEvent.WINDOWS_CHANGE_FOCUSED, touchedSource(), focusedPreview())
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 142f, 315f, 2120L)
        main.idle()
        assertTrue(controller.isActive())
        assertEquals(315f, ReflectionHelpers.getField<Float>(controller, "lastY"))
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        assertSame(screenshots.frame, ReflectionHelpers.getField<CapturedContent>(session, "payload").bitmap)
        assertEquals(1, window.reads)
        assertEquals(1, screenshots.count)
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.OVERLAY_FOCUS })
        source.onPointerEvent(MotionEvent.ACTION_UP, 142f, 315f, 2741L)
        main.idle()
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
    }

    @Test
    fun portalFocusBeforeThePreviewSurvivesOurNoticeButCannotTransferToAnotherSystemWindow() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press("android.widget.ImageView")
        main.idleFor(300, TimeUnit.MILLISECONDS)
        announce(72, PORTAL_PACKAGE, touchedSource(), focusedSystem(72))
        assertTrue(cardClaimed())
        assertFalse(controller.isActive())
        main.idleFor(1450, TimeUnit.MILLISECONDS)
        announce(91, service.packageName, touchedSource(), focusedSystem(72),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertTrue(controller.isActive())
        assertEquals(1, screenshots.count)
        assertEquals(1, window.reads)
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_OVERLAY })
        windowsChanged(73, AccessibilityEvent.WINDOWS_CHANGE_FOCUSED, touchedSource(), focusedSystem(73))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    private fun activePortal() = surface(72, AccessibilityWindowInfo.TYPE_SYSTEM, true, true).also {
        Shadow.extract<ShadowAccessibilityWindowInfo>(it).setLayer(9)
    }

    @Test
    fun aMatchedActivePortalAboveTheOnlySourceWindowCanRetainAPress() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press("android.widget.ImageView")
        main.idleFor(300, TimeUnit.MILLISECONDS)
        announce(72, PORTAL_PACKAGE, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), activePortal())
        assertTrue(cardClaimed())
        main.idleFor(1450, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_FRONT })
        windowsChanged(17, AccessibilityEvent.WINDOWS_CHANGE_ACTIVE, activePortal(),
            surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), surface(17, AccessibilityWindowInfo.TYPE_APPLICATION))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aPassiveSplashDoesNotForgetTheActiveCardOrAnInFlightAttachment() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        pressFilenameRow()
        val token = requireNotNull(portalRequest())
        main.idleFor(300, TimeUnit.MILLISECONDS)
        announce(72, PORTAL_PACKAGE, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), activePortal())
        announce(73, PORTAL_PACKAGE, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), activePortal(),
            surface(73, AccessibilityWindowInfo.TYPE_SYSTEM))
        assertTrue(cardClaimed())
        assertTrue(portalOffer(token, portalBitmap()))
        assertTrue(dragToMenu().any { it.key() == DropTools.RECOGNIZE })
        assertEquals(0, screenshots.count)
        assertEquals(1, window.reads)
    }

    @Test
    fun aNewPickInsideThePortalCardCannotReplaceTheHeldAttachment() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        pressFilenameRow()
        main.idleFor(300, TimeUnit.MILLISECONDS)
        announce(72, PORTAL_PACKAGE, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), activePortal())
        main.idleFor(2, TimeUnit.MILLISECONDS)
        assertNull(portalRequest())
        assertTrue(dragToMenu().any { it.key() == DropTools.PICK_SCAN })
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_REJECTED })
    }

    @Test
    fun delayedPortalNotificationUsesEventTimeAndRejectsANewerPick() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        pressFilenameRow()
        val event = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = PORTAL_PACKAGE
            eventTime = SystemClock.uptimeMillis()
        }
        Shadow.extract<ShadowAccessibilityRecord>(event).setWindowId(72)
        main.idleFor(50, TimeUnit.MILLISECONDS)
        val token = requireNotNull(portalRequest())
        main.idleFor(50, TimeUnit.MILLISECONDS)
        window.setWindows(listOf(surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), activePortal()))
        service.onAccessibilityEvent(event)
        assertTrue(cardClaimed())
        assertFalse(portalOffer(token, portalBitmap()))
        assertTrue(dragToMenu().any { it.key() == DropTools.PICK_SCAN })
    }

    @Test
    fun anInterveningScrollCannotBeClearedByAConfirmedPortalWindow() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        pressFilenameRow()
        val token = requireNotNull(portalRequest())
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED))
        announce(72, PORTAL_PACKAGE, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), activePortal())
        assertFalse(portalOffer(token, portalBitmap()))
        assertTrue(dragToMenu().any { it.key() == DropTools.PICK_SCAN })
    }

    @Test
    fun anUnattributedActiveSystemLayerCannotClaimThePress() {
        holdNamedPicture()
        announce(91, service.packageName, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), activePortal(),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertFalse(controller.hasGesture())
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.OTHER_SYSTEM })
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aPortalPaneWithoutAnIdCannotHideAnActiveSecondApplication() {
        holdNamedPicture()
        announce(-1, PORTAL_PACKAGE, touchedSource(), focusedCard(),
            surface(32, AccessibilityWindowInfo.TYPE_APPLICATION, active = true))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun ourFirstNoticeCanRecognizeAnExistingPortalCardButNotAReplacementDialog() {
        holdNamedPicture()
        announce(91, service.packageName, touchedSource(), focusedCard(),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertTrue(controller.isActive())
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_CARD })
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 160f, 320f, 2850L)
        main.idle()
        assertEquals(320f, ReflectionHelpers.getField<Float>(controller, "lastY"))
        windowsChanged(72, AccessibilityEvent.WINDOWS_CHANGE_FOCUSED, touchedSource(), focusedSystem(72))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aPortalNoticeWithoutAnIdDoesNotClaimAnUnknownSystemDialog() {
        holdNamedPicture()
        announce(-1, PORTAL_PACKAGE, touchedSource(), focusedSystem(72))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aPassivePortalLayerCanAnnounceTheCardButTheTouchedSourceMustRemainActive() {
        holdNamedPicture()
        announce(73, PORTAL_PACKAGE, touchedSource(), focusedCard(), surface(73, AccessibilityWindowInfo.TYPE_SYSTEM))
        assertTrue(controller.isActive())
        windowsChanged(16, AccessibilityEvent.WINDOWS_CHANGE_ACTIVE,
            surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), focusedCard())
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun ourNoticeAloneCannotClaimAFocusedSystemDialog() {
        holdNamedPicture()
        announce(91, service.packageName, touchedSource(), focusedSystem(72),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun ourMatchedOverlayCannotHideADisappearingOriginalWindow() {
        holdNamedPicture()
        announce(91, service.packageName, surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun ourSettingsWindowIsNotAPreviewEvenWhileOriginalFocusIsReported() {
        holdNamedPicture()
        announce(91, service.packageName, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true),
            surface(91, AccessibilityWindowInfo.TYPE_APPLICATION))
        assertFalse(controller.hasGesture())
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.OWN_ACTIVITY })
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aSameAppPaneNeedsItsOwnNoticeAndLosesThatAssociationWhenRemoved() {
        holdNamedPicture()
        announce(22, "sample.app")
        fun showOverlay() = announce(91, service.packageName,
            surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true, false),
            surface(22, AccessibilityWindowInfo.TYPE_APPLICATION, active = true),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        showOverlay()
        assertTrue(controller.isActive())
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.SOURCE_PANE })
        windowsChanged(22, AccessibilityEvent.WINDOWS_CHANGE_REMOVED)
        showOverlay()
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aSameAppPaneCannotStandInForTheOriginalInputFocus() {
        holdNamedPicture()
        announce(22, "sample.app")
        announce(91, service.packageName, touchedSource(), surface(22, AccessibilityWindowInfo.TYPE_APPLICATION, true),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun nonInteractivePaneAnnouncementsLeaveTheFocusedPictureDraggable() {
        holdNamedPicture()
        // A pane can have no interactive entry, a missing id or a non-focused window.
        for ((id, pkg) in listOf(90 to service.packageName, -1 to "transient.ui", 16 to "transient.ui")) {
            announce(id, pkg, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true))
            assertTrue("pane $id cancelled the preview", controller.isActive())
        }
        announce(22, "transient.ui", surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true),
            surface(22, AccessibilityWindowInfo.TYPE_APPLICATION))
        assertTrue(controller.isActive())
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 160f, 320f, 2800L)
        main.idle()
        assertTrue(controller.isActive())
        assertEquals(320f, ReflectionHelpers.getField<Float>(controller, "lastY"))
        assertEquals(1, window.reads)
        assertEquals(1, screenshots.count)
        assertTrue(cardClaimed())
        main.idleFor(1435, TimeUnit.MILLISECONDS)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
        assertFalse(controller.hasGesture())
        val steps = HoldLog.entries.value.map { it.step }
        assertTrue(steps.contains(HoldLog.Step.MOVE))
        assertFalse(steps.contains(HoldLog.Step.CANCEL))
    }

    @Test
    fun aFocusedReplacementStillCancelsEvenWithAnAnnouncementFromOurOverlay() {
        holdNamedPicture()
        announce(91, service.packageName, surface(16, AccessibilityWindowInfo.TYPE_APPLICATION),
            surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY),
            surface(25, AccessibilityWindowInfo.TYPE_APPLICATION, true))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun anUnknownWindowWithoutPositiveSourceFocusStillCancelsImmediately() {
        holdNamedPicture()
        announce(-1, "unknown.pane", surface(16, AccessibilityWindowInfo.TYPE_APPLICATION))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun anActiveSecondApplicationCannotUseTheFirstApplicationsInputFocus() {
        holdNamedPicture()
        val next = surface(17, AccessibilityWindowInfo.TYPE_APPLICATION)
        Shadow.extract<ShadowAccessibilityWindowInfo>(next).setActive(true)
        announce(17, "another.app", surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true), next)
        assertFalse(controller.isActive())
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.FOCUS_TRANSFER })
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun aLaterFocusChangeCancelsAnUnlistedPaneEvenWithoutAnotherPackageEvent() {
        holdNamedPicture()
        announce(19, "transient.ui", surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true))
        assertTrue(controller.isActive())
        window.setWindows(listOf(surface(16, AccessibilityWindowInfo.TYPE_APPLICATION),
            surface(26, AccessibilityWindowInfo.TYPE_APPLICATION, true)))
        val change = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOWS_CHANGED)
        ReflectionHelpers.setField(change, "mWindowChangeTypes", AccessibilityEvent.WINDOWS_CHANGE_FOCUSED)
        Shadow.extract<ShadowAccessibilityRecord>(change).setWindowId(26)
        service.onAccessibilityEvent(change)
        main.idle()
        assertFalse(controller.isActive())
        assertFalse(cardClaimed())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    private fun openFileMenu(): List<ShareTarget> {
        window.label = "读书会-扫码测试.png"
        press()
        return dragToMenu()
    }

    private fun dragToMenu(): List<ShareTarget> {
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 112f, service.resources.displayMetrics.heightPixels - 38f, 3200L)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        val items = ReflectionHelpers.getField<List<android.view.View>>(controller, "menuItems")
        return items.map { it.tag as ShareTarget }
    }

    private fun pressFilenameRow() {
        window.frameBounds = Rect(30, 178, 250, 220)
        window.label = "读书会-扫码测试.png"
        press()
    }

    private fun portalRequest(image: Boolean = true, observed: Long = SystemClock.uptimeMillis()) =
        PortalImageBridge.request(DragShareSettings.readLocal(service), Bundle().apply {
            putString("source", "sample.app")
            putLong("observed", observed)
            putParcelable("point", PointF(100f, 200f))
            putParcelable("bounds", Rect(window.frameBounds))
            putBoolean("image", image)
        })

    private fun portalBitmap() = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)

    private fun portalOffer(token: String, bitmap: Bitmap) =
        PortalImageBridge.offer(DragShareSettings.readLocal(service), token, bitmap).also { accepted ->
            if (!accepted) bitmap.recycle()
        }

    private fun shortFilenamePreview() {
        service.getSharedPreferences("drag_share_settings", 0).edit().putLong("hold_duration_ms", 1200L).commit()
        pressFilenameRow()
        advanceHoldTo(1199L)
        assertFalse(controller.hasGesture())
        advanceHoldTo(1200L)
        assertTrue(controller.isActive())
    }

    // Adding the window can itself advance Robolectric's uptime. All boundaries refer to
    // the original DOWN, including the deadline, not to the end of a previous idleFor().
    private fun advanceHoldTo(elapsed: Long) {
        val held = ReflectionHelpers.getField<HoldOrigin>(source, "origin")
        val remaining = held.downAt + elapsed - SystemClock.uptimeMillis()
        check(remaining >= 0)
        main.idleFor(remaining, TimeUnit.MILLISECONDS)
    }

    private fun previewContent(): CapturedContent =
        ReflectionHelpers.getField(ReflectionHelpers.getField<Any>(controller, "session"), "payload")

    @Test
    fun aMatchingCallbackAt1210msUpgradesOnlyTheScannerOnThe1200msPreview() {
        HoldLog.clear()
        shortFilenamePreview()
        val original = previewContent()
        assertFalse(original.fileScan!!.hasCrop())
        advanceHoldTo(1210L)
        assertTrue(PortalImageBridge.waiting(DragShareSettings.readLocal(service)))
        val token = requireNotNull(portalRequest())
        val image = portalBitmap()
        assertTrue(portalOffer(token, image))
        main.idle()
        assertSame(original, previewContent())
        assertEquals(window.label, original.text)
        assertNull(original.bitmap)
        assertTrue(original.fileScan!!.hasPortal)
        assertEquals(0, screenshots.count)
        assertEquals(1, window.reads)
        val menu = dragToMenu()
        assertTrue(menu.any { it.isTextSegmentation() })
        assertEquals(1, menu.count { it.key() == DropTools.RECOGNIZE })
        assertFalse(menu.any { it.key() == DropTools.PICK_SCAN })
        val entries = HoldLog.entries.value
        val preview = entries.single { it.step == HoldLog.Step.PREVIEW }
        assertEquals(1200L, entries.single { it.step == HoldLog.Step.FILE_PICK }.elapsed)
        assertTrue(preview.elapsed in 1200L until 1210L)
        for (step in listOf(HoldLog.Step.PORTAL_PROBE, HoldLog.Step.PORTAL_MATCH,
                HoldLog.Step.PORTAL_RECEIVED, HoldLog.Step.PORTAL_LATE)) {
            val entry = entries.single { it.step == step }
            assertEquals(preview.number, entry.number)
            assertEquals(1210L, entry.elapsed)
        }
        assertFalse(entries.any { it.step == HoldLog.Step.PORTAL_NONE })
        assertFalse(HoldLog.report(service).contains(token))
        assertFalse(HoldLog.report(service).contains(window.label))
        val point = hoverCopy()
        source.onPointerEvent(MotionEvent.ACTION_UP, point.x, point.y, 3700L)
        main.idle()
        val clipboard = service.getSystemService(android.content.ClipboardManager::class.java)
        assertEquals(window.label, clipboard.primaryClip!!.getItemAt(0).text)
        assertTrue(image.isRecycled)
    }

    @Test
    fun aMatchedInFlightImageCanArriveAfterPreviewWithoutReplacingTheSharedRegion() {
        window.label = ""
        press("android.widget.ImageView")
        val token = requireNotNull(portalRequest())
        main.idleFor(1760, TimeUnit.MILLISECONDS)
        val original = previewContent()
        val image = portalBitmap()
        assertTrue(portalOffer(token, image))
        main.idle()
        assertTrue(original.fileScan!!.hasPortal)
        assertSame(screenshots.frame, original.bitmap)
        assertEquals(1, screenshots.count)
        source.onPointerEvent(MotionEvent.ACTION_CANCEL, 100f, 200f, 2020L)
        main.idle()
        assertTrue(image.isRecycled)
        assertFalse(original.fileScan!!.hasCrop())
    }

    @Test
    fun movementSealsTheScannerEvenBeforeTheMainThreadHandlesTheFirstMove() {
        shortFilenamePreview()
        val token = requireNotNull(portalRequest())
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 145f, 200f, 1210L)
        assertFalse(portalOffer(token, portalBitmap()))
        assertNull(portalRequest())
        assertTrue(dragToMenu().any { it.key() == DropTools.PICK_SCAN })
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_MOVED })
    }

    @Test
    fun pullingEarlyThenReturningToTheOriginalPointDoesNotReopenTheImageRequest() {
        pressFilenameRow()
        val token = requireNotNull(portalRequest())
        main.idleFor(1450, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 165f, 240f, 1700L)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, 200f, 1750L)
        main.idleFor(310, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        assertFalse(portalOffer(token, portalBitmap()))
        assertNull(portalRequest())
        assertFalse(previewContent().fileScan!!.hasCrop())
    }

    @Test
    fun aSilentSwitchBeforeTheQueuedImageAttachesRejectsItEvenWithoutAWindowNotice() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        shortFilenamePreview()
        val image = portalBitmap()
        assertTrue(portalOffer(requireNotNull(portalRequest()), image))
        window.setWindows(listOf(surface(16, AccessibilityWindowInfo.TYPE_APPLICATION),
            surface(17, AccessibilityWindowInfo.TYPE_APPLICATION, true)))
        main.idle()
        assertTrue(image.isRecycled)
        assertFalse(previewContent().fileScan!!.hasCrop())
    }

    @Test
    fun anInFlightOfferSurvivesOurVerifiedPreviewButRefusesANewSelectionInsideIt() {
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        val observed = SystemClock.uptimeMillis() + 500L
        shortFilenamePreview()
        announce(91, service.packageName, touchedSource(), focusedPreview())
        main.idleFor(10, TimeUnit.MILLISECONDS)
        assertNull(portalRequest())
        val token = requireNotNull(portalRequest(observed = observed))
        val image = portalBitmap()
        assertTrue(portalOffer(token, image))
        window.setWindows(listOf(touchedSource(), focusedPreview()))
        main.idle()
        assertTrue(previewContent().fileScan!!.hasPortal)
        source.cancel()
        assertTrue(image.isRecycled)
    }

    @Test
    fun pausingAfterPreviewRejectsAnOutstandingRequestWithoutWaitingForExpiry() {
        shortFilenamePreview()
        val token = requireNotNull(portalRequest())
        DragShareSettings.fromBundle(DragShareSettings.readLocal(service).toBundle().apply {
            putLong("pause_until_millis", System.currentTimeMillis() + 60_000L)
        }).saveLocal(service)
        assertFalse(portalOffer(token, portalBitmap()))
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_DISABLED })
    }

    @Test
    fun theExtraWindowEndsAtTheConfiguredHoldPlus250msAndNeverExtendsOnAProbe() {
        shortFilenamePreview()
        advanceHoldTo(1449L)
        val token = requireNotNull(portalRequest())
        advanceHoldTo(1450L)
        assertFalse(portalOffer(token, portalBitmap()))
        assertNull(portalRequest())
        assertTrue(dragToMenu().any { it.key() == DropTools.PICK_SCAN })
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_EXPIRED })
    }

    @Test
    fun upCancelsAQueuedImageWithoutWaitingOrReusingItOnTheNextPress() {
        shortFilenamePreview()
        val token = requireNotNull(portalRequest())
        val image = portalBitmap()
        assertTrue(portalOffer(token, image))
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 1201L)
        assertTrue(image.isRecycled)
        assertNull(portalRequest())
        main.idle()
        assertFalse(controller.hasGesture())
        window.reads = 0
        shortFilenamePreview()
        assertFalse(portalOffer(token, portalBitmap()))
        assertFalse(previewContent().fileScan!!.hasCrop())
    }

    @Test
    fun scrollBetweenOfferAndUiDeliveryInvalidatesTheQueuedImage() {
        shortFilenamePreview()
        val image = portalBitmap()
        assertTrue(portalOffer(requireNotNull(portalRequest()), image))
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED))
        main.idle()
        assertTrue(image.isRecycled)
        assertTrue(dragToMenu().any { it.key() == DropTools.PICK_SCAN })
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_REJECTED })
    }

    @Test
    fun hidingRecognitionAfterAnOfferDiscardsTheImageAndPreservesTheFilename() {
        shortFilenamePreview()
        val image = portalBitmap()
        assertTrue(portalOffer(requireNotNull(portalRequest()), image))
        DragShareSettings.fromBundle(DragShareSettings.readLocal(service).toBundle().apply {
            putStringArrayList("hidden_targets", arrayListOf(DropTools.RECOGNIZE))
        }).saveLocal(service)
        main.idle()
        assertTrue(image.isRecycled)
        assertEquals(window.label, previewContent().text)
        assertFalse(previewContent().fileScan!!.hasCrop())
    }

    private fun assertFileFallback(issue: HoldLog.Step, failure: HoldDiagnostics.Outcome? = null) {
        val entries = HoldLog.entries.value.filter { it.step.name.startsWith("FILE_") }
        assertEquals(listOf(HoldLog.Step.FILE_PICK, issue), entries.map { it.step })
        assertEquals(entries.first().number, entries.last().number)
        assertEquals(failure, entries.last().outcome)
        assertFalse(HoldLog.report(service).contains(window.label))
    }

    @Test
    fun aFileNameExposedAsTextCanScanItsTileWithoutLosingSegmentation() {
        val menu = openFileMenu()
        assertTrue(menu.any { it.isTextSegmentation() })
        assertTrue(menu.any { it.key() == DropTools.RECOGNIZE })
        assertEquals(1, screenshots.count)
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.FILE_REGION })
        assertFalse(HoldLog.entries.value.any { it.step == HoldLog.Step.FILE_PICK })
        assertFalse(HoldLog.report(service).contains(window.label))
        source.cancel()
        main.idle()
        assertTrue(screenshots.frame!!.isRecycled)
    }

    @Test
    fun smallFilenameOnlyOffersExplicitImagePickingWithoutCapturingNeighbours() {
        window.frameBounds = Rect(30, 178, 250, 218)
        val menu = openFileMenu()
        assertTrue(menu.any { it.isTextSegmentation() })
        assertTrue(menu.any { it.key() == DropTools.PICK_SCAN })
        assertFalse(menu.any { it.key() == DropTools.RECOGNIZE })
        assertEquals(0, screenshots.count)
        assertFileFallback(HoldLog.Step.FILE_SHAPE)
    }

    @Test
    fun aPortalImageLetsANarrowFilenameScanDirectlyAndKeepsItsTextTools() {
        pressFilenameRow()
        val filename = window.label
        val token = requireNotNull(portalRequest())
        val image = portalBitmap()
        assertTrue(portalOffer(token, image))
        assertFalse(controller.hasGesture())
        openMenu("sample.app")
        val menu = dragToMenu()
        assertEquals(1, menu.count { it.key() == DropTools.RECOGNIZE })
        assertFalse(menu.any { it.key() == DropTools.PICK_SCAN })
        assertTrue(menu.any { it.isTextSegmentation() })
        assertEquals(0, screenshots.count)
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val payload = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertEquals(filename, payload.text)
        assertNull(payload.bitmap)
        assertTrue(payload.fileScan!!.hasCrop())
        val report = HoldLog.report(service)
        assertFalse(report.contains(filename))
        assertFalse(report.contains(token))
        source.cancel()
        main.idle()
        assertTrue(image.isRecycled)
    }

    @Test
    fun aFilenameButtonCanReceiveTheHeldAttachmentWithoutSamplingItsIcon() {
        window.frameBounds = Rect(30, 178, 250, 220)
        window.label = "attachment.png"
        press("android.widget.Button")
        val image = portalBitmap()
        assertTrue(portalOffer(requireNotNull(portalRequest()), image))
        val menu = dragToMenu()
        assertTrue(menu.any { it.key() == DropTools.RECOGNIZE })
        assertFalse(menu.any { it.key() == DropTools.PICK_SCAN })
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_BITMAP })
        assertEquals(0, screenshots.count)
        source.cancel()
        main.idle()
        assertTrue(image.isRecycled)
    }

    @Test
    fun anAttachmentIconPressUsesTheValidatedRowAndNeverSamplesTheIcon() {
        window.frameBounds = Rect(70, 168, 280, 230)
        window.label = ""
        window.withAttachmentChildren = true
        press("android.widget.Button")
        assertEquals(0, screenshots.count)
        assertNull(PortalImageBridge.request(DragShareSettings.readLocal(service), Bundle().apply {
            putString("source", "sample.app")
            putLong("observed", SystemClock.uptimeMillis())
            putParcelable("point", PointF(100f, 200f))
            putParcelable("bounds", Rect(78, 178, 120, 220))
            putBoolean("image", true)
        }))
        assertTrue(portalOffer(requireNotNull(portalRequest()), portalBitmap()))
        val menu = dragToMenu()
        assertTrue(menu.any { it.key() == DropTools.RECOGNIZE })
        assertTrue(menu.any { it.isTextSegmentation() })
        assertEquals(0, screenshots.count)
    }

    @Test
    fun aTextCallbackDoesNotTurnAFilenameButtonIntoARecognizedImage() {
        window.frameBounds = Rect(30, 178, 250, 220)
        window.label = "attachment.png"
        press("android.widget.Button")
        assertNull(portalRequest(image = false))
        val menu = dragToMenu()
        assertFalse(menu.any { it.key() == DropTools.RECOGNIZE })
        assertTrue(menu.any { it.key() == DropTools.PICK_SCAN })
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_TEXT })
        assertFileFallback(HoldLog.Step.FILE_ATTACHMENT)
        assertEquals(0, screenshots.count)
    }

    @Test
    fun excludedFilenameDoesNotMisreportAMissingCallback() {
        window.label = "attachment.png"
        press("android.widget.CheckBox")
        assertNull(portalRequest())
        dragToMenu()
        assertFileFallback(HoldLog.Step.FILE_PROTECTED)
        assertFalse(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_NONE })
        assertEquals(0, screenshots.count)
    }

    @Test
    fun aPortalImageForAnOrdinaryPictureOnlySuppliesTheScanner() {
        window.label = ""
        press("android.widget.ImageView")
        val image = portalBitmap()
        assertTrue(portalOffer(requireNotNull(portalRequest()), image))
        val menu = dragToMenu()
        assertEquals(1, menu.count { it.key() == DropTools.RECOGNIZE })
        assertFalse(menu.any { it.key() == DropTools.PICK_SCAN || it.isTextSegmentation() })
        assertEquals(1, screenshots.count)
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val payload = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertSame(screenshots.frame, payload.bitmap)
        val scan = requireNotNull(payload.fileScan)
        assertTrue(scan.hasCrop())
        assertFalse(image.isRecycled)
        source.onPointerEvent(MotionEvent.ACTION_CANCEL, 112f, 200f, 3300L)
        main.idle()
        assertTrue(image.isRecycled)
        assertFalse(scan.hasCrop())
    }

    @Test
    fun releasingAndPressingTheSameRowAgainCannotReuseAPortalRequest() {
        pressFilenameRow()
        val old = requireNotNull(portalRequest())
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 300L)
        main.idle()
        assertNull(portalRequest())
        window.reads = 0
        pressFilenameRow()
        val current = requireNotNull(portalRequest())
        assertNotEquals(old, current)
        assertFalse(portalOffer(old, portalBitmap()))
        val image = portalBitmap()
        assertTrue(portalOffer(current, image))
        source.onPointerEvent(MotionEvent.ACTION_CANCEL, 100f, 200f, 600L)
        main.idle()
        assertTrue(image.isRecycled)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun scrollingBetweenPortalRequestAndDeliveryKeepsOnlyTheFilename() {
        pressFilenameRow()
        val token = requireNotNull(portalRequest())
        service.onAccessibilityEvent(AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SCROLLED).apply {
            packageName = "sample.app"
        })
        assertFalse(portalOffer(token, portalBitmap()))
        assertNull(portalRequest())
        val menu = dragToMenu()
        assertTrue(menu.any { it.key() == DropTools.PICK_SCAN })
        assertFalse(menu.any { it.key() == DropTools.RECOGNIZE })
        assertEquals(0, screenshots.count)
    }

    @Test
    fun textReportsAndAnImageArrivingAfterTheMenuCannotReplaceThePicker() {
        pressFilenameRow()
        assertNull(portalRequest(image = false))
        val token = requireNotNull(portalRequest())
        val menu = dragToMenu()
        assertTrue(menu.any { it.key() == DropTools.PICK_SCAN })
        assertFalse(menu.any { it.key() == DropTools.RECOGNIZE })
        assertFalse(portalOffer(token, portalBitmap()))
        assertNull(portalRequest())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val payload = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertFalse(payload.fileScan!!.hasCrop())
        assertEquals(window.label, payload.text)
    }

    @Test
    fun screenshotFailureDoesNotRemoveTheOriginalFilenameOrOfferABrokenScan() {
        screenshots.failCapture = true
        val menu = openFileMenu()
        assertTrue(menu.any { it.isTextSegmentation() })
        assertTrue(menu.any { it.key() == DropTools.PICK_SCAN })
        assertFalse(menu.any { it.key() == DropTools.RECOGNIZE })
        assertEquals(1, screenshots.count)
        assertFileFallback(HoldLog.Step.FILE_CAPTURE, HoldDiagnostics.Outcome.IMAGE)
    }

    @Test
    fun anExpiredFilenameCropIsDiscardedEvenBeforeThePreview() {
        window.label = "photo.png"
        screenshots.deferred = true
        press()
        main.idleFor(501, TimeUnit.MILLISECONDS)
        requireNotNull(screenshots.reply).invoke()
        main.idleFor(1249, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        assertEquals(1, screenshots.count)
        assertFileFallback(HoldLog.Step.FILE_LATE)
    }

    @Test
    fun disablingDebugBeforeTheFilenameMenuLeavesPickingAvailableWithoutHistory() {
        DragShareSettings.fromBundle(Bundle().apply {
            putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        }).saveLocal(service)
        source.setDebugEnabled(false)
        screenshots.failCapture = true
        assertTrue(openFileMenu().any { it.key() == DropTools.PICK_SCAN })
        assertEquals(1, screenshots.count)
        assertTrue(HoldLog.entries.value.isEmpty())
    }

    @Test
    fun unresolvedFilenameCropNeverBlocksTheNextPictureOnAShortHold() {
        service.getSharedPreferences("drag_share_settings", 0).edit().putLong("hold_duration_ms", 500L).commit()
        window.label = "photo.png"
        screenshots.deferred = true
        press()
        main.idleFor(250, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 501L)
        main.idle()
        val old = screenshots.frame!!
        screenshots.deferred = false
        window.reads = 0
        press("android.widget.ImageView")
        requireNotNull(screenshots.reply).invoke()
        main.idleFor(250, TimeUnit.MILLISECONDS)
        assertTrue(old.isRecycled)
        assertFalse(screenshots.frame!!.isRecycled)
        assertTrue(controller.isActive())
        assertFileFallback(HoldLog.Step.FILE_PENDING)
    }

    @Test
    fun changingToTextOnlyWhileTheNodeLookupFinishesPreventsSampling() {
        window.label = "photo.png"
        val gate = java.util.concurrent.CountDownLatch(1)
        worker.submit { gate.await(5, TimeUnit.SECONDS) }
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(250, TimeUnit.MILLISECONDS)
        gate.countDown()
        worker.submit {}.get(5, TimeUnit.SECONDS)
        service.getSharedPreferences("drag_share_settings", 0).edit()
            .putString("app_rules", "sample.app=TEXT").commit()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        assertEquals(0, screenshots.count)
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertEquals(window.label, content.text)
        assertNull(content.fileScan)
    }

    @Test
    fun aLateFilenameCropCannotCaptureThePopupOrReplaceTheOriginalText() {
        window.label = "photo.png"
        screenshots.deferred = true
        press()
        openMenu("sample.app")
        requireNotNull(screenshots.reply).invoke()
        main.idleFor(1000, TimeUnit.MILLISECONDS)
        assertTrue(screenshots.frame!!.isRecycled)
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertEquals("photo.png", content.text)
        assertFalse(content.fileScan!!.hasCrop())
        assertFileFallback(HoldLog.Step.FILE_CHANGED)
    }

    @Test
    fun textOnlyRulesNeverSampleOrOfferFileScanning() {
        service.getSharedPreferences("drag_share_settings", 0).edit()
            .putString("app_rules", "sample.app=TEXT").commit()
        val menu = openFileMenu()
        assertTrue(menu.any { it.isTextSegmentation() })
        assertFalse(menu.any { it.key() == DropTools.PICK_SCAN || it.key() == DropTools.RECOGNIZE })
        assertEquals(0, screenshots.count)
    }

    @Test
    fun aChangedDurationAppliesAtTheNextDownWithoutRestartingTheService() {
        val prefs = service.getSharedPreferences("drag_share_settings", 0)
        prefs.edit().putLong("hold_duration_ms", 800L).commit()
        press()
        prefs.edit().putLong("hold_duration_ms", 500L).commit()
        main.idleFor(549, TimeUnit.MILLISECONDS)
        assertFalse(controller.isActive())
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 801L)
        main.idle()
        window.reads = 0
        press("android.widget.ImageView")
        main.idleFor(249, TimeUnit.MILLISECONDS)
        assertFalse(controller.isActive())
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
    }

    @Test
    fun aChatCardWithAFileNameAndImageHintOffersScanInsteadOfSegmentation() {
        window.label = "读书会-扫码测试.png"
        window.description = "[图片]"
        window.longClick = true
        press("android.view.View")
        checkImageTools()
    }

    @Test
    fun anUnlabelledWidePictureKeepsTheOriginalCropForScan() {
        window.label = ""
        window.longClick = true
        press("android.widget.FrameLayout")
        checkImageTools()
    }

    private fun checkImageTools() {
        val targets = dragToMenu()
        assertTrue(targets.any { it.key() == DropTools.RECOGNIZE })
        assertFalse(targets.any { it.isTextSegmentation() })
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.REGION_IMAGE })
        assertFalse(HoldLog.report(service).contains("读书会-扫码测试.png"))
        assertEquals(1, screenshots.count)
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        assertSame(screenshots.frame, ReflectionHelpers.getField<CapturedContent>(session, "payload").bitmap)
        // PNG staging may still be reading the bitmap after the overlay closes.
        source.cancel()
        main.idle()
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
        assertTrue(ReflectionHelpers.getField<Boolean>(session, "cancelled"))
        assertFalse(HoldLog.entries.value.any { it.step == HoldLog.Step.ACTION })
    }

    @Test
    fun aNamedImageMovesWithTheFingerAcrossTheCenterUntilTheRealUp() {
        window.label = "读书会-扫码测试.png"
        window.longClick = true
        press("android.view.View")
        openMenu("sample.app")
        main.idleFor(1000, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        assertEquals(1, screenshots.count)
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        assertSame(screenshots.frame, ReflectionHelpers.getField<CapturedContent>(session, "payload").bitmap)
        val middle = service.resources.displayMetrics.heightPixels / 2f
        for ((i, y) in listOf(202f, 219f, middle, middle + 26f).withIndex()) {
            source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, y, 3560L + i * 50)
            main.idleFor(50, TimeUnit.MILLISECONDS)
            assertTrue(controller.isActive())
            assertEquals(y, ReflectionHelpers.getField<Float>(controller, "lastY"))
        }
        assertEquals(1, window.reads)
        assertTrue(cardClaimed())
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
        assertFalse(cardClaimed())
        assertFalse(controller.hasGesture())
    }

    @Test
    fun aNonFocusedSystemPopupOrImeOverTheOriginalAppKeepsTheDrag() {
        val original = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        window.owner = original
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        for (type in listOf(AccessibilityWindowInfo.TYPE_INPUT_METHOD,
            AccessibilityWindowInfo.TYPE_SYSTEM, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY)) {
            // getWindows() supplies fresh instances. The service releases them after the event.
            announce(18, "transient.ui", surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true), surface(18, type))
            assertTrue("Window type $type", controller.isActive())
            assertTrue(cardClaimed())
        }
        announce(18, "other.app", surface(16, AccessibilityWindowInfo.TYPE_APPLICATION),
            surface(18, AccessibilityWindowInfo.TYPE_APPLICATION, true))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun ourWindowWithoutAnIdNeedsEvidenceOfAPreviewAndAForegroundOriginal() {
        val original = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        window.owner = original
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        val overlay = surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY)
        announce(-1, service.packageName, original, overlay)
        assertTrue(controller.isActive())
        announce(-1, service.packageName, surface(91, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY),
            surface(20, AccessibilityWindowInfo.TYPE_APPLICATION, true))
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.SWITCHED)
    }

    @Test
    fun anInterruptionOfFeedbackDoesNotReleaseAConfirmedPress() {
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        service.onInterrupt()
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 114f, 251f, 3500L)
        main.idle()
        assertTrue(controller.isActive())
        assertEquals(251f, ReflectionHelpers.getField<Float>(controller, "lastY"))
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun anInputCancellationAfterThePreviewIsNotReportedAsSuccess() {
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_CANCEL, 105f, 215f, 3500L)
        main.idle()
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
        assertEquals(HoldDiagnostics.Outcome.CANCELLED, HoldDiagnostics.recent.value?.outcome)
    }

    @Test
    fun namedImageInTheDefaultModernWindowSurvivesTheRecordedDragSequence() {
        DragShareSettings.defaults().saveLocal(service)
        source.setDebugEnabled(false)
        window.label = "午后读书会.png"
        window.longClick = true
        window.owner = surface(72, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press("android.view.View")
        openMenu("sample.app")
        main.idleFor(1000, TimeUnit.MILLISECONDS)
        val preview = ReflectionHelpers.getField<ModernOverlayWindow>(controller, "modernPreviewWindow")
        val layout = ReflectionHelpers.getField<android.view.WindowManager.LayoutParams>(controller, "previewParams")
        assertTrue(preview.isShowing())
        val y = layout.y
        main.idleFor(575, TimeUnit.MILLISECONDS)
        for ((index, delta) in listOf(2, 9, 24, 36, 56, 74, 96, 120).withIndex()) {
            val time = 3575L + index * 40L
            source.onPointerEvent(MotionEvent.ACTION_MOVE, 101f, 200f + delta, time)
            main.idleFor(40, TimeUnit.MILLISECONDS)
            if (index == 1) {
                announce(86, "temporary.ime", surface(72, AccessibilityWindowInfo.TYPE_APPLICATION, true),
                    surface(86, AccessibilityWindowInfo.TYPE_INPUT_METHOD))
                service.onInterrupt()
            }
            if (index == 2) {
                announce(-1, service.packageName, surface(72, AccessibilityWindowInfo.TYPE_APPLICATION, true),
                    surface(87, AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY))
            }
            assertTrue("move $index", controller.isActive() && preview.isShowing())
            assertEquals(200f + delta, ReflectionHelpers.getField<Float>(controller, "lastY"))
        }
        assertTrue(layout.y > y)
        assertTrue(cardClaimed())
        assertEquals(1, screenshots.count)
        assertEquals(1, window.reads)
        source.onPointerEvent(MotionEvent.ACTION_UP, 101f, 320f, 4580L)
        main.idleFor(500, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        assertFalse(preview.isShowing())
        assertFalse(cardClaimed())
    }

    @Test
    fun twoDistinctMovesInOneMillisecondKeepTheLatestPosition() {
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 108f, 240f, 3100L)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 113f, 265f, 3100L)
        main.idle()
        assertEquals(265f, ReflectionHelpers.getField<Float>(controller, "lastY"))
        assertTrue(controller.isActive())
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
    }

    @Test
    fun movingOutOfTheMenuHidesOnlyTheTargetsAndReEnteringWorks() {
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        val edge = service.resources.displayMetrics.heightPixels - 32f
        for ((i, target) in listOf(edge, 220f, edge).withIndex()) {
            source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, target, 3100L + i * 240)
            main.idleFor(240, TimeUnit.MILLISECONDS)
            assertEquals(target == edge, ReflectionHelpers.getField<Boolean>(controller, "menuShown"))
            assertTrue(controller.isActive())
            assertTrue(cardClaimed())
        }
        source.onPointerEvent(MotionEvent.ACTION_CANCEL, 100f, edge, 3950L)
        main.idle()
        assertFalse(controller.hasGesture())
    }

    @Test
    fun onlyAHoveredTargetReceivesTheTextAtRelease() = dropText(null)

    @Test
    fun aStillFocusedOriginalAfterAnUnknownPaneCanFinishTheDrop() = dropText(true)

    @Test
    fun silentlyChangedFocusAfterAnUnknownPaneBlocksDeliveryAtRelease() = dropText(false)

    @Test
    fun ownOverlayDoesNotPermitDeliveryAfterFocusMoves() =
        dropText(false, noticeType = AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY)

    @Test
    fun knownSystemPaneDoesNotPermitDeliveryAfterFocusMoves() =
        dropText(false, noticeType = AccessibilityWindowInfo.TYPE_SYSTEM)

    @Test
    fun releaseDuringFocusLossCannotBeDeliveredEvenIfFocusReturns() =
        dropText(false, releaseDuringCheck = true)

    private fun hoverCopy(): PointF {
        val edge = service.resources.displayMetrics.heightPixels - 38f
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 112f, edge, 3200L)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        val items = ReflectionHelpers.getField<List<android.view.View>>(controller, "menuItems")
        val copy = items.first { (it.tag as ShareTarget).isCopyTextToClipboard() }
        val location = IntArray(2)
        copy.getLocationOnScreen(location)
        val x = location[0] + copy.width / 2f
        val y = location[1] + copy.height / 2f
        source.onPointerEvent(MotionEvent.ACTION_MOVE, x, y, 3600L)
        main.idle()
        assertSame(copy.tag, ReflectionHelpers.getField<ShareTarget?>(controller, "selectedTarget"))
        return PointF(x, y)
    }

    @Test
    fun anUnlistedPortalNoticeCanFinishTheDropOnlyWithTheSameFocusedSystemWindow() {
        val clipboard = service.getSystemService(android.content.ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press()
        main.idleFor(300, TimeUnit.MILLISECONDS)
        announce(71, PORTAL_PACKAGE, touchedSource(), focusedCard())
        assertTrue(cardClaimed())
        main.idleFor(1450, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val copy = hoverCopy()
        assertNull(clipboard.primaryClip)
        window.setWindows(listOf(touchedSource(), focusedCard()))
        source.onPointerEvent(MotionEvent.ACTION_UP, copy.x, copy.y, 3800L)
        main.idle()
        assertEquals("Original", clipboard.primaryClip?.getItemAt(0)?.text)
        assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.PORTAL_CARD })
        assertFalse(HoldLog.report(service).contains(PORTAL_PACKAGE))
        assertFalse(HoldLog.report(service).contains("TaplusMainFloatView"))
        assertFalse(controller.hasGesture())
    }

    @Test
    fun aSilentAppSwitchUnderTheFocusedPreviewBlocksACopy() = dropAfterPreviewFocus(locked = false)

    @Test
    fun lockingWhileThePreviewHasFocusBlocksACopy() = dropAfterPreviewFocus(locked = true)

    private fun dropAfterPreviewFocus(locked: Boolean) {
        val clipboard = service.getSystemService(android.content.ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        announce(91, service.packageName, touchedSource(), focusedPreview())
        assertTrue(controller.isActive())
        val copy = hoverCopy()
        val keyguard = shadowOf(service.getSystemService(KeyguardManager::class.java))
        try {
            if (locked) {
                window.setWindows(listOf(touchedSource(), focusedPreview()))
                keyguard.setKeyguardLocked(true)
            } else {
                window.setWindows(listOf(surface(16, AccessibilityWindowInfo.TYPE_APPLICATION), focusedPreview(),
                    surface(24, AccessibilityWindowInfo.TYPE_APPLICATION, active = true)))
            }
            source.onPointerEvent(MotionEvent.ACTION_UP, copy.x, copy.y, 3800L)
            main.idle()
            assertNull(clipboard.primaryClip)
            assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.FOCUS_BLOCK })
            assertFalse(controller.hasGesture())
        } finally {
            keyguard.setKeyguardLocked(false)
        }
    }

    private fun dropText(retainFocus: Boolean?, noticeType: Int? = null, releaseDuringCheck: Boolean = false) {
        if (retainFocus != null) window.owner = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
        val clipboard = service.getSystemService(android.content.ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        val copy = hoverCopy()
        val x = copy.x
        val y = copy.y
        assertNull(clipboard.primaryClip)
        fun release() = source.onPointerEvent(MotionEvent.ACTION_UP, x, y, 3800L)
        if (releaseDuringCheck) {
            // Input can enqueue UP while the main thread is checking a window notification.
            window.beforeWindowRead = { release() }
            announce(25, "another.app", surface(25, AccessibilityWindowInfo.TYPE_APPLICATION, true))
            assertNull(window.beforeWindowRead)
            window.setWindows(listOf(surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)))
        } else {
            if (retainFocus != null) {
                val original = surface(16, AccessibilityWindowInfo.TYPE_APPLICATION, true)
                if (noticeType == null) {
                    announce(72, "transient.ui", original)
                } else {
                    val own = noticeType == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                    announce(72, if (own) service.packageName else "transient.ui", original, surface(72, noticeType))
                }
                assertTrue(controller.isActive())
                val focused = surface(if (retainFocus) 16 else 25, AccessibilityWindowInfo.TYPE_APPLICATION, true)
                window.setWindows(listOf(focused))
            }
            release()
        }
        main.idle()
        if (retainFocus == false) {
            assertNull(clipboard.primaryClip)
            assertFalse(controller.hasGesture())
            assertFalse(HoldLog.entries.value.any { it.step == HoldLog.Step.ACTION })
            assertTrue(HoldLog.entries.value.any { it.step == HoldLog.Step.FOCUS_BLOCK })
            return
        }
        assertEquals("Original", clipboard.primaryClip?.getItemAt(0)?.text)
        val trace = HoldLog.entries.value.filter { it.number > 0 }
        assertEquals(1, trace.map { it.number }.distinct().size)
        assertEquals(
            listOf(
                HoldLog.Step.NODE_TEXT, HoldLog.Step.ATTACHED, HoldLog.Step.PREVIEW, HoldLog.Step.MOVE,
                HoldLog.Step.MENU, HoldLog.Step.HIGHLIGHT,
                *if (retainFocus == true) arrayOf(HoldLog.Step.FOREIGN_NOTICE, HoldLog.Step.PANE_UNLISTED)
                else emptyArray(),
                HoldLog.Step.UP, HoldLog.Step.DROP, HoldLog.Step.ACTION, HoldLog.Step.COPIED,
            ),
            trace.map { it.step },
        )
        val report = HoldLog.report(service)
        for (privateValue in listOf("sample.app", "Original", "content://", "/dev/input/")) {
            assertFalse(report.contains(privateValue))
        }
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
    }

    @Test
    fun releasingWithoutMovementAndLeavingTheEdgeHaveDifferentReports() {
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        liftAndCheck(HoldDiagnostics.Outcome.SHOWN)
        assertEquals(HoldLog.Step.NO_DRAG, HoldLog.entries.value.last { it.number > 0 }.step)
        val clipboard = service.getSystemService(android.content.ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        window.reads = 0
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        val edge = service.resources.displayMetrics.heightPixels - 38f
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 112f, edge, 2200L)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        val items = ReflectionHelpers.getField<List<android.view.View>>(controller, "menuItems")
        val copy = items.first { (it.tag as ShareTarget).isCopyTextToClipboard() }
        val location = IntArray(2)
        copy.getLocationOnScreen(location)
        val x = location[0] + copy.width / 2f
        val y = location[1] + copy.height / 2f
        source.onPointerEvent(MotionEvent.ACTION_MOVE, x, y, 2600L)
        main.idle()
        assertSame(copy.tag, ReflectionHelpers.getField<ShareTarget?>(controller, "selectedTarget"))
        source.onPointerEvent(MotionEvent.ACTION_UP, x, 140f, 2700L)
        main.idle()
        assertNull(clipboard.primaryClip)
        assertEquals(HoldLog.Step.LEFT_TARGET, HoldLog.entries.value.last { it.number > 0 }.step)
    }

    @Test
    fun disabledContentTypesAvoidEvenReadingTheRootNode() {
        DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("text_sharing_enabled", false)
            putBoolean("image_sharing_enabled", false)
        }).saveLocal(service)
        source.onPointerEvent(MotionEvent.ACTION_DOWN, 100f, 200f, 1L)
        main.idleFor(2100, TimeUnit.MILLISECONDS)
        worker.submit {}.get(5, TimeUnit.SECONDS)
        main.idle()
        assertEquals(0, window.reads)
        assertEquals(0, screenshots.count)
        assertFalse(controller.hasGesture())
    }

    @Test
    fun anUpInsideTheEdgeWithoutAMoveThereCannotCreateTheMenu() {
        press()
        main.idleFor(1750, TimeUnit.MILLISECONDS)
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 100f, 250f, 3130L)
        main.idle()
        assertFalse(ReflectionHelpers.getField<Boolean>(controller, "menuShown"))
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        source.onPointerEvent(MotionEvent.ACTION_UP, 88f, service.resources.displayMetrics.heightPixels - 45f, 3190L)
        main.idle()
        assertTrue(ReflectionHelpers.getField<Boolean>(session, "cancelled"))
        assertEquals(HoldLog.Step.NO_MENU, HoldLog.entries.value.last { it.number > 0 }.step)
        assertFalse(controller.hasGesture())
        assertFalse(cardClaimed())
    }

    @Test
    fun leavingAfterRejectedMovementKeepsTheFirstReason() {
        press()
        source.onPointerEvent(MotionEvent.ACTION_MOVE, 150f, 200f, 260L)
        openMenu("other.app")
        main.idleFor(1000, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        liftAndCheck(HoldDiagnostics.Outcome.MOVED)
    }

    @Test
    fun switchingAppsAfterThePreviewAppearsEndsTheGestureBeforeDrop() {
        press()
        openMenu("sample.app")
        main.idleFor(1000, TimeUnit.MILLISECONDS)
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
