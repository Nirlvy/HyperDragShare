package com.leaf.hyperdragshare.codex

import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class DragModeTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun prefs(block: Bundle.() -> Unit) = DragShareSettings.fromBundle(Bundle().apply(block))

    @Test
    fun everyStoredGestureMigratesWithoutWaitingForASettingsEdit() {
        val prefs = app.getSharedPreferences("drag_share_settings", android.content.Context.MODE_PRIVATE)
        for (trigger in -1..4) for (quick in listOf(false, true)) for (hold in listOf(false, true)) {
            prefs.edit().clear().putInt("content_capture_mode", 0)
                .putInt("preview_trigger", trigger).putBoolean("quick_drag", quick)
                .putBoolean("hold_drag", hold).apply()
            val current = DragShareSettings.readLocal(app)
            val provider = current.toPortalBundle()
            assertTrue(current.isAccessibilityCaptureMode())
            assertEquals(2000L, current.holdDurationMs)
            assertEquals(DragShareSettings.CONTENT_CAPTURE_ACCESSIBILITY, provider.getInt("content_capture_mode"))
            assertTrue(provider.getBoolean("hold_drag"))
            assertFalse(provider.getBoolean("quick_drag"))
            assertEquals(DragShareSettings.PREVIEW_IMMEDIATE, provider.getInt("preview_trigger"))
        }
    }

    @Test
    fun durationClampsBeforeRoundingAndSurvivesLocalAndPortalReads() {
        val storage = app.getSharedPreferences("drag_share_settings", android.content.Context.MODE_PRIVATE)
        for ((input, expected) in listOf(
            Long.MIN_VALUE to 500L, 549L to 500L, 550L to 600L, 1349L to 1300L,
            1350L to 1400L, 2950L to 3000L, Long.MAX_VALUE to 3000L,
        )) {
            storage.edit().putLong("hold_duration_ms", input).apply()
            assertEquals(expected, DragShareSettings.readLocal(app).holdDurationMs)
            prefs { putLong("hold_duration_ms", input) }.saveLocal(app)
            assertEquals(expected, storage.getLong("hold_duration_ms", -1L))
            val provider = DragShareSettings.readLocal(app).toPortalBundle()
            assertEquals(expected, DragShareSettings.fromBundle(provider).holdDurationMs)
        }
    }

    @Test
    fun durationIsIndependentOfLegacyTimeoutAndOtherPreferences() {
        val storage = app.getSharedPreferences("drag_share_settings", android.content.Context.MODE_PRIVATE)
        storage.edit().putInt("accessibility_long_press_timeout_millis", 600).apply()
        val old = DragShareSettings.readLocal(app)
        assertEquals(2000L, old.holdDurationMs)
        val changed = old.toBundle().apply { putLong("hold_duration_ms", 1700L) }
        DragShareSettings.fromBundle(changed).saveLocal(app)
        DragShareSettings.setPause(app, true)
        val reread = DragShareSettings.readLocal(app)
        assertTrue(reread.isPaused())
        assertEquals(1700L, reread.holdDurationMs)
        assertEquals(600, reread.accessibilityLongPressTimeoutMillis)
    }

    @Test
    fun everySelectableDurationHasItsOwnSecondsLabel() {
        val durations = 500L..3000L step 100L
        assertEquals(26, durations.map(HoldDuration::label).distinct().size)
        for (ms in durations) assertEquals(ms, HoldDuration.normalize(ms))
        assertEquals("0.5 秒", HoldDuration.label(500L))
        assertEquals("1.9 秒", HoldDuration.label(1900L))
        assertEquals("2 秒", HoldDuration.label(2000L))
        assertEquals("3 秒", HoldDuration.label(3000L))
    }

    @Test
    fun disabledContentDoesNotSuggestAnUnavailableGesture() {
        val disabled = prefs {
            putBoolean("image_sharing_enabled", false)
            putBoolean("text_sharing_enabled", false)
        }
        assertTrue(holdInstructions(disabled).contains("已关闭"))
    }

    @Test
    fun migrationPreservesPauseContentRulesAndMenuPreferences() {
        val original = prefs {
            putInt("content_capture_mode", DragShareSettings.CONTENT_CAPTURE_ACCESSIBILITY)
            putInt("accessibility_long_press_timeout_millis", 600)
            putInt("preview_distance_dp", 48)
            putBoolean("compact_menu", false)
            putBoolean("image_sharing_enabled", false)
            putStringArrayList("hidden_targets", arrayListOf(DropTools.QR))
            putString("app_rules", "example.app=OFF\nanother.app=DRAG")
            putString("pinned_text", "example.app/Share")
            putLong("pause_until_millis", System.currentTimeMillis() + 60_000)
        }
        original.saveLocal(app)
        val changed = DragShareSettings.readLocal(app)
        assertEquals(mapOf("example.app" to AppRule.OFF), changed.rules)
        assertTrue(changed.isAccessibilityCaptureMode())
        assertEquals(original.pauseUntilMillis, changed.pauseUntilMillis)
        assertEquals(original.rules, changed.rules)
        assertEquals(original.previewDistanceDp, changed.previewDistanceDp)
        assertEquals(listOf("example.app/Share"), changed.pinnedFor(false))
        assertFalse(changed.imageSharingEnabled)
        assertFalse(changed.compactMenu)
        assertFalse(changed.isTargetVisible(DropTools.QR))
        assertEquals(600, changed.accessibilityLongPressTimeoutMillis)
    }

    @Test
    fun instructionsFollowTheActualMenuEdge() {
        fun hint(style: Int, edge: Int) = holdInstructions(prefs {
            putInt("ui_style", style)
            putInt("simple_menu_position", edge)
        })
        val left = DragShareSettings.SIMPLE_MENU_POSITION_LEFT
        assertTrue(hint(DragShareSettings.STYLE_SIMPLE, left).contains("左边"))
        assertTrue(hint(DragShareSettings.STYLE_PORTAL, left).contains("底边"))
        assertTrue(hint(DragShareSettings.STYLE_CIRCLE, left).contains("左边或右边"))
        assertTrue(hint(DragShareSettings.STYLE_MODERN, DragShareSettings.SIMPLE_MENU_POSITION_TOP).contains("顶边"))
        assertTrue(hint(DragShareSettings.STYLE_MODERN, DragShareSettings.SIMPLE_MENU_POSITION_NEAR_HAND).contains("左边或右边"))
    }

    @Test
    fun obsoleteGestureRulesAreInheritedAndNeverOffered() {
        assertEquals(listOf(AppRule.INHERIT, AppRule.OFF, AppRule.TEXT, AppRule.IMAGE), AppRule.entries)
        val before = prefs {
            putString("app_rules", "a=EDGE\nb=DRAG\nc=OFF\nd=TEXT\ne=IMAGE")
        }
        val kept = mapOf("c" to AppRule.OFF, "d" to AppRule.TEXT, "e" to AppRule.IMAGE)
        assertEquals(kept, before.rules)
        assertEquals(AppRule.encode(kept), before.toBundle().getString("app_rules"))
        before.saveLocal(app)
        assertEquals(kept, DragShareSettings.readLocal(app).rules)
    }
}
