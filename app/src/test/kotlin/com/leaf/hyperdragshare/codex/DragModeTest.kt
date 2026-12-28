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
    private val choices = listOf(DragMode.EDGE, DragMode.HORIZONTAL, DragMode.HOLD)
    private fun prefs(block: Bundle.() -> Unit) = DragShareSettings.fromBundle(Bundle().apply(block))

    @Test
    fun freshInstallHasThreeChoicesAndNoExtraAccessOrDebuggingEnabled() {
        val defaults = DragShareSettings.defaults()
        assertEquals(DragMode.EDGE, DragMode.current(defaults))
        assertTrue(defaults.isPortalCaptureMode())
        assertFalse(defaults.debugEnabled)
        assertTrue(defaults.compactMenu)
        for (mode in choices) {
            val selection = defaults.withDragMode(mode)
            assertEquals(mode, DragMode.current(selection))
            assertEquals(choices, mode.choices())
            assertEquals(mode != DragMode.EDGE, selection.isAccessibilityCaptureMode())
            assertFalse(selection.holdDrag && selection.quickDrag)
            assertFalse(selection.debugEnabled)
        }
    }

    @Test
    fun legacyTriggersSurviveSavingAndLeaveTheListAfterAnExplicitChange() {
        val expected = listOf(DragMode.IMMEDIATE, DragMode.MOVE, DragMode.TOWARD)
        for ((trigger, legacy) in expected.withIndex()) {
            val old = prefs { putInt("preview_trigger", trigger) }
            old.saveLocal(app)
            val current = DragShareSettings.readLocal(app)
            assertEquals(legacy, DragMode.current(current))
            assertSame(current, current.withDragMode(legacy))
            assertEquals(choices + legacy, legacy.choices())
            val horizontal = current.withDragMode(DragMode.HORIZONTAL)
            assertEquals(choices, DragMode.current(horizontal).choices())
            assertThrows(IllegalArgumentException::class.java) { horizontal.withDragMode(legacy) }
            val edge = horizontal.withDragMode(DragMode.EDGE)
            assertEquals(DragMode.EDGE, DragMode.current(edge))
            assertTrue(edge.isPortalCaptureMode())
        }
    }

    @Test
    fun switchingGesturesPreservesSourcePauseAppRulesTimingAndMenuPreferences() {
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
        var changed = original
        for (mode in listOf(DragMode.HOLD, DragMode.HORIZONTAL, DragMode.EDGE)) {
            changed = changed.withDragMode(mode)
            changed.saveLocal(app)
            changed = DragShareSettings.readLocal(app)
            assertTrue(changed.isAccessibilityCaptureMode())
            assertEquals(original.pauseUntilMillis, changed.pauseUntilMillis)
            assertEquals(original.rules, changed.rules)
            assertEquals(original.previewDistanceDp, changed.previewDistanceDp)
            assertEquals(listOf("example.app/Share"), changed.pinnedFor(false))
            assertFalse(changed.imageSharingEnabled)
            assertFalse(changed.compactMenu)
            assertFalse(changed.isTargetVisible(DropTools.QR))
            assertEquals(mode, DragMode.current(changed))
        }
        assertEquals(600, changed.resolveAccessibilityLongPressTimeoutMillis(500))
    }

    @Test
    fun instructionsFollowTheActualMenuEdge() {
        fun hint(style: Int, edge: Int) = DragMode.EDGE.hint(prefs {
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
    fun existingAppOverridesRetainTheirOwnMeaningWithoutOfferingThemToNewApps() {
        val common = listOf(AppRule.INHERIT, AppRule.OFF, AppRule.TEXT, AppRule.IMAGE)
        for (rule in common) assertEquals(common, rule.choices())
        for (rule in listOf(AppRule.DRAG, AppRule.EDGE)) {
            assertTrue(rule in rule.choices())
            assertTrue(rule.displayTitle().contains("旧版"))
            assertEquals(common.toSet() + rule, rule.choices().toSet())
        }
    }
}
