package com.leaf.hyperdragshare.codex

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowApplication

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class QuickDragTest {
    private val app = RuntimeEnvironment.getApplication()
    private fun prefs(setup: Bundle.() -> Unit = {}) = DragShareSettings.fromBundle(Bundle().apply {
        putBoolean("quick_drag", true)
        setup()
    })
    private fun node(
        rect: Rect = Rect(30, 180, 320, 228),
        password: Boolean = false,
        leaf: Boolean = true,
        longClick: Boolean = true,
    ) = AccessibilityNodeSnapshot(
        bounds = rect, packageName = "example.app", className = "android.widget.FrameLayout",
        longClickable = longClick, password = password, leaf = leaf,
    )
    private fun select(
        nodes: List<AccessibilityNodeSnapshot>,
        settings: DragShareSettings = prefs(),
        selection: AccessibilityCandidateSelector.Selection? = null,
    ) = QuickDragRegion.select(selection, nodes, 100f, 200f, 360, 720, 1f, settings)

    @Test
    fun temporaryOverridePreservesTheOriginalSourceTriggerAndTimeout() {
        val original = DragShareSettings.defaults()
        assertFalse(original.quickDrag)
        assertTrue(original.isPortalCaptureMode())
        val quick = prefs {
            putInt("preview_trigger", DragShareSettings.PREVIEW_TOWARD_MENU)
            putInt("accessibility_long_press_timeout_millis", 600)
        }
        quick.saveLocal(app)
        val on = DragShareSettings.readLocal(app)
        assertTrue(on.quickDrag && on.isAccessibilityCaptureMode())
        assertEquals(250, on.resolveAccessibilityLongPressTimeoutMillis(500))
        assertEquals(DragShareSettings.PREVIEW_TOWARD_MENU, on.previewTrigger)
        val off = DragShareSettings.fromBundle(on.toBundle().apply { putBoolean("quick_drag", false) })
        assertTrue(off.isPortalCaptureMode())
        assertEquals(600, off.resolveAccessibilityLongPressTimeoutMillis(500))
        assertEquals(DragShareSettings.PREVIEW_TOWARD_MENU, off.previewTrigger)
    }

    @Test
    fun customLeafAtTheTouchProvidesOnlyItsOwnBounds() {
        val leaf = node()
        val selection = select(listOf(leaf))!!
        assertEquals(leaf.bounds, selection.candidate!!.bounds)
        assertTrue(selection.tryOcr && selection.isImage())
        assertNull(select(listOf(leaf), DragShareSettings.defaults()))
        assertNull(select(listOf(leaf), prefs { putBoolean("image_sharing_enabled", false) }))
    }

    @Test
    fun rejectsMissingOversizedOffscreenOrProtectedCrops() {
        assertNull(select(emptyList()))
        for (n in listOf(
            node(Rect(0, 0, 360, 720)), node(Rect(-4, 175, 315, 242)),
            node(Rect(0, 220, 350, 242)),
            node(leaf = false), node(longClick = false),
        )) assertNull(select(listOf(n)))
        // An explicit rejection also prevents scanning behind a protected control.
        assertNull(select(listOf(node(password = true)))!!.candidate)
        val overlappingPassword = node(Rect(260, 184, 270, 198), password = true)
        assertNull(select(listOf(node(), overlappingPassword))?.candidate)
    }

    @Test
    fun noAutomaticOcrForActualPicturesDirectTextOrRestrictedSharing() {
        val leaf = node()
        val photo = AccessibilityNodeSnapshot(
            bounds = leaf.bounds, packageName = "example.app", className = "android.widget.ImageView",
        )
        val picture = select(listOf(photo))!!
        assertEquals(photo.bounds, picture.candidate!!.bounds)
        assertTrue(picture.isImage())
        assertFalse(picture.tryOcr)
        val text = AccessibilityCandidate(AccessibilityCandidate.Kind.TEXT, leaf, "abc", false)
        val result = select(listOf(leaf), prefs(), AccessibilityCandidateSelector.Selection(text))!!
        assertSame(text, result.candidate)
        assertFalse(result.tryOcr)
        for (restricted in listOf(
            prefs { putBoolean("text_sharing_enabled", false) },
            prefs { putString("app_rules", "example.app=IMAGE") },
            prefs { putStringArrayList("hidden_targets", arrayListOf(DropTools.OCR)) },
        )) assertFalse(select(listOf(leaf), restricted)!!.tryOcr)
    }

    @Test
    fun textAndImagesOfferDifferentToolsAndRespectHiddenTargets() {
        val hidden = prefs { putStringArrayList("hidden_targets", arrayListOf(DropTools.QR)) }
        assertEquals(listOf(DropTools.SHELF), DropTools.visible(app, hidden, false).map { it.key() })
        val image = DropTools.visible(app, hidden, true)
        assertEquals(listOf(DropTools.SHELF, DropTools.RECOGNIZE), image.map { it.key() })
        assertEquals("提取文字", image.last().label)
        assertTrue(image.all { it.icon != null })
    }

    @Test
    fun pinnedAppKeepsItsSlotWhenToolsAndCustomActionsAppear() {
        val appTarget = ShareTarget(android.content.ComponentName("pkg", "Share"), "Pinned", null)
        val settings = prefs { putString("pinned_image", appTarget.key()) }
        val targets = listOf(appTarget) + DropTools.visible(app, settings, true)
        val menu = QuickMenu.arrange(app, targets, settings, true, emptyList())
        assertEquals(DropTools.RECOGNIZE, menu.first().key())
        assertSame(appTarget, menu[1])
        assertEquals(QuickMenu.MORE, menu.last().key())
        assertFalse(menu.any { it.key() == DropTools.SHELF })
        val full = prefs { putBoolean("compact_menu", false) }
        val expanded = QuickMenu.arrange(app, targets, full, true, emptyList())
        assertEquals(DropTools.keys, expanded.filter { it.isBuiltIn() }.map { it.key() }.toSet())
    }

    private fun route(key: String, text: Boolean = false): Intent {
        val args = Bundle().apply {
            putString("tool", key)
            if (text) putString("text", "test") else putParcelable(
                "image", Uri.parse("content://${ImageStagingClient.AUTHORITY}/shared/12345678-1234-1234-1234-123456789abc.png"),
            )
        }
        val pending = MoreTargets.create(app, args).getParcelable("picker", PendingIntent::class.java)!!
        assertTrue(pending.isImmutable)
        pending.send()
        return Shadow.extract<ShadowApplication>(app).nextStartedActivity
    }

    @Test
    fun toolDispatchIsExplicitAndOnlyScannerAcceptsScanModes() {
        for ((key, mode) in listOf(DropTools.RECOGNIZE to null, DropTools.OCR to "ocr", DropTools.QR to "qr")) {
            val destination = route(key)
            assertEquals(ScanActivity::class.java.name, destination.component?.className)
            assertEquals(mode, destination.getStringExtra("scan_mode"))
            assertThrows(IllegalArgumentException::class.java) { route(key, true) }
        }
        assertThrows(IllegalArgumentException::class.java) { route("arbitrary.destination") }
    }

    @Test
    fun twoShelfDropsGetDistinctImportIds() {
        val text = route(DropTools.SHELF, true)
        val image = route(DropTools.SHELF)
        assertEquals(ShelfActivity::class.java.name, text.component?.className)
        assertEquals("test", text.getStringExtra(Intent.EXTRA_TEXT))
        val first = text.getStringExtra(ShelfActivity.EXTRA_REQUEST_ID)
        val second = image.getStringExtra(ShelfActivity.EXTRA_REQUEST_ID)
        assertTrue(ShelfStore.validRequestId(first))
        assertTrue(ShelfStore.validRequestId(second))
        assertNotEquals(first, second)
    }
}
