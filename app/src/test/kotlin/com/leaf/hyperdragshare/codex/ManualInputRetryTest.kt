package com.leaf.hyperdragshare.codex

import android.app.KeyguardManager
import android.content.Intent
import android.view.MotionEvent
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import org.robolectric.util.ReflectionHelpers

/** Run the service's real watchdog and listeners without starting a device reader. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class ManualInputRetryTest {
    private val app = RuntimeEnvironment.getApplication()
    private val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
    private val lifecycle = Robolectric.buildService(DragShareAccessibilityService::class.java).create()
    private val service = lifecycle.get()
    private val main = shadowMainLooper()
    private val readers = mutableListOf<RootTouchSource>()
    private val available get() = DragShareAccessibilityService.retryAvailable.value

    private fun connect(instance: DragShareAccessibilityService) {
        instance.startReader = { readers.add(it) }
        ReflectionHelpers.callInstanceMethod<Unit>(instance, "onServiceConnected")
        main.idle()
    }

    @Before
    fun start() {
        DragShareSettings.defaults().saveLocal(app)
        keyguard.setKeyguardLocked(false)
        connect(service)
        assertEquals(1, readers.size)
    }

    @After
    fun stop() {
        lifecycle.destroy()
        keyguard.setKeyguardLocked(false)
        DragShareSettings.defaults().saveLocal(app)
    }

    private fun exhaust() {
        main.idleFor(23, TimeUnit.SECONDS)
        assertEquals(4, readers.size)
        assertTrue(available)
    }

    @Test
    fun thirdAutomaticAttemptGetsItsConnectionWindowAndOneClickStartsOnlyOneReader() {
        main.idleFor(18, TimeUnit.SECONDS)
        assertEquals(4, readers.size)
        assertFalse(available)
        assertFalse(DragShareAccessibilityService.retryInput())
        main.idleFor(5, TimeUnit.SECONDS)
        assertTrue(available)
        assertTrue(DragShareAccessibilityService.retryInput())
        assertFalse(available)
        assertFalse(DragShareAccessibilityService.retryInput())
        main.idleFor(4, TimeUnit.SECONDS)
        assertFalse(available)
        main.idleFor(20, TimeUnit.SECONDS)
        assertEquals(5, readers.size)
        assertTrue(available)
    }

    @Test
    fun aLateReadyReaderWinsOverAStaleClickAndStillNeedsACompleteDown() {
        exhaust()
        val source = readers.last()
        ReflectionHelpers.setField(source, "ready", true)
        assertFalse(DragShareAccessibilityService.retryInput())
        assertFalse(available)
        assertEquals(4, readers.size)
        main.idleFor(5, TimeUnit.SECONDS)
        assertEquals(AccessibilityRuntimeStatus.Input(true, true, false), AccessibilityRuntimeStatus.input.value)
        ReflectionHelpers.setField(source, "receivedDown", true)
        main.idleFor(1, TimeUnit.SECONDS)
        assertEquals(AccessibilityRuntimeStatus.Input(true, true, true), AccessibilityRuntimeStatus.input.value)
        ReflectionHelpers.setField(source, "ready", false)
        main.idleFor(7, TimeUnit.SECONDS)
        assertEquals(5, readers.size)
        assertFalse(available)
    }

    @Test
    fun pauseLockAndUnbindBlockEvenAnAlreadyVisibleRetry() {
        exhaust()
        DragShareSettings.setPause(app, true)
        val deadline = DragShareSettings.readLocal(app).pauseUntilMillis
        assertFalse(DragShareAccessibilityService.retryInput())
        main.idle()
        assertFalse(available)
        assertEquals(deadline, DragShareSettings.readLocal(app).pauseUntilMillis)
        DragShareSettings.setPause(app, false)
        main.idle()
        assertTrue(available)
        keyguard.setKeyguardLocked(true)
        assertFalse(DragShareAccessibilityService.retryInput())
        assertFalse(available)
        keyguard.setKeyguardLocked(false)
        main.idleFor(5, TimeUnit.SECONDS)
        assertTrue(available)
        service.onUnbind(Intent())
        main.idleFor(10, TimeUnit.SECONDS)
        assertFalse(available)
        assertFalse(DragShareAccessibilityService.retryInput())
        assertEquals(4, readers.size)
    }

    @Test
    fun aLateCancelFromTheReplacedReaderCannotInterruptTheNewPress() {
        exhaust()
        fun listener() = ReflectionHelpers.getField<RootTouchSource.Listener>(readers.last(), "listener")
        val old = listener()
        assertTrue(DragShareAccessibilityService.retryInput())
        ReflectionHelpers.setField(readers.last(), "ready", true)
        val current = listener()
        val source = ReflectionHelpers.getField<AccessibilityContentCaptureSource>(service, "captureSource")
        val detector = ReflectionHelpers.getField<LongPressGestureDetector>(source, "gestureDetector")
        current.onPointerEvent(MotionEvent.ACTION_DOWN, 10f, 20f, 1L)
        old.onPointerEvent(MotionEvent.ACTION_CANCEL, 10f, 20f, 2L)
        assertEquals(LongPressGestureDetector.State.PENDING_LONG_PRESS, detector.state())
        current.onPointerEvent(MotionEvent.ACTION_UP, 10f, 20f, 3L)
        assertEquals(LongPressGestureDetector.State.IDLE, detector.state())
    }

    @Test
    fun staleReporterAndUnbindCannotOverrideTheReplacementService() {
        exhaust()
        val oldReporter = ReflectionHelpers.getField<Runnable>(service, "rootReadyReporter")
        val replacement = Robolectric.buildService(DragShareAccessibilityService::class.java).create()
        try {
            connect(replacement.get())
            assertFalse(available)
            assertEquals(5, readers.size)
            oldReporter.run()
            assertFalse(DragShareAccessibilityService.retryInput())
            main.idleFor(23, TimeUnit.SECONDS)
            assertTrue(available)
            service.onUnbind(Intent())
            assertTrue(AccessibilityRuntimeStatus.input.value.connected)
            assertTrue(DragShareAccessibilityService.retryInput())
            assertSame(readers.last(), ReflectionHelpers.getField<RootTouchSource>(replacement.get(), "rootTouchSource"))
        } finally {
            replacement.destroy()
        }
        assertFalse(available)
        assertFalse(DragShareAccessibilityService.retryInput())
    }
}
