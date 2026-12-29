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
