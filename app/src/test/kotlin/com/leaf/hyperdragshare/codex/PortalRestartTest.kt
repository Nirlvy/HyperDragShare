package com.leaf.hyperdragshare.codex

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowPackageManager

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class PortalRestartTest {
    private val context = RuntimeEnvironment.getApplication()
    private val commands = mutableListOf<String>()
    private val stop = "am force-stop --user 10 com.miui.contentextension"
    private val provider = "content query --uri content://com.miui.contentextension.provider.switchcontrolprovider --user 10"
    private val service = "am startservice --user 10 -a miui.intent.action.TEXT_CONTENT_EXTENSION " +
        "-n com.miui.contentextension/com.miui.contentextension.services.TextContentExtensionService"

    private fun installPortal() {
        Shadow.extract<ShadowPackageManager>(context.packageManager).installPackage(
            PackageInfo().apply {
                packageName = PORTAL_PACKAGE
                applicationInfo = ApplicationInfo().apply {
                    packageName = PORTAL_PACKAGE
                    uid = 10_123
                }
            },
        )
    }

    private fun restart(
        probe: String? = "0\n10\n",
        before: String? = "123",
        stopped: Boolean = true,
        afterProvider: String? = "456",
        afterService: String? = null,
        whenSpawning: () -> Unit = {},
    ): PortalRestartResult {
        commands.clear()
        return ModuleActivation.restartPortal(context) { command, timeout ->
            assertTrue(timeout in 1L..12L)
            commands.add(command)
            when (command) {
                "id -u && (am get-current-user || echo unavailable)" -> probe
                "pidof com.miui.contentextension" -> when {
                    service in commands -> afterService
                    provider in commands -> afterProvider
                    else -> before
                }
                stop -> if (stopped) "" else null
                provider -> { whenSpawning(); "" }
                service -> ""
                else -> error("Unexpected command: $command")
            }
        }
    }

    private fun report() {
        ModuleActivation.recordInjected(context, Bundle().apply {
            putLong(ModuleActivation.EXTRA_VERSION_CODE, BuildConfig.VERSION_CODE.toLong())
            putInt(ModuleActivation.EXTRA_PORTAL_PID, 123)
            putBoolean(ModuleActivation.EXTRA_PORTAL_ROOT_GRANTED, true)
        })
    }

    @Test
    fun missingPackageNeverOpensARootShell() {
        assertEquals(PortalRestartResult.Missing, restart())
        assertTrue(commands.isEmpty())
    }

    @Test
    fun deniedRootAndInvalidUserCannotStopAnyPackage() {
        installPortal()
        for (probe in listOf(null, "2000\n10")) {
            assertEquals(PortalRestartResult.NoRoot, restart(probe))
            assertEquals(1, commands.size)
        }
        for (probe in listOf("0", "0\nunavailable", "0\n-1", "0\n10; echo unexpected")) {
            assertEquals(PortalRestartResult.UserUnavailable, restart(probe))
            assertEquals(1, commands.size)
        }
    }

    @Test
    fun restartClearsOnlyOldActivationEvidenceBeforeProviderStarts() {
        installPortal()
        report()
        val sequence = ModuleActivation.portalRootReportSequence(context)
        DragShareSettings.setPause(context, true)
        assertEquals(PortalRestartResult.Restarted, restart(whenSpawning = {
            assertFalse(ModuleActivation.isCurrentBuildInjected(context))
            assertFalse(ModuleActivation.hasCurrentBuildPortalRootReport(context))
            assertEquals(sequence, ModuleActivation.portalRootReportSequence(context))
            report()
        }))
        assertEquals(listOf(stop), commands.filter { "force-stop" in it })
        assertTrue(commands.indexOf(stop) < commands.indexOf(provider))
        assertFalse(service in commands)
        assertFalse(commands.any { "com.miui.contentcatcher" in it })
        assertTrue(DragShareSettings.readLocal(context).isPaused())
        assertTrue(ModuleActivation.isCurrentBuildInjected(context))
        assertEquals(sequence + 1, ModuleActivation.portalRootReportSequence(context))
    }

    @Test
    fun failedStopPreservesReportsAndSkipsLaunch() {
        installPortal()
        report()
        assertEquals(PortalRestartResult.StopFailed, restart(stopped = false))
        assertEquals(stop, commands.last())
        assertTrue(ModuleActivation.isCurrentBuildInjected(context))
        assertTrue(ModuleActivation.isCurrentBuildPortalRootGranted(context))
    }

    @Test
    fun providerExitAloneIsInsufficientAndServiceUsesTheSameUser() {
        installPortal()
        assertEquals(PortalRestartResult.Restarted, restart(afterProvider = null, afterService = "456"))
        assertTrue(commands.indexOf(service) > commands.indexOf(provider))
        assertFalse(ModuleActivation.isCurrentBuildInjected(context))
    }

    @Test
    fun oldPidAndMissingPidAreNotASuccess() {
        installPortal()
        assertEquals(PortalRestartResult.Unconfirmed, restart(afterProvider = "123", afterService = "123"))
        assertEquals(PortalRestartResult.Unconfirmed, restart(afterProvider = null, afterService = null))
        assertEquals(PortalRestartResult.Started, restart(before = null))
    }
}
