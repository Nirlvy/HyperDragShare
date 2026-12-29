package com.leaf.hyperdragshare.codex

import android.os.Bundle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE)
class PortalHostFloatWindowSuppressionTest {
    @Test
    fun staleClaimsExpireAndOldSessionsCannotReleaseANewerOne() {
        val first = Any()
        val next = Any()
        val enabled = DragShareSettings.fromBundle(Bundle().apply { putBoolean("hold_drag", true) })
        val paused = DragShareSettings.fromBundle(enabled.toBundle().apply {
            putLong("pause_until_millis", System.currentTimeMillis() + 60000L)
        })
        try {
            assertFalse(PortalCardGuard.active(DragShareSettings.defaults(), 990))
            PortalCardGuard.claim(first, 1, 1000)
            assertTrue(PortalCardGuard.active(enabled, 1100))
            assertTrue(PortalCardGuard.active(DragShareSettings.defaults(), 1100))
            assertFalse(PortalCardGuard.active(paused, 1100))
            assertFalse(PortalCardGuard.active(enabled, 7000))
            PortalCardGuard.claim(next, 1, 8000)
            PortalCardGuard.release(first)
            assertTrue(PortalCardGuard.active(enabled, 8150))
            PortalCardGuard.claim(next, 2, 8200)
            PortalCardGuard.release(next, 1)
            assertTrue(PortalCardGuard.active(enabled, 8250))
            PortalCardGuard.release(next, 2)
            assertFalse(PortalCardGuard.active(enabled, 8350))
        } finally {
            PortalCardGuard.release(first)
            PortalCardGuard.release(next)
        }
    }

    @Test
    fun pendingPortalPreviewSuppressesHostFloatWindowBeforeItBecomesActive() {
        val controller = DragShareController(
            RuntimeEnvironment.getApplication(),
            OverlayWindowPolicy.portal(),
        )

        assertFalse(controller.shouldSuppressPortalHostFloatWindow())

        controller.reservePortalHostFloatWindowSuppression()

        assertTrue(controller.shouldSuppressPortalHostFloatWindow())

        controller.destroy()

        assertFalse(controller.shouldSuppressPortalHostFloatWindow())
    }
}
