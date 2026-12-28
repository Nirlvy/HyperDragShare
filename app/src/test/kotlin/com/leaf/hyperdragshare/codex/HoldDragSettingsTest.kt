package com.leaf.hyperdragshare.codex

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class HoldDragSettingsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = app.getSharedPreferences("drag_share_settings", Context.MODE_PRIVATE)

    @Test
    fun debugMustBeExplicitAndSurvivesTheProviderRoundTrip() {
        assertFalse(DragShareSettings.readLocal(app).debugEnabled)
        prefs.edit().putInt("log_level", DragShareSettings.LOG_LEVEL_INFO).apply()
        assertFalse(DragShareSettings.readLocal(app).debugEnabled)
        val chosen = DragShareSettings.fromBundle(Bundle().apply {
            putInt("log_level", DragShareSettings.LOG_LEVEL_DEBUG)
        })
        chosen.saveLocal(app)
        val result = DragShareSettings.readLocal(app)
        assertTrue(result.debugEnabled)
        assertTrue(DragShareSettings.fromBundle(result.toPortalBundle()).debugEnabled)
        DragShareSettings.defaults().saveLocal(app)
        assertFalse(DragShareLog.isDebugEnabled())
        assertFalse(DragShareSettings.readLocal(app).debugEnabled)
    }

    @Test
    fun moduleUsesIndependentAuthorityAndDoesNotAcceptUrisFromTheTestPackage() {
        assertEquals("com.nirlvy.hyperdragshare", BuildConfig.APPLICATION_ID)
        assertEquals("com.nirlvy.hyperdragshare.share", ImageStagingClient.AUTHORITY)
        assertEquals(ImageStagingClient.AUTHORITY, DragShareSettings.settingsUri().authority)
        assertFalse(ImageStagingClient.isOwnAuthority(android.net.Uri.parse("content://com.leaf.hyperdragshare.codex.share/x")))
        assertEquals(BuildConfig.APPLICATION_ID, TextSegmentationActivity.createIntent("example").component?.packageName)
    }

    @Test
    fun axisDumpContainsRangesButNoCurrentTouchValue() {
        val dump = "ABS_MT_POSITION_X : value 47393, min 0, max 120000\nABS_MT_TRACKING_ID : value -1, min 0"
        assertEquals("ABS_MT_POSITION_X : min 0, max 120000\nABS_MT_TRACKING_ID : min 0",
            DragShareDiagnostics.capabilitiesOnly(dump))
    }

    @Test
    fun freshSettingsAndLegacyQuickDragKeepTheirModes() {
        val fresh = DragShareSettings.readLocal(app)
        assertFalse(fresh.holdDrag)
        assertFalse(fresh.usesDragOverride)
        assertTrue(fresh.isPortalCaptureMode())

        prefs.edit().putBoolean("quick_drag", true).apply()
        val legacy = DragShareSettings.readLocal(app)
        assertTrue(legacy.quickDrag)
        assertFalse(legacy.holdDrag)
        assertTrue(legacy.usesDragOverride)
        assertTrue(legacy.isAccessibilityCaptureMode())
    }

    @Test
    fun holdModePersistsAndDisablingItRestoresNormalSettings() {
        val original = DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("hold_drag", true)
            putInt("content_capture_mode", DragShareSettings.CONTENT_CAPTURE_PORTAL)
            putInt("preview_trigger", DragShareSettings.PREVIEW_TOWARD_MENU)
            putInt("preview_distance_dp", 36)
            putInt("accessibility_long_press_timeout_millis", 650)
            putInt("accessibility_recognition_sensitivity_percent", 150)
            putBoolean("accessibility_landscape_recognition_enabled", true)
        })
        original.saveLocal(app)
        assertTrue(prefs.getBoolean("hold_drag", false))

        val stored = DragShareSettings.readLocal(app)
        val roundTripped = DragShareSettings.fromBundle(stored.toBundle())
        assertTrue(roundTripped.holdDrag)
        assertTrue(roundTripped.usesDragOverride)
        assertTrue(roundTripped.isAccessibilityCaptureMode())
        assertEquals(250, roundTripped.resolveAccessibilityLongPressTimeoutMillis(500))
        assertTrue(
            roundTripped.isAccessibilityRecognitionEnabledForOrientation(
                Configuration.ORIENTATION_LANDSCAPE,
            ),
        )

        DragShareSettings.fromBundle(roundTripped.toBundle().apply {
            putBoolean("hold_drag", false)
        }).saveLocal(app)
        val restored = DragShareSettings.readLocal(app)
        assertFalse(restored.usesDragOverride)
        assertTrue(restored.isPortalCaptureMode())
        assertEquals(DragShareSettings.PREVIEW_TOWARD_MENU, restored.previewTrigger)
        assertEquals(36, restored.previewDistanceDp)
        assertEquals(650, restored.resolveAccessibilityLongPressTimeoutMillis(500))
        assertEquals(150, restored.accessibilityRecognitionSensitivityPercent)
    }

    @Test
    fun anOlderPortalAlsoYieldsToTheAccessibilityGesture() {
        for (mode in listOf("hold_drag", "quick_drag")) {
            val prefs = DragShareSettings.fromBundle(Bundle().apply { putBoolean(mode, true) })
            val oldReader = prefs.toPortalBundle().apply {
                remove("quick_drag")
                remove("hold_drag")
            }
            assertTrue(DragShareSettings.fromBundle(oldReader).isAccessibilityCaptureMode())
            assertTrue(DragShareSettings.fromBundle(prefs.toBundle().apply { remove(mode) }).isPortalCaptureMode())
        }
        assertTrue(DragShareSettings.fromBundle(DragShareSettings.defaults().toPortalBundle()).isPortalCaptureMode())
    }

    @Test
    fun holdModeWinsConflictsFromPreferencesAndBundle() {
        prefs.edit().putBoolean("quick_drag", true).putBoolean("hold_drag", true).apply()
        val fromPrefs = DragShareSettings.readLocal(app)
        val fromBundle = DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("quick_drag", true)
            putBoolean("hold_drag", true)
        })
        for (settings in listOf(fromPrefs, fromBundle)) {
            assertTrue(settings.holdDrag)
            assertFalse(settings.quickDrag)
            assertFalse(settings.toBundle().getBoolean("quick_drag"))
        }
        fromPrefs.saveLocal(app)
        assertFalse(prefs.getBoolean("quick_drag", true))
    }
}
