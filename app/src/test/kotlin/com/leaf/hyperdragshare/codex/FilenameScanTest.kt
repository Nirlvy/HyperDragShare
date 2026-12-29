package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.graphics.PointF
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class FilenameScanTest {
    private val tile = Rect(20, 80, 340, 260)
    private val prefs = DragShareSettings.defaults()
    private fun option(
        bounds: Rect = tile, name: String = "card.png", leaf: Boolean = true,
        other: AccessibilityNodeSnapshot? = null, complete: Boolean = true, settings: DragShareSettings = prefs,
    ): FilenameScan? {
        val node = AccessibilityNodeSnapshot(
            bounds = bounds, packageName = "sample.app", className = "android.widget.TextView", text = name, leaf = leaf,
        )
        return FilenameScan.forText(
            AccessibilityCandidate(AccessibilityCandidate.Kind.TEXT, node, name, false),
            listOfNotNull(node, other), 360, 720, 1f, settings, complete,
        )
    }

    @Test
    fun ordinaryTextLinksAndHiddenActionsDoNotSampleOrOfferPicking() {
        for (value in listOf("正文", "https://example.org/photo.png", "正文\ncard.png", "photo.png.txt")) {
            assertNull(option(name = value))
        }
        for (changes in listOf<Bundle.() -> Unit>(
            { putBoolean("text_sharing_enabled", false) },
            { putBoolean("image_sharing_enabled", false) },
            { putString("app_rules", "sample.app=TEXT") },
            { putString("app_rules", "sample.app=OFF") },
            { putStringArrayList("hidden_targets", arrayListOf(DropTools.RECOGNIZE)) },
        )) assertNull(option(settings = DragShareSettings.fromBundle(Bundle().apply(changes))))
    }

    @Test
    fun onlyABoundedIndependentFilenameTileCanSupplyPixels() {
        assertEquals(tile, option()!!.bounds)
        for (bounds in listOf(Rect(0, 0, 360, 720), Rect(-1, 80, 300, 280), Rect(12, 80, 340, 138))) {
            assertNull(option(bounds)!!.bounds)
        }
        assertNull(option(complete = false)!!.bounds)
        assertNull(option(leaf = false)!!.bounds)
        val corner = Rect(300, 200, 345, 235)
        for (overlap in listOf(
            AccessibilityNodeSnapshot(corner, "sample.app", password = true),
            AccessibilityNodeSnapshot(corner, "sample.app", editable = true),
            AccessibilityNodeSnapshot(corner, "sample.app", "android.widget.ImageButton"),
            AccessibilityNodeSnapshot(corner, "sample.app", "android.widget.VideoView"),
            AccessibilityNodeSnapshot(corner, "another.app"),
            AccessibilityNodeSnapshot(corner, "sample.app", "android.widget.TextView", text = "other message"),
            AccessibilityNodeSnapshot(corner, "sample.app", "android.widget.ImageView"),
        )) assertNull(option(other = overlap)!!.bounds)
    }

    @Test
    fun onlyAnIndependentNarrowRowCanRequestAPortalImage() {
        val row = Rect(20, 80, 340, 122)
        assertTrue(option(row)!!.allowPortal)
        assertFalse(option(row, complete = false)!!.allowPortal)
        assertFalse(option(Rect(0, 0, 360, 720))!!.allowPortal)
        assertFalse(option(Rect(-1, 80, 340, 122))!!.allowPortal)
        for (node in listOf(
            AccessibilityNodeSnapshot(row, "sample.app", password = true),
            AccessibilityNodeSnapshot(row, "sample.app", editable = true),
            AccessibilityNodeSnapshot(row, "another.app"),
            AccessibilityNodeSnapshot(row, "sample.app", "android.widget.VideoView"),
            AccessibilityNodeSnapshot(row, "sample.app", text = "another.png"),
        )) assertFalse(option(row, other = node)!!.allowPortal)
    }

    private val row = Rect(20, 80, 340, 142)
    private val filename = AccessibilityNodeSnapshot(
        Rect(80, 90, 322, 132), "sample.app", "android.widget.TextView", text = "card.png",
        depth = 1, traversalOrder = 3,
    )
    private val icon = AccessibilityNodeSnapshot(
        Rect(28, 90, 70, 132), "sample.app", "android.widget.ImageView", depth = 1, traversalOrder = 2,
    )

    private fun attachment(
        item: AccessibilityNodeSnapshot, vararg nodes: AccessibilityNodeSnapshot, complete: Boolean = true,
    ): FilenameScan = requireNotNull(FilenameScan.forText(
        AccessibilityCandidate(AccessibilityCandidate.Kind.TEXT, item, "card.png", false),
        nodes.toList(), 360, 720, 1f, prefs, complete,
    ))

    private fun assertPortalOnly(scan: FilenameScan, alternate: Rect? = null) {
        assertTrue(scan.allowPortal)
        assertNull(scan.bounds)
        assertEquals(alternate, scan.portalBounds)
        assertEquals(HoldLog.Step.FILE_ATTACHMENT, scan.unavailable)
    }

    @Test
    fun aButtonNamedForTheAttachmentAllowsMatchingButNeverACropEvenAtTileSize() {
        for (role in listOf("android.widget.Button", "android.widget.ImageButton")) {
            val button = AccessibilityNodeSnapshot(
                tile, "sample.app", role, contentDescription = "card.png", clickable = true,
            )
            assertPortalOnly(attachment(button, button))
            assertFalse(attachment(button, button, complete = false).allowPortal)
        }
    }

    @Test
    fun aFilenameAndItsPassiveIconCanMatchTheExactRowOrTheSelectedLabel() {
        val page = AccessibilityNodeSnapshot(Rect(0, 0, 360, 720), "sample.app", leaf = false)
        for (role in listOf("android.widget.Button", "android.view.ViewGroup")) {
            val owner = AccessibilityNodeSnapshot(
                row, "sample.app", role, clickable = true, leaf = false, traversalOrder = 1,
            )
            val nodes = listOf(owner, icon, filename)
            val chosen = AccessibilityCandidateSelector.select(
                AccessibilityNodeClassifier(1f, 360, 720).classify(nodes), 110f, 112f,
            )
            val candidate = QuickDragRegion.select(chosen, nodes, 110f, 112f, 360, 720, 1f, prefs)!!.candidate!!
            assertEquals(AccessibilityCandidate.Kind.TEXT, candidate.kind)
            assertEquals(filename.text, candidate.text)
            assertEquals(filename.bounds, candidate.bounds)
            assertPortalOnly(FilenameScan.forText(candidate, nodes, 360, 720, 1f, prefs, true)!!, row)
        }
        val button = AccessibilityNodeSnapshot(
            row, "sample.app", "android.widget.Button", text = "card.png", leaf = false, traversalOrder = 1,
        )
        assertPortalOnly(attachment(filename, button, filename), row)
        assertPortalOnly(attachment(button, button, icon))
        assertNull(attachment(filename, page, icon, filename).portalBounds)
    }

    private fun pressIcon(
        nodes: List<AccessibilityNodeSnapshot>, complete: Boolean = true, settings: DragShareSettings = prefs,
    ): AccessibilityCandidateSelector.Selection? {
        val chosen = AccessibilityCandidateSelector.select(
            AccessibilityNodeClassifier(1f, 360, 720).classify(nodes), 48f, 112f,
        )
        val original = QuickDragRegion.select(chosen, nodes, 48f, 112f, 360, 720, 1f, settings)
        val hit = original?.candidate ?: return original
        return FilenameScan.forIcon(hit, nodes, 360, 720, 1f, settings, complete) ?: original
    }

    @Test
    fun holdingThePassiveIconUsesTheFilenameAndOnlyTheVerifiedRowBoundary() {
        val button = AccessibilityNodeSnapshot(
            row, "sample.app", "android.widget.Button", contentDescription = filename.text, leaf = false,
        )
        val group = AccessibilityNodeSnapshot(
            row, "sample.app", "android.view.ViewGroup", clickable = true, leaf = false,
        )
        for (nodes in listOf(listOf(button, icon), listOf(group, icon, filename), listOf(group, filename, icon))) {
            val selected = requireNotNull(pressIcon(nodes))
            val item = requireNotNull(selected.candidate)
            assertEquals(AccessibilityCandidate.Kind.TEXT, item.kind)
            assertEquals(filename.text, item.text)
            assertEquals(row, item.bounds)
            assertFalse(selected.tryOcr)
            val scan = requireNotNull(selected.fileScan)
            assertPortalOnly(scan)
            val now = SystemClock.uptimeMillis()
            val point = PointF(48f, 112f)
            PortalImageBridge.begin(
                this, 1L, "sample.app", item.bounds, point, 10f, now, 2000L, false, scan.portalBounds,
            ) { true }
            try {
                fun request(bounds: Rect) = PortalImageBridge.request(prefs, Bundle().apply {
                    putString("source", "sample.app")
                    putLong("observed", now)
                    putParcelable("point", point)
                    putParcelable("bounds", bounds)
                    putBoolean("image", true)
                })
                assertNull(request(icon.bounds))
                assertNull(request(filename.bounds))
                assertNull(request(tile))
                assertNotNull(request(row))
            } finally {
                PortalImageBridge.cancel(this)
            }
        }
    }

    @Test
    fun aVerifiedIconDoesNotFallBackToACropWhenTheScanIsUnavailable() {
        val owner = AccessibilityNodeSnapshot(row, "sample.app", "android.widget.Button", leaf = false)
        val nodes = listOf(owner, icon, filename)
        assertNull(pressIcon(nodes, complete = false)!!.candidate)
        val textOnly = DragShareSettings.fromBundle(Bundle().apply { putBoolean("image_sharing_enabled", false) })
        val selected = requireNotNull(pressIcon(nodes, settings = textOnly))
        assertEquals(filename.text, selected.candidate!!.text)
        assertNull(selected.fileScan)

        val tiny = AccessibilityNodeSnapshot(
            Rect(28, 92, 68, 132), "sample.app", "android.widget.Button", text = filename.text, leaf = false,
        )
        val inset = AccessibilityNodeSnapshot(
            Rect(38, 102, 58, 122), "sample.app", "android.widget.ImageView", depth = 1, traversalOrder = 2,
        )
        assertNull(pressIcon(listOf(tiny, inset))!!.candidate)
    }

    @Test
    fun holdingAnOrdinaryPictureOrAPlayerCannotSelectANearbyFilename() {
        val button = AccessibilityNodeSnapshot(row, "sample.app", "android.widget.Button", leaf = false)
        val action = AccessibilityNodeSnapshot(
            icon.bounds, "sample.app", "android.widget.ImageView", clickable = true, depth = 1, traversalOrder = 2,
        )
        val photo = AccessibilityNodeSnapshot(
            Rect(28, 90, 114, 176), "sample.app", "android.widget.ImageView", depth = 1, traversalOrder = 2,
        )
        val card = AccessibilityNodeSnapshot(tile, "sample.app", "android.widget.Button", text = filename.text, leaf = false)
        for (nodes in listOf(listOf(icon, filename), listOf(button, action, filename), listOf(card, photo))) {
            val original = requireNotNull(pressIcon(nodes))
            assertTrue(original.isImage())
            assertEquals(nodes.single { it.className == "android.widget.ImageView" }.bounds, original.candidate!!.bounds)
            assertNull(original.fileScan)
        }
        val video = AccessibilityNodeSnapshot(row, "sample.app", "android.widget.VideoView")
        assertTrue(pressIcon(listOf(button, icon, filename, video))!!.videoBlocked)
        val password = AccessibilityNodeSnapshot(icon.bounds, "sample.app", password = true)
        assertNull(pressIcon(listOf(button, icon, filename, password))!!.candidate)
    }

    @Test
    fun theEntireButtonMustBeIndependentIncludingTheSpaceOutsideTheLabel() {
        val button = AccessibilityNodeSnapshot(
            row, "sample.app", "android.widget.Button", leaf = false, traversalOrder = 1,
        )
        val b = icon.bounds
        for (other in listOf(
            AccessibilityNodeSnapshot(b, "sample.app", password = true),
            AccessibilityNodeSnapshot(b, "sample.app", editable = true),
            AccessibilityNodeSnapshot(b, "sample.app", "android.widget.EditText"),
            AccessibilityNodeSnapshot(b, "sample.app", "android.widget.VideoView"),
            AccessibilityNodeSnapshot(b, "sample.app", "android.widget.ImageButton"),
            AccessibilityNodeSnapshot(b, "sample.app", "android.widget.ImageView", clickable = true, depth = 1),
            AccessibilityNodeSnapshot(b, "sample.app", "android.widget.ImageView", windowLayer = 1, depth = 1),
            AccessibilityNodeSnapshot(b, "another.app", "android.widget.ImageView", depth = 1),
            AccessibilityNodeSnapshot(b, "sample.app", "android.widget.TextView", text = "other.png", depth = 1),
            AccessibilityNodeSnapshot(filename.bounds, "sample.app", "android.widget.ImageView", depth = 1),
        )) {
            val scan = if (other.depth == 0) attachment(filename, button, icon, filename, other)
                else attachment(filename, button, other, filename)
            assertFalse(scan.allowPortal)
            assertNull(scan.portalBounds)
            assertNull(scan.bounds)
        }
    }

    @Test
    fun aContainingControlMustBeTheActualLocalAttachmentOwner() {
        for (bad in listOf(
            AccessibilityNodeSnapshot(Rect(0, 0, 360, 720), "sample.app", "android.widget.Button", leaf = false),
            AccessibilityNodeSnapshot(Rect(-1, 80, 340, 142), "sample.app", "android.widget.Button", leaf = false),
            AccessibilityNodeSnapshot(row, "sample.app", "android.widget.Button", text = "delete", leaf = false),
            AccessibilityNodeSnapshot(row, "sample.app", "android.widget.Button", editable = true, leaf = false),
            AccessibilityNodeSnapshot(row, "sample.app", "android.widget.Button", password = true, leaf = false),
            AccessibilityNodeSnapshot(row, "sample.app", "android.widget.Switch", leaf = false),
            AccessibilityNodeSnapshot(row, "sample.app", "android.widget.RadioButton", leaf = false),
            AccessibilityNodeSnapshot(row, "sample.app", "android.widget.Button", depth = 1, leaf = false),
        )) assertFalse(attachment(filename, bad, icon, filename).allowPortal)
    }

    @Test
    fun identicalFilenameOnAParentAndItsOnlyLeafKeepsTheOriginalTile() {
        fun label(
            index: Int, depth: Int, leaf: Boolean, name: String = "sample.png",
            bounds: Rect = tile, layer: Int = 1, role: String = "android.widget.TextView",
        ) = AccessibilityNodeSnapshot(
            bounds, "sample.app", role, text = name, leaf = leaf, depth = depth,
            windowLayer = layer, traversalOrder = index,
        )
        fun area(vararg nodes: AccessibilityNodeSnapshot): Rect? {
            val buckets = AccessibilityNodeClassifier(1f, 360, 720).classify(nodes.toList())
            val chosen = AccessibilityCandidateSelector.select(buckets, 90f, 160f)
            val candidate = QuickDragRegion.select(
                chosen, nodes.toList(), 90f, 160f, 360, 720, 1f, prefs,
            )!!.candidate!!
            assertEquals(AccessibilityCandidate.Kind.TEXT, candidate.kind)
            return FilenameScan.forText(candidate, nodes.toList(), 360, 720, 1f, prefs, true)!!.bounds
        }
        val parent = label(1, 0, false)
        val child = label(2, 1, true)
        assertEquals(tile, area(child))
        assertEquals(tile, area(parent, child))
        assertNull(area(parent))
        assertNull(area(parent, label(2, 1, true, "other.png")))
        assertNull(area(parent, label(2, 1, true, layer = 2)))
        assertNull(area(parent, label(2, 0, true)))
        assertNull(area(parent, child, label(3, 1, true)))
        assertNull(area(parent, label(2, 1, true, role = "android.widget.Button")))
    }

    @Test
    fun aLateOrDuplicateCaptureCannotReplaceTheOriginalOrEscapeCleanup() {
        fun frame() = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val scan = option()!!
        val first = frame()
        scan.offer(first)
        val second = frame()
        scan.offer(second)
        assertTrue(second.isRecycled)
        assertSame(first, scan.take())
        scan.discard()
        assertFalse(first.isRecycled)
        first.recycle()
        val late = frame()
        scan.offer(late)
        assertTrue(late.isRecycled)
        assertFalse(scan.hasCrop())
    }
}
