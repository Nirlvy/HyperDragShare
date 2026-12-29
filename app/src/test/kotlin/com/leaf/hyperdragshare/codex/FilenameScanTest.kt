package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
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
