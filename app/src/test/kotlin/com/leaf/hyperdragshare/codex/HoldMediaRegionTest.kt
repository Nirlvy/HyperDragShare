package com.leaf.hyperdragshare.codex

import android.graphics.Rect
import android.os.Bundle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class HoldMediaRegionTest {
    @Test
    fun mediaWinsOverTheEnclosingDescriptionEvenAfterAnUpgrade() {
        val post = node(Rect(8, 80, 350, 500), "android.view.ViewGroup", text = "Post caption", leaf = false)
        for (type in listOf(
            "android.widget.ImageView", "android.widget.VideoView", "android.view.TextureView", "android.view.SurfaceView",
        )) {
            val description = "A caption for this item"
            val media = node(mediaBounds, type, description = description)
            val nodes = listOf(post, media)
            assertMedia(mediaBounds, select(nodes, settings(hold = false)))
            assertMedia(mediaBounds, select(nodes, settings(hold = false, quick = true)))
            assertMedia(mediaBounds, select(nodes))
        }
    }

    @Test
    fun semanticDescriptionsAndSpecificViewIdsIdentifyMediaCards() {
        val post = node(Rect(0, 80, 360, 550), "android.view.ViewGroup", text = "Post caption", leaf = false)
        for (description in listOf("图片：湖面", "视频，00:23", "Photo: Lake view", "Embedded video")) {
            assertMedia(mediaBounds, select(listOf(post, node(mediaBounds, description = description))))
        }
        for (viewId in listOf("media_preview", "post_image", "photo_thumbnail")) {
            assertMedia(mediaBounds, select(listOf(post, node(mediaBounds, viewId = "example.app:id/$viewId"))))
        }
        val card = node(mediaBounds, "androidx.cardview.widget.CardView", description = "Video: Lake view", leaf = false)
        assertMedia(mediaBounds, select(listOf(post, card)))
    }

    @Test
    fun aLargeSelfDrawnPictureWithAFilenameLabelIsSharedAsPixels() {
        for (name in listOf("午后读书会-识图扫码测试.png", "封面 (2).JPEG", "IMG_0234.heic", "Card.WebP")) {
            assertMedia(mediaBounds, select(listOf(node(mediaBounds, description = name))))
            assertMedia(mediaBounds, select(listOf(node(mediaBounds, text = name, longClickable = true))))
            val tile = node(mediaBounds, "android.view.ViewGroup", description = name, leaf = false)
            val caption = node(Rect(100, 180, 280, 220), "android.widget.TextView", text = "Caption")
            assertEquals("Caption", select(listOf(tile, caption))?.candidate?.text)
        }
    }

    @Test
    fun filenamesInOrdinaryRowsAndLinksAreStillText() {
        for (item in listOf(
            node(mediaBounds, "android.widget.TextView", text = "cover.png", longClickable = true),
            node(Rect(0, 170, 300, 228), text = "cover.png", longClickable = true),
            node(mediaBounds, text = "cover.png"),
            node(mediaBounds, text = "https://example.org/note.jpg", longClickable = true),
            node(mediaBounds, text = "first line\ncover.png", longClickable = true),
            node(mediaBounds, text = "cover.png.txt", longClickable = true),
        )) {
            assertEquals(item.text, select(listOf(item))?.candidate?.text)
        }
    }

    @Test
    fun filenameHeuristicHonorsBoundsProtectionAndSharingSettings() {
        val tile = node(mediaBounds, description = "Card.png")
        val editor = node(Rect(260, 170, 330, 212), "android.widget.EditText", editable = true)
        assertNull(select(listOf(tile, editor))?.candidate)
        assertNull(select(listOf(node(mediaBounds, description = "Card.png", password = true)))?.candidate)
        assertFalse(select(listOf(node(Rect(0, 0, 360, 720), description = "Card.png")))?.isImage() == true)
    }

    @Test
    fun aSmallerSurfaceSuppliesOnlyItsVisibleBounds() {
        val player = node(Rect(0, 80, 360, 470), "android.widget.VideoView", leaf = false)
        val surface = node(Rect(-20, 120, 300, 340), "android.view.SurfaceView")
        assertMedia(Rect(0, 120, 300, 340), select(listOf(player, surface)))
        assertEquals(Rect(-20, 120, 300, 340), surface.bounds)
    }

    @Test
    fun independentTextAndControlsInsideMediaKeepTheirPriority() {
        val media = node(mediaBounds, "android.widget.VideoView")
        val caption = node(Rect(60, 180, 280, 230), "android.widget.TextView", text = "Subtitles")
        val button = node(Rect(80, 180, 120, 220), "android.widget.ImageButton")
        assertEquals("Subtitles", select(listOf(media, caption))?.candidate?.text)
        assertNull(select(listOf(media, button))?.candidate)
        assertMedia(mediaBounds, select(listOf(media, button), x = 160f))
    }

    @Test
    fun passwordAtTheTouchAndEditableOverlapBlockTheCrop() {
        val media = node(mediaBounds, "android.widget.ImageView")
        val password = node(Rect(80, 190, 110, 220), "android.widget.EditText", password = true)
        val editor = node(Rect(260, 170, 330, 212), "android.widget.EditText", editable = true)
        val controlsEnabled = settings { putBoolean("accessibility_skip_editable_controls", false) }
        assertNull(select(listOf(media, password), controlsEnabled)?.candidate)
        assertNull(select(listOf(media, editor))?.candidate)
        val adjoiningEditor = node(Rect(340, 170, 360, 212), "android.widget.EditText", editable = true)
        assertMedia(mediaBounds, select(listOf(media, adjoiningEditor)))
    }

    @Test
    fun absentHiddenAndOversizedMediaDoNotProduceAnImage() {
        for (node in listOf(
            node(Rect(0, 0, 360, 720), "android.view.SurfaceView"),
            node(Rect(8, 20, 352, 701), description = "图片"),
            node(mediaBounds, "android.widget.ImageView", visible = false),
            node(mediaBounds, "android.widget.FrameLayout", leaf = false),
            node(Rect(97, 196, 112, 210), "android.view.SurfaceView"),
            node(Rect(10, 100, 100, 300), "android.view.SurfaceView"),
        )) assertNull(select(listOf(node))?.candidate)
        assertNull(select(emptyList()))
    }

    @Test
    fun aLocalLongClickableCanvasCanBeUsedWithoutALabel() {
        assertMedia(mediaBounds, select(listOf(node(mediaBounds, longClickable = true))))
        val image = node(mediaBounds, "android.widget.ImageView")
        val smallerCanvas = node(Rect(60, 140, 180, 240), longClickable = true)
        assertMedia(mediaBounds, select(listOf(image, smallerCanvas)))
        for (node in listOf(
            node(mediaBounds),
            node(mediaBounds, leaf = false, longClickable = true),
            node(Rect(8, 80, 352, 560), longClickable = true),
            node(mediaBounds, "android.widget.FrameLayout", longClickable = true),
        )) assertNull(select(listOf(node))?.candidate)
    }

    @Test
    fun textLikeLeafUsesTheExistingOcrRules() {
        val line = node(Rect(30, 180, 320, 228), "android.widget.FrameLayout", longClickable = true)
        val result = select(listOf(line))!!
        assertEquals(line.bounds, result.candidate?.bounds)
        assertTrue(result.tryOcr)
        assertFalse(result.candidate!!.strongImage)
        assertFalse(select(listOf(line), settings { putBoolean("text_sharing_enabled", false) })!!.tryOcr)
        val hiddenOcr = settings { putStringArrayList("hidden_targets", arrayListOf(DropTools.OCR)) }
        assertFalse(select(listOf(line), hiddenOcr)!!.tryOcr)
    }

    private fun select(
        nodes: List<AccessibilityNodeSnapshot>,
        settings: DragShareSettings = settings(),
        x: Float = 100f,
    ): AccessibilityCandidateSelector.Selection? {
        val normal = AccessibilityCandidateSelector.select(
            AccessibilityNodeClassifier(1f, 360, 720).classify(nodes), x, 200f,
        )
        return QuickDragRegion.select(normal, nodes, x, 200f, 360, 720, 1f, settings)
    }

    private fun settings(hold: Boolean = true, quick: Boolean = false, setup: Bundle.() -> Unit = {}) =
        DragShareSettings.fromBundle(Bundle().apply {
            putBoolean("hold_drag", hold)
            putBoolean("quick_drag", quick)
            setup()
        })

    private fun assertMedia(bounds: Rect, selection: AccessibilityCandidateSelector.Selection?) {
        assertEquals(bounds, selection?.candidate?.bounds)
        assertTrue(selection!!.isImage())
        assertTrue(selection.candidate!!.strongImage)
        assertFalse(selection.tryOcr)
    }

    private fun node(
        bounds: Rect,
        className: String = "android.view.View",
        text: String? = null,
        description: String? = null,
        viewId: String? = null,
        leaf: Boolean = true,
        visible: Boolean = true,
        longClickable: Boolean = false,
        password: Boolean = false,
        editable: Boolean = false,
    ) = AccessibilityNodeSnapshot(
        bounds = bounds, packageName = "example.app", className = className, text = text,
        contentDescription = description, viewId = viewId, leaf = leaf, visible = visible,
        longClickable = longClickable, password = password, editable = editable,
    )

    private val mediaBounds = Rect(20, 120, 340, 360)
}
