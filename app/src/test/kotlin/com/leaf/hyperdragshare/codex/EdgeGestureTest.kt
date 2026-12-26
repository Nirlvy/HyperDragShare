package com.leaf.hyperdragshare.codex

import android.os.Bundle
import android.view.MotionEvent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "w360dp-h720dp-mdpi")
class EdgeGestureTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun settings(block: Bundle.() -> Unit = {}) = DragShareSettings.fromBundle(Bundle().apply {
        putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
        block()
    })

    @Test
    fun recognizesOnlyMenuEdgeWithMotionAndInsets() {
        fun side(x: Float, y: Float, startX: Float = 170f, startY: Float = 350f) =
            EdgeGesture.side(settings(), 1f, 360, 720, 24, 30, startX, startY, x, y)
        assertNull(side(175f, 645f))
        assertEquals(DragShareSettings.SIMPLE_MENU_POSITION_BOTTOM, side(175f, 646f))
        assertNull(side(175f, 680f, 175f, 668f))
        assertNull(side(320f, 680f, 50f, 650f))
        assertNull(side(175f, 0f))
        assertNull(side(Float.NaN, 680f))
    }

    @Test
    fun rejectsReservedStatusAndNavigationBarTouches() {
        fun side(position: Int, y: Float) = EdgeGesture.side(
            settings { putInt("simple_menu_position", position) },
            1f, 360, 720, 24, 30, 180f, 350f, 180f, y,
        )
        val top = DragShareSettings.SIMPLE_MENU_POSITION_TOP
        val bottom = DragShareSettings.SIMPLE_MENU_POSITION_BOTTOM
        assertNull(side(top, 23f))
        assertNull(side(bottom, 691f))
        assertEquals(top, side(top, 24f))
        assertEquals(bottom, side(bottom, 690f))
    }

    @Test
    fun resolvesCircleNearHandGlowAndModernEdges() {
        fun side(style: Int, pos: Int, x: Float, y: Float) = EdgeGesture.side(
            settings { putInt("ui_style", style); putInt("simple_menu_position", pos) },
            2f, 720, 1440, 50, 30, 360f, 720f, x, y,
        )
        assertEquals(2, side(2, 1, 80f, 720f))
        assertEquals(3, side(3, 4, 660f, 720f))
        assertEquals(0, side(3, 0, 360f, 120f))
        assertEquals(1, side(1, 0, 360f, 1340f))
        assertNull(side(0, 3, 30f, 720f))
    }

    @Test
    fun appRulesRoundTripWithHapticsAndPause() {
        val rules = mapOf("a.one" to AppRule.TEXT, "b.two" to AppRule.EDGE, "c" to AppRule.INHERIT)
        val prefs = settings {
            putString("app_rules", AppRule.encode(rules))
            putBoolean("haptic_feedback", false)
        }
        prefs.saveLocal(app)
        DragShareSettings.setPause(app, true)
        val copy = DragShareSettings.fromBundle(DragShareSettings.readLocal(app).toBundle())
        assertTrue(copy.isPaused())
        assertFalse(copy.hapticFeedback)
        assertEquals(rules - "c", copy.rules)
        assertEquals(AppRule.TEXT, AppRule.resolve(copy, "a.one"))
        assertEquals(AppRule.EDGE, AppRule.resolve(copy, null))
        assertEquals(AppRule.INHERIT, AppRule.resolve(copy, "b"))
        DragShareSettings.setPause(app, false)
        assertFalse(DragShareSettings.readLocal(app).isPaused())
    }

    @Test
    fun appRulesOnlyRestrictEnabledContentAndUnknownValuesAreIgnored() {
        assertTrue(AppRule.TEXT.allows(false))
        assertFalse(AppRule.TEXT.allows(true))
        assertTrue(AppRule.IMAGE.allows(true))
        assertFalse(AppRule.IMAGE.allows(false))
        assertFalse(AppRule.OFF.allows(false))
        assertFalse(AppRule.OFF.allows(true))
        assertEquals(3, AppRule.EDGE.trigger(0))
        assertEquals(1, AppRule.DRAG.trigger(3))
        assertEquals(2, AppRule.IMAGE.trigger(2))
        assertTrue(AppRule.decode("x=NEXT\n=TEXT\nfoo").isEmpty())
    }

    @Test
    fun foregroundPackageRejectsSystemUiAndMalformedAnswer() {
        assertEquals("org.example.docs", PortalSourceApp.parse("topResumedActivity=ActivityRecord{ab u10 org.example.docs/.Doc t42}"))
        assertNull(PortalSourceApp.parse("mResumedActivity: ActivityRecord{ab u0 com.android.systemui/.Shade t22}"))
        assertNull(PortalSourceApp.parse("not resumed"))
    }

    private fun edgeController(): DragShareController {
        val c = DragShareController(app)
        c.acceptPointerEvent(MotionEvent.ACTION_DOWN, 140f, 250f, 1L, "root")
        shadowMainLooper().idle()
        c.show(CapturedContent.text("sample", null, null), 140f, 250f, settings {
            putInt("simple_menu_position", DragShareSettings.SIMPLE_MENU_POSITION_LEFT)
        })
        return c
    }

    private fun move(c: DragShareController, x: Float, time: Long = 2L) {
        c.acceptPointerEvent(MotionEvent.ACTION_MOVE, x, 250f, time, "root")
        shadowMainLooper().idle()
    }

    @Test
    fun quickFlickAndEarlyUpCannotOpenPreview() {
        val c = edgeController()
        try {
            move(c, 10f)
            shadowMainLooper().idleFor(89, TimeUnit.MILLISECONDS)
            assertFalse(c.isActive())
            c.acceptPointerEvent(MotionEvent.ACTION_UP, 10f, 250f, 3L, "root")
            shadowMainLooper().idleFor(120, TimeUnit.MILLISECONDS)
            assertFalse(c.hasGesture())
        } finally { c.destroy() }
    }

    @Test
    fun movingOutResetsTimerAndCenterCancelsAfterConfirmation() {
        val c = edgeController()
        try {
            move(c, 12f)
            shadowMainLooper().idleFor(80, TimeUnit.MILLISECONDS)
            move(c, 80f, 3L)
            shadowMainLooper().idleFor(100, TimeUnit.MILLISECONDS)
            assertFalse(c.isActive())
            move(c, 10f, 4L)
            shadowMainLooper().idleFor(90, TimeUnit.MILLISECONDS)
            assertTrue(c.isActive())
            move(c, 180f, 5L)
            assertFalse(c.hasGesture())
        } finally { c.destroy() }
    }

    @Test
    fun disabledAppDoesNotShowEvenWithAnImmediateGlobalTrigger() {
        val c = DragShareController(app)
        try {
            c.show(CapturedContent.text("sample", "x.docs", null), 150f, 200f, settings {
                putString("app_rules", "x.docs=OFF")
                putInt("preview_trigger", 0)
            })
            move(c, 0f)
            shadowMainLooper().idleFor(1, TimeUnit.SECONDS)
            assertFalse(c.isActive())
            assertTrue(c.shouldSuppressPortalHostFloatWindow())
            c.acceptPointerEvent(MotionEvent.ACTION_UP, 0f, 200f, 3L, "root")
            shadowMainLooper().idle()
            assertFalse(c.hasGesture())
        } finally { c.destroy() }
    }
}
