package com.leaf.hyperdragshare.codex

import android.content.ComponentName
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import com.leaf.hyperdragshare.codex.HoldLog.Step
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class HoldLogTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("hold_diagnostics", 0)
    private val resolver = app.contentResolver
    private val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    private val watched = Settings.Secure.getUriFor(key)

    private fun enable() {
        DragShareSettings.fromBundle(Bundle().apply {
            putInt("log_level", DragShareSettings.LOG_LEVEL_DEBUG)
        }).saveLocal(app)
    }

    @Test
    fun exportSeparatesLastHandshakeAndLiveStateAndIncludesGuardDecisionOnlyInDebug() {
        val owner = Any()
        fun report(version: Long) = ModuleActivation.recordInjected(app, Bundle().apply {
            putLong(ModuleActivation.EXTRA_VERSION_CODE, version)
            putInt(ModuleActivation.EXTRA_PORTAL_PID, 8765432)
        })
        enable()
        try {
            val settings = DragShareSettings.readLocal(app)
            report(BuildConfig.VERSION_CODE - 1L)
            assertTrue(HoldLog.report(app).contains("上次握手  其他版本"))
            report(BuildConfig.VERSION_CODE.toLong())
            val trace = HoldLog.begin(SystemClock.uptimeMillis())!!
            PortalCardGuard.claim(owner, 5, trace = trace)
            repeat(2) { assertTrue(PortalCardGuard.active(settings)) }
            val snapshot = HoldLog.report(app)
            assertTrue(snapshot.contains("导出时  传送门作用域 未知"))
            assertTrue(snapshot.contains("上次握手  当前版本"))
            assertFalse(snapshot.contains("8765432"))
            assertFalse(snapshot.contains(PORTAL_PACKAGE))
            assertEquals(1, HoldLog.entries.value.count { it.step == Step.PORTAL_CARD_SKIPPED })
            assertTrue(trace.number > 0)
            PortalCardGuard.release(owner)
            assertFalse(PortalCardGuard.active(settings))
            assertTrue(HoldLog.entries.value.any { it.step == Step.PORTAL_CARD_ALLOWED })
            HoldLog.clear()
            DragShareSettings.defaults().saveLocal(app)
            PortalCardGuard.active(settings)
            assertTrue(HoldLog.entries.value.isEmpty())
        } finally {
            PortalCardGuard.release(owner)
            ModuleActivation.activationPreferences(app).edit().clear().apply()
        }
    }

    @After
    fun stop() {
        DragShareSettings.fromBundle(Bundle()).saveLocal(app)
        AccessibilityRuntimeStatus.setConnected(false)
    }

    @Test
    fun turningDebugOnDoesNotReportAReconnectOrAnInputStop() {
        AccessibilityRuntimeStatus.setConnected(true)
        enable()
        assertTrue(HoldLog.entries.value.any { it.step == Step.INITIAL_NO_INPUT })
        assertFalse(HoldLog.entries.value.any { it.step == Step.BOUND || it.step == Step.INPUT_STOP })
        AccessibilityRuntimeStatus.setRootInputReady(true, true)
        AccessibilityRuntimeStatus.setRootInputReady(false)
        assertEquals(1, HoldLog.entries.value.count { it.step == Step.INPUT_STOP })
        assertEquals(1, HoldLog.entries.value.count { it.step == Step.FIRST_DOWN })
    }

    @Test
    fun debugOptInObservesOnlyOurSwitchAndDetachesWhenDisabled() = runBlocking {
        val before = shadowOf(resolver).getContentObservers(watched).size
        DragShareSettings.fromBundle(Bundle()).saveLocal(app)
        HoldLog.record(Step.INPUT_RETRY)
        assertNull(HoldLog.begin(0))
        assertTrue(HoldLog.entries.value.isEmpty())
        assertEquals(before, shadowOf(resolver).getContentObservers(watched).size)
        // Only Robolectric's in-memory settings provider.
        val self = ComponentName(app, DragShareAccessibilityService::class.java)
        val other = "private.other/.PrivateService"
        Settings.Secure.putString(resolver, key, "$other:${self.flattenToString()}")
        enable()
        enable()
        withTimeout(5000) { HoldLog.entries.first { list -> list.any { it.step == Step.SWITCH_ON } } }
        assertTrue(HoldLog.entries.value.any { it.step == Step.INITIAL_OFFLINE })
        assertFalse(HoldLog.entries.value.any { it.step == Step.UNBOUND })
        assertEquals(before + 1, shadowOf(resolver).getContentObservers(watched).size)
        AccessibilityRuntimeStatus.setConnected(true)
        repeat(20) { AccessibilityRuntimeStatus.setRootInputReady(true, true) }
        Settings.Secure.putString(resolver, key, other)
        resolver.notifyChange(watched, null)
        withTimeout(5000) { HoldLog.entries.first { list -> list.any { it.step == Step.SWITCH_OFF } } }
        assertTrue(AccessibilityRuntimeStatus.input.value.connected)
        assertEquals(1, HoldLog.entries.value.count { it.step == Step.FIRST_DOWN })
        assertFalse(HoldLog.report(app).contains("private.other"))
        assertFalse(prefs.all.toString().contains("private.other"))
        assertEquals(other, Settings.Secure.getString(resolver, key))
        stop()
        withTimeout(5000) {
            while (shadowOf(resolver).getContentObservers(watched).size != before) delay(10)
        }
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun lateCallbacksCannotRepopulateClearedHistoryEvenAfterReenable() {
        enable()
        val a = requireNotNull(HoldLog.begin(SystemClock.uptimeMillis()))
        repeat(200) { a.note(Step.MOVE) }
        assertEquals(1, HoldLog.entries.value.count { it.step == Step.MOVE })
        val diagnostics = HoldDiagnostics()
        diagnostics.start(51L, true)
        ShadowLooper.shadowMainLooper().idleFor(2, TimeUnit.SECONDS)
        HoldLog.clear()
        diagnostics.finish(51L, true, false)
        assertNull(HoldDiagnostics.recent.value)
        a.note(Step.MENU)
        assertTrue(HoldLog.entries.value.isEmpty())
        assertTrue(prefs.all.isEmpty())
        val b = requireNotNull(HoldLog.begin(0))
        b.note(Step.DROP)
        stop()
        enable()
        a.note(Step.COPIED)
        b.note(Step.OPEN_REQUESTED)
        assertFalse(HoldLog.entries.value.any { it.number != 0L })
    }

    @Test
    fun shortPressDiagnosticsFollowTheOriginalDelayAndIgnoreOrdinaryTaps() {
        enable()
        val diagnostics = HoldDiagnostics()
        val main = ShadowLooper.shadowMainLooper()
        diagnostics.start(1, true, 500L)
        main.idleFor(499, TimeUnit.MILLISECONDS)
        diagnostics.finish(1, cancelled = false, visible = false)
        val short = requireNotNull(HoldDiagnostics.recent.value)
        assertEquals(HoldDiagnostics.Outcome.SHORT, short.outcome)
        assertEquals(499L, short.durationMs)
        assertTrue(short.messageFor(short.outcome).contains("0.5 秒"))

        diagnostics.start(2, true, 500L)
        main.idleFor(249, TimeUnit.MILLISECONDS)
        diagnostics.finish(2, cancelled = false, visible = false)
        assertSame(short, HoldDiagnostics.recent.value)

        diagnostics.start(3, true, 500L)
        main.idleFor(500, TimeUnit.MILLISECONDS)
        diagnostics.mark(3, HoldDiagnostics.Outcome.SHOWN)
        diagnostics.finish(3, cancelled = false, visible = true)
        assertEquals(HoldDiagnostics.Outcome.SHOWN, HoldDiagnostics.recent.value?.outcome)

        diagnostics.start(4, true, 3000L)
        main.idleFor(2500, TimeUnit.MILLISECONDS)
        diagnostics.finish(4, cancelled = false, visible = false)
        val longer = requireNotNull(HoldDiagnostics.recent.value)
        assertEquals(HoldDiagnostics.Outcome.SHORT, longer.outcome)
        assertTrue(longer.messageFor(longer.outcome).contains("3 秒"))
        assertTrue(short.messageFor(short.outcome).contains("0.5 秒"))
    }

    @Test
    fun boundedHistoryRestoresOnlyKnownFieldsAndExportsWithoutRawFileOrRoot() {
        prefs.edit().putString("history", "1 UP 13 2052 -\nsecret content://example").apply()
        enable()
        assertEquals(13L, HoldLog.entries.value.first().number)
        assertFalse(DragShareLog.isFileDestination())
        assertFalse(HoldLog.report(app).contains("secret"))
        repeat(HoldLog.LIMIT + 2) { HoldLog.record(Step.INPUT_RETRY) }
        val a = requireNotNull(HoldLog.begin(SystemClock.uptimeMillis()))
        a.note(Step.PREVIEW)
        a.note(Step.NO_MENU)
        assertEquals(14L, a.number)
        assertEquals(HoldLog.LIMIT, HoldLog.entries.value.size)
        assertEquals(HoldLog.LIMIT, prefs.getString("history", null)!!.lines().size)
        val file = File(app.cacheDir, "synthetic.txt")
        HoldLog.export(app, Uri.fromFile(file))
        val exported = file.readText()
        assertTrue(exported.contains("#14"))
        assertTrue(exported.contains(Step.NO_MENU.label))
        assertFalse(exported.contains("content://"))
        assertFalse(exported.contains(file.path))
        stop()
        assertTrue(runCatching { HoldLog.export(app, Uri.fromFile(file)) }.isFailure)
        assertEquals(exported, file.readText())
    }
}
