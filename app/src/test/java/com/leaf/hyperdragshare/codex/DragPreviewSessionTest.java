package com.leaf.hyperdragshare.codex;

import static android.view.MotionEvent.ACTION_CANCEL;
import static android.view.MotionEvent.ACTION_DOWN;
import static android.view.MotionEvent.ACTION_MOVE;
import static android.view.MotionEvent.ACTION_UP;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.shadows.ShadowLooper.shadowMainLooper;

import android.graphics.Bitmap;
import android.os.Bundle;

import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE, sdk = 35, qualifiers = "mdpi")
public final class DragPreviewSessionTest {
    private final DragShareController controller =
            new DragShareController(RuntimeEnvironment.getApplication());
    private final CapturedContent text = CapturedContent.text("sample", null, null);
    private final AtomicInteger finishes = new AtomicInteger();
    private long time;

    @After
    public void destroy() {
        controller.destroy();
    }

    private void pointer(int action, float x, float y) {
        controller.acceptPointerEvent(action, x, y, ++time, "root",
                action == ACTION_UP || action == ACTION_CANCEL ? finishes::incrementAndGet : null);
        shadowMainLooper().idle();
    }

    private void pick() {
        pointer(ACTION_DOWN, 100, 100);
        assertNotNull(controller.rootContact());
        controller.reservePortalHostFloatWindowSuppression();
        controller.show(text, 100, 100, DragShareSettings.defaults(), controller.rootContact());
    }

    @Test
    public void jitterAndEvenAFarUpNeverOpenAPreview() {
        pick();
        assertTrue(controller.shouldSuppressPortalHostFloatWindow());
        for (int i = 0; i < 10; i++) {
            pointer(ACTION_MOVE, 100 + (i % 2 == 0 ? 12 : -12), 100);
        }
        assertFalse(controller.isActive());
        pointer(ACTION_UP, 100, 500);
        assertEquals(1, finishes.get());
        assertFalse(controller.hasGesture());
        assertFalse(controller.shouldSuppressPortalHostFloatWindow());
    }

    @Test
    public void duplicatePickDoesNotResetAnchorAndRealMoveOpensOnce() {
        pick();
        pointer(ACTION_MOVE, 100, 120);
        controller.show(text, 100, 120, DragShareSettings.defaults(), controller.rootContact());
        pointer(ACTION_MOVE, 100, 124);
        assertTrue(controller.isActive());
        pointer(ACTION_CANCEL, 100, 124);
        assertFalse(controller.hasGesture());
        assertEquals(1, finishes.get());
    }

    @Test
    public void latePickCannotReuseReleasedContactOrAttachToAnotherFinger() {
        pointer(ACTION_DOWN, 100, 100);
        Object old = controller.rootContact();
        pointer(ACTION_UP, 100, 100);
        pointer(ACTION_DOWN, 100, 100);
        controller.reservePortalHostFloatWindowSuppression();
        controller.show(text, 100, 100, DragShareSettings.defaults(), old);
        pointer(ACTION_MOVE, 200, 200);
        assertFalse(controller.shouldSuppressPortalHostFloatWindow());
    }

    @Test
    public void queuedMoveAfterPhysicalReleaseDoesNotFlash() {
        pick();
        controller.acceptPointerEvent(ACTION_MOVE, 100, 200, ++time, "root");
        controller.acceptPointerEvent(ACTION_UP, 100, 200, ++time, "root");
        shadowMainLooper().runOneTask();
        assertFalse(controller.isActive());
        shadowMainLooper().idle();
        assertFalse(controller.hasGesture());
    }

    @Test
    public void interruptionAndNewDownDoNotInheritPendingPayload() {
        pick();
        pointer(ACTION_CANCEL, 100, 100);
        assertFalse(controller.shouldSuppressPortalHostFloatWindow());
        assertEquals(1, finishes.get());
        pick();
        pointer(ACTION_DOWN, 40, 40);
        pointer(ACTION_MOVE, 100, 400);
        assertFalse(controller.hasGesture());
    }

    @Test
    public void missingFallbackEventsExpireWithoutSharing() {
        controller.show(text, 100, 100, DragShareSettings.defaults());
        assertTrue(controller.hasGesture());
        shadowMainLooper().idleFor(3, TimeUnit.SECONDS);
        assertFalse(controller.shouldSuppressPortalHostFloatWindow());
    }

    @Test
    public void fallbackTimeoutOnlyAppliesToFallbackAndResetsWithMotion() {
        controller.show(text, 100, 100, DragShareSettings.defaults());
        shadowMainLooper().idleFor(2, TimeUnit.SECONDS);
        controller.acceptPointerEvent(ACTION_MOVE, 150, 100, ++time, "miui");
        shadowMainLooper().idleFor(2, TimeUnit.SECONDS);
        assertTrue(controller.isActive());
        shadowMainLooper().idleFor(1, TimeUnit.SECONDS);
        assertFalse(controller.hasGesture());
        pick();
        shadowMainLooper().idleFor(4, TimeUnit.SECONDS);
        assertTrue(controller.hasGesture());
    }

    @Test
    public void pendingImagesRecycleOnlyOwnedScreenshots() {
        for (boolean owned : new boolean[]{true, false}) {
            Bitmap bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
            controller.show(CapturedContent.image(bitmap, null, null, owned),
                    100, 100, DragShareSettings.defaults());
            controller.cancelActiveSession();
            assertEquals(owned, bitmap.isRecycled());
        }
    }

    @Test
    public void accessibilityUsesMovementDuringCaptureAndSupportsImmediateMode() {
        DragShareController service = new DragShareController(
                RuntimeEnvironment.getApplication(), OverlayWindowPolicy.accessibility());
        try {
            service.show(text, 100, 100, DragShareSettings.defaults());
            service.onRootDragSessionStarted(100, 101);
            assertFalse(service.isActive());
            service.onRootDragSessionStarted(100, 160);
            assertTrue(service.isActive());
            service.cancelActiveSession();
            Bundle options = new Bundle();
            options.putInt("preview_trigger", DragShareSettings.PREVIEW_IMMEDIATE);
            service.show(text, 100, 100, DragShareSettings.fromBundle(options));
            assertTrue(service.isActive());
        } finally {
            service.destroy();
        }
    }
}
