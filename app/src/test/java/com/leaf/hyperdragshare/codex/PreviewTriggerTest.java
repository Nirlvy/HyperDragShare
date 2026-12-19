package com.leaf.hyperdragshare.codex;

import static com.leaf.hyperdragshare.codex.DragShareSettings.*;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.os.Bundle;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public final class PreviewTriggerTest {
    private static DragShareSettings settings(int trigger, int style, int position) {
        Bundle values = new Bundle();
        values.putInt("preview_trigger", trigger);
        values.putInt("ui_style", style);
        values.putInt("simple_menu_position", position);
        return DragShareSettings.fromBundle(values);
    }

    private static boolean moves(DragShareSettings rule, float dx, float dy) {
        return GestureMath.shouldStartPreview(rule, 2f, 200, 300, 200 + dx, 300 + dy);
    }

    @Test
    public void thresholdUsesDensityAndDisplacementIncludingDiagonalDrags() {
        for (int style : new int[]{STYLE_SIMPLE, STYLE_MODERN, STYLE_PORTAL, STYLE_CIRCLE}) {
            DragShareSettings rule = settings(PREVIEW_AFTER_MOVE, style, SIMPLE_MENU_POSITION_BOTTOM);
            assertFalse(moves(rule, 0, 0));
            assertFalse(moves(rule, -47, 0));
            assertFalse(moves(rule, Float.NaN, 100));
            assertTrue(moves(rule, -48, 0));
            assertTrue(moves(rule, 34, 34));
            assertTrue(moves(settings(PREVIEW_IMMEDIATE, style, SIMPLE_MENU_POSITION_TOP), 0, 0));
        }
    }

    @Test
    public void directionalRequiresEnoughMovementAlongTheChosenAxis() {
        int[][] directions = {
                {SIMPLE_MENU_POSITION_BOTTOM, 0, 48}, {SIMPLE_MENU_POSITION_TOP, 0, -48},
                {SIMPLE_MENU_POSITION_LEFT, -48, 0}, {SIMPLE_MENU_POSITION_RIGHT, 48, 0}
        };
        for (int[] d : directions) {
            DragShareSettings rule = settings(PREVIEW_TOWARD_MENU, STYLE_MODERN, d[0]);
            assertTrue(moves(rule, d[1], d[2]));
            assertFalse(moves(rule, -d[1], -d[2]));
            assertFalse(moves(rule, d[1] + 2 * d[2], d[2] + 2 * d[1]));
        }
    }

    @Test
    public void glowUsesBottomAndCircleOrNearHandUsesEitherSide() {
        DragShareSettings glow = settings(PREVIEW_TOWARD_MENU, STYLE_PORTAL, SIMPLE_MENU_POSITION_TOP);
        assertTrue(moves(glow, 0, 48));
        assertFalse(moves(glow, 0, -48));
        for (DragShareSettings rule : new DragShareSettings[]{
                settings(PREVIEW_TOWARD_MENU, STYLE_CIRCLE, SIMPLE_MENU_POSITION_BOTTOM),
                settings(PREVIEW_TOWARD_MENU, STYLE_SIMPLE, SIMPLE_MENU_POSITION_NEAR_HAND)}) {
            assertTrue(moves(rule, 48, -10));
            assertTrue(moves(rule, -48, 10));
            assertFalse(moves(rule, 48, 150));
        }
    }
}
