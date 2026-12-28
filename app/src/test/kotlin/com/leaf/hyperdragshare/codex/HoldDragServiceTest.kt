package com.leaf.hyperdragshare.codex

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
        var reads = 0

        @Suppress("DEPRECATION") // Robolectric tracks obtain/recycle pairs even on API 35.
        @Implementation
        fun getRootInActiveWindow(): AccessibilityNodeInfo {
            reads++
            return AccessibilityNodeInfo.obtain().apply {
                packageName = "sample.app"
                className = role
                isVisibleToUser = true
                text = label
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
        override fun capture(gestureId: Long, sourceBounds: Rect?, callback: RegionCapture.Callback?) {
            assertEquals(Rect(30, 140, 250, 260), sourceBounds)
            count++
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
            putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        }).saveLocal(service)
        source = AccessibilityContentCaptureSource(service, controller, { true }, worker, screenshots)
        ReflectionHelpers.setField(service, "captureSource", source)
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
    fun menuAfterOneSecondDoesNotReplaceTheOriginalText() {
        press()
        openMenu("sample.app")
        main.idleFor(1999, TimeUnit.MILLISECONDS)
        assertFalse(controller.hasGesture())
        main.idleFor(1, TimeUnit.MILLISECONDS)
        assertTrue(controller.isActive())
        val session = ReflectionHelpers.getField<Any>(controller, "session")
        val content = ReflectionHelpers.getField<CapturedContent>(session, "payload")
        assertEquals("Original", content.text)
        assertEquals(1, window.reads)
        source.onPointerEvent(MotionEvent.ACTION_UP, 100f, 200f, 3001L)
        main.idle()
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
    fun switchingToAnotherAppAndBackCancelsThePendingHold() {
        press()
        openMenu("other.app")
        openMenu("sample.app")
        main.idleFor(2, TimeUnit.SECONDS)
        assertFalse(controller.hasGesture())
        assertEquals(1, window.reads)
    }
}
