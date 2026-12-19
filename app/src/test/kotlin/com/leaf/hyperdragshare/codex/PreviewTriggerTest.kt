package com.leaf.hyperdragshare.codex

import android.graphics.Rect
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
class PreviewTriggerTest {
    private fun options(block: Bundle.() -> Unit) =
        DragShareSettings.fromBundle(Bundle().apply(block))

    @Test
    fun unsetTriggersUseEdgeAndInvalidSettingsStillRequireMotion() {
        assertEquals(DragShareSettings.PREVIEW_AFTER_MOVE, options { putInt("preview_trigger", -1) }.previewTrigger)
        for (settings in listOf(DragShareSettings.defaults(), options {})) {
            assertEquals(DragShareSettings.PREVIEW_EDGE, settings.previewTrigger)
            assertEquals(24, settings.previewDistanceDp)
            assertTrue(settings.accessibilitySkipEditableControls)
            assertFalse(settings.isPaused())
        }
        assertEquals(12, options { putInt("preview_distance_dp", 2) }.previewDistanceDp)
        assertEquals(64, options { putInt("preview_distance_dp", 200) }.previewDistanceDp)
    }

    @Test
    fun newPreferencesSurviveDiskAndProviderRoundTrips() {
        val app = RuntimeEnvironment.getApplication()
        val original = DragShareSettings.readLocal(app)
        try {
            val settings = options {
                putInt("preview_trigger", DragShareSettings.PREVIEW_TOWARD_MENU)
                putInt("preview_distance_dp", 40)
                putBoolean("accessibility_skip_editable_controls", false)
                putLong("pause_until_millis", 123456789L)
            }
            settings.saveLocal(app)
            val copy = DragShareSettings.fromBundle(DragShareSettings.readLocal(app).toBundle())
            assertEquals(DragShareSettings.PREVIEW_TOWARD_MENU, copy.previewTrigger)
            assertEquals(40, copy.previewDistanceDp)
            assertFalse(copy.accessibilitySkipEditableControls)
            assertEquals(123456789L, copy.pauseUntilMillis)
        } finally {
            original.saveLocal(app)
        }
    }

    @Test
    fun pauseExpiresAtFifteenMinutesAndRejectsImpossibleEndTimes() {
        val now = 1_000_000L
        val settings = options { putLong("pause_until_millis", now + 900_000L) }
        assertTrue(settings.isPaused(now))
        assertTrue(settings.isPaused(now + 899_999L))
        assertFalse(settings.isPaused(now + 900_000L))
        assertFalse(settings.isPaused(now - 1L))
        assertFalse(DragShareSettings.isPauseActive(0L, now))
    }

    @Test
    fun distanceUsesDisplayDensityAndStraightLineDisplacement() {
        val settings = options { putInt("preview_trigger", DragShareSettings.PREVIEW_AFTER_MOVE) }
        fun accepts(x: Float, y: Float) = GestureMath.shouldStartPreview(settings, 2f, 0f, 0f, x, y)
        assertFalse(accepts(47f, 0f))
        assertTrue(accepts(48f, 0f))
        assertTrue(accepts(34f, 34f))
        assertFalse(accepts(Float.NaN, 48f))
        assertFalse(accepts(Float.POSITIVE_INFINITY, 48f))
        assertTrue(GestureMath.shouldStartPreview(
            options { putInt("preview_trigger", 0) }, 2f, 0f, 0f, 0f, 0f,
        ))
    }

    private fun toward(style: Int, position: Int, dx: Int, dy: Int): Boolean {
        val settings = options {
            putInt("preview_trigger", DragShareSettings.PREVIEW_TOWARD_MENU)
            putInt("ui_style", style)
            putInt("simple_menu_position", position)
        }
        return GestureMath.shouldStartPreview(settings, 1f, 100f, 100f, 100f + dx, 100f + dy)
    }

    @Test
    fun simpleAndModernRequireTheConfiguredDirectionAndDominantAxis() {
        for (style in listOf(DragShareSettings.STYLE_SIMPLE, DragShareSettings.STYLE_MODERN)) {
            assertTrue(toward(style, DragShareSettings.SIMPLE_MENU_POSITION_TOP, 1, -24))
            assertTrue(toward(style, DragShareSettings.SIMPLE_MENU_POSITION_BOTTOM, 1, 24))
            assertTrue(toward(style, DragShareSettings.SIMPLE_MENU_POSITION_LEFT, -24, 1))
            assertTrue(toward(style, DragShareSettings.SIMPLE_MENU_POSITION_RIGHT, 24, 1))
            assertFalse(toward(style, DragShareSettings.SIMPLE_MENU_POSITION_RIGHT, 24, 60))
            assertFalse(toward(style, DragShareSettings.SIMPLE_MENU_POSITION_LEFT, 40, 1))
        }
    }

    @Test
    fun glowAlwaysPullsDownAndCircleOrNearHandAcceptEitherSide() {
        assertTrue(toward(DragShareSettings.STYLE_PORTAL, DragShareSettings.SIMPLE_MENU_POSITION_LEFT, 0, 24))
        assertFalse(toward(DragShareSettings.STYLE_PORTAL, DragShareSettings.SIMPLE_MENU_POSITION_LEFT, -24, 0))
        for (dx in listOf(-24, 24)) {
            assertTrue(toward(DragShareSettings.STYLE_CIRCLE, DragShareSettings.SIMPLE_MENU_POSITION_TOP, dx, 0))
            assertTrue(toward(DragShareSettings.STYLE_MODERN, DragShareSettings.SIMPLE_MENU_POSITION_NEAR_HAND, dx, 0))
        }
        assertFalse(toward(DragShareSettings.STYLE_CIRCLE, DragShareSettings.SIMPLE_MENU_POSITION_TOP, 0, -50))
    }

    @Test
    fun controlsShieldNestedContentButOrdinaryTextRemainsEligible() {
        val bounds = Rect(10, 10, 100, 100)
        val text = AccessibilityNodeSnapshot(bounds, text = "sample")
        fun blocked(node: AccessibilityNodeSnapshot, enabled: Boolean = true) =
            AccessibilityCandidateSelector.isProtectedControl(listOf(text, node), 30f, 30f, enabled)
        assertFalse(blocked(text))
        assertTrue(blocked(AccessibilityNodeSnapshot(bounds, editable = true)))
        assertTrue(blocked(AccessibilityNodeSnapshot(bounds, password = true), false))
        assertFalse(blocked(AccessibilityNodeSnapshot(bounds, editable = true, visible = false)))
        assertFalse(blocked(AccessibilityNodeSnapshot(Rect(40, 40, 50, 50), editable = true)))
        for (type in listOf("EditText", "SeekBar", "RatingBar", "Slider")) {
            val control = AccessibilityNodeSnapshot(bounds, className = "widget.$type")
            assertTrue(blocked(control))
            assertFalse(blocked(control, false))
        }
    }
}
