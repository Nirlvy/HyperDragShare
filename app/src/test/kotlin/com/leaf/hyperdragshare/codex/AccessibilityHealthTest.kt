package com.leaf.hyperdragshare.codex

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class AccessibilityHealthTest {
    private val app = RuntimeEnvironment.getApplication()
    private val self = ComponentName(app, DragShareAccessibilityService::class.java)
    private val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES

    @After
    fun reset() {
        AccessibilityRuntimeStatus.setConnected(false)
        DragShareSettings.defaults().saveLocal(app)
    }

    @Test
    fun packageAndClassMustBothMatchEvenWhenAnAppHasBeenRenamed() {
        val component = ComponentName(BuildConfig.APPLICATION_ID, DragShareAccessibilityService::class.java.name)
        val valid = component.flattenToString()
        assertTrue(AccessibilityRuntimeStatus.containsService("a/.A:$valid:b/.B", component))
        assertTrue(AccessibilityRuntimeStatus.containsService("test/.Service", ComponentName("test", "test.Service")))
        for (value in listOf(null, "", "broken", "old.package/${component.className}",
            "${component.packageName}/other.DragShareAccessibilityService", "${valid}2", "${component.packageName}/")) {
            assertFalse(AccessibilityRuntimeStatus.containsService(value, component))
        }
    }

    @Test
    fun theConfiguredSwitchIsIndependentOfBindingAndOtherServices() {
        // Robolectric's in-memory settings provider only.
        Settings.Secure.putString(app.contentResolver, key, "other/.Other:${self.flattenToString()}")
        AccessibilityRuntimeStatus.setConnected(false)
        assertEquals(true, AccessibilityRuntimeStatus.isServiceEnabled(app))
        val active = ActivationSnapshot(accessibilityMode = true, serviceEnabled = true, serviceChecked = true)
        val pending = active.withInput(AccessibilityRuntimeStatus.input.value)
        assertEquals("已开启", pending.checks[1].content)
        assertEquals("未连接", pending.checks[2].content)
        assertEquals(ActivationLevel.Partial, pending.level)
        AccessibilityRuntimeStatus.setConnected(true)
        AccessibilityRuntimeStatus.setRootInputReady(true, true)
        assertEquals(ActivationLevel.Active, active.withInput(AccessibilityRuntimeStatus.input.value).level)
        Settings.Secure.putString(app.contentResolver, key, "other/.Other")
        assertEquals(false, AccessibilityRuntimeStatus.isServiceEnabled(app))
        val off = active.copy(serviceEnabled = false).withInput(AccessibilityRuntimeStatus.input.value)
        assertEquals(ActivationLevel.Partial, off.level)
        assertEquals("已关闭", off.checks[1].content)
        assertEquals("other/.Other", Settings.Secure.getString(app.contentResolver, key))
    }

    @Test
    fun aRestrictedQueryDoesNotFalselyReportTheSwitchOff() {
        val pending = ActivationSnapshot(accessibilityMode = true, serviceChecked = true)
            .withInput(AccessibilityRuntimeStatus.Input(true, true, true))
        assertEquals("系统未提供状态", pending.checks[1].content)
        assertEquals(ActivationLevel.Partial, pending.level)
        val denied = pending.copy(level = ActivationLevel.Inactive, serviceEnabled = false)
            .withInput(AccessibilityRuntimeStatus.Input())
        assertEquals(ActivationLevel.Inactive, denied.level)
        assertEquals("未授权", denied.checks[0].content)
        assertEquals("已关闭", denied.checks[1].content)
    }

    @Test
    fun switchObserverReportsOffOnOffAndUnregisters() = runBlocking {
        val uri = Settings.Secure.getUriFor(key)
        val resolver = app.contentResolver
        Settings.Secure.putString(resolver, key, "other/.Service")
        val changes = Channel<Boolean?>(Channel.UNLIMITED)
        val initial = shadowOf(resolver).getContentObservers(uri).size
        val watcher = launch { AccessibilityRuntimeStatus.observeServiceSwitch(app).collect { changes.send(it) } }
        try {
            withTimeout(5000L) {
                assertEquals(false, changes.receive())
                assertEquals(initial + 1, shadowOf(resolver).getContentObservers(uri).size)
                Settings.Secure.putString(resolver, key, self.flattenToString())
                resolver.notifyChange(uri, null)
                assertEquals(true, changes.receive())
                Settings.Secure.putString(resolver, key, "")
                resolver.notifyChange(uri, null)
                assertEquals(false, changes.receive())
            }
        } finally {
            watcher.cancel()
            watcher.join()
        }
        assertEquals(initial, shadowOf(resolver).getContentObservers(uri).size)
    }

    @Test
    fun aLockedScreenAllowsBindingWithoutStartingInputAndUnbindClearsReadiness() {
        val manager = app.getSystemService(KeyguardManager::class.java)
        shadowOf(manager).setKeyguardLocked(true)
        val lifecycle = Robolectric.buildService(DragShareAccessibilityService::class.java).create()
        val service = lifecycle.get()
        try {
            repeat(2) {
                ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
                assertEquals(AccessibilityRuntimeStatus.Input(connected = true), AccessibilityRuntimeStatus.input.value)
                assertNull(ReflectionHelpers.getField<RootTouchSource?>(service, "rootTouchSource"))
                AccessibilityRuntimeStatus.setRootInputReady(true, true)
                service.onUnbind(Intent())
                assertEquals(AccessibilityRuntimeStatus.Input(), AccessibilityRuntimeStatus.input.value)
                assertNull(ReflectionHelpers.getField<Any?>(service, "settingsObserver"))
                assertNull(ReflectionHelpers.getField<Any?>(service, "screenReceiver"))
            }
        } finally {
            lifecycle.destroy()
            shadowOf(manager).setKeyguardLocked(false)
        }
        assertEquals(AccessibilityRuntimeStatus.Input(), AccessibilityRuntimeStatus.input.value)
    }

    @Test
    fun aBlockedInputPipeDoesNotHoldTheMainThreadDuringShutdown() {
        val entered = CountDownLatch(1)
        val go = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val caller = Thread.currentThread()
        var closeThread: Thread? = null
        val stream = object : InputStream() {
            override fun read(): Int = -1
            override fun close() {
                closeThread = Thread.currentThread()
                entered.countDown()
                go.await(3, TimeUnit.SECONDS)
                finished.countDown()
            }
        }
        val reader = RootTouchSource(app) { _, _, _, _ -> fail("Stale reader sent an event") }
        ReflectionHelpers.setField(reader, "running", true)
        ReflectionHelpers.setField(reader, "ready", true)
        ReflectionHelpers.setField(reader, "inputStream", stream)
        try {
            reader.stop()
            reader.stop()
            assertFalse(reader.isReady())
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            assertNotSame(caller, closeThread)
            assertEquals(1L, finished.count)
            assertNull(ReflectionHelpers.getField<Any?>(reader, "inputStream"))
        } finally {
            go.countDown()
        }
        assertTrue(finished.await(2, TimeUnit.SECONDS))
    }

    @Test
    fun previousExitIsShownOnlyInDebugAndUsesOnlyOurProcessTimeAndReason() {
        val manager = shadowOf(app.getSystemService(ActivityManager::class.java))
        fun add(name: String, reason: Int, time: Long) {
            manager.addApplicationExitInfo(ApplicationExitInfoBuilder.newBuilder()
                .setProcessName(name).setTimestamp(time).setReason(reason)
                .setDescription("details that must not leave the system").build())
        }
        add(app.packageName, ApplicationExitInfo.REASON_ANR, 123L)
        add("other.app", ApplicationExitInfo.REASON_CRASH, 456L)
        assertNull(LastAppExit.read(app))
        DragShareSettings.fromBundle(Bundle().apply {
            putInt("log_level", DragShareSettings.LOG_LEVEL_DEBUG)
        }).saveLocal(app)
        assertEquals(LastAppExit(123L, "应用无响应"), LastAppExit.read(app))
        val requested = LastAppExit.reasonLabel(ApplicationExitInfo.REASON_USER_REQUESTED)
        assertFalse(requested.contains("强行停止"))
        assertEquals(Build.VERSION.SDK_INT < 34, requested.contains("更新"))
        DragShareSettings.defaults().saveLocal(app)
        assertNull(LastAppExit.read(app))
    }
}
