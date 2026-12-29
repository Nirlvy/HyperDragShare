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
            "android.widget.ImageView", "android.view.TextureView", "android.view.SurfaceView",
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
    fun touchingAPlayerDoesNotFallThroughToCaptionsImagesOrOcr() {
        val caption = node(Rect(50, 180, 330, 228), "android.widget.TextView", text = "Subtitles")
        val photo = node(mediaBounds, "android.widget.ImageView")
        val line = node(Rect(30, 180, 320, 228), "android.widget.FrameLayout", longClickable = true)
        for (player in listOf(
            node(mediaBounds, "android.widget.VideoView"),
            node(mediaBounds, "androidx.media3.ui.PlayerView", leaf = false),
            node(mediaBounds, "android.view.TextureView", description = "视频，00:23"),
            node(mediaBounds, description = "视频播放器，已暂停"),
            node(mediaBounds, description = "Video player: paused"),
            node(mediaBounds, "android.widget.FrameLayout", viewId = "example.app:id/video_player"),
            node(mediaBounds, "android.view.SurfaceView", viewId = "example.app:id/video_surface_view"),
            node(mediaBounds, viewId = "example.app:id/playerView"),
            node(Rect(0, 0, 360, 720), viewId = "example.app:id/exo_content_frame"),
        )) {
            for (other in listOf(caption, photo, line)) {
                val result = select(listOf(other, player))!!
                assertTrue(result.videoBlocked)
                assertNull(result.candidate)
                assertFalse(result.tryOcr)
            }
        }
    }

    @Test
    fun aRenderingSurfaceInAPrefixedPlayerContainerIsNotAStillPicture() {
        val surface = node(mediaBounds, "android.view.TextureView")
        val photo = node(mediaBounds, "android.widget.ImageView")
        for (id in listOf("feed_player_container", "detail_video_player", "player_surface_container")) {
            val panel = node(mediaBounds, "android.widget.FrameLayout", viewId = "app:id/$id", leaf = false)
            assertTrue(select(listOf(panel, surface))!!.videoBlocked)
            assertMedia(mediaBounds, select(listOf(panel, photo)))
        }
        val cover = node(mediaBounds, viewId = "app:id/video_player_cover")
        assertMedia(mediaBounds, select(listOf(cover, surface)))
    }

    @Test
    fun aSpeedGestureOrVideoRenderingContainerShieldsThePlayerButNotItsFeedCover() {
        val surface = node(mediaBounds, "android.view.TextureView")
        val cover = node(mediaBounds, "android.widget.ImageView", description = "视频封面")
        for (label in listOf("长按倍速播放", "长按屏幕 2 倍速播放", "长按快进")) {
            val player = node(mediaBounds, description = label, longClickable = true)
            assertTrue(select(listOf(player, cover))!!.videoBlocked)
            val comment = node(mediaBounds, "android.widget.TextView", text = label, longClickable = true)
            assertEquals(label, select(listOf(comment))?.candidate?.text)
        }
        for (id in listOf("detail_video_surface_view", "feed_player_texture", "player_render_view")) {
            val panel = node(mediaBounds, "android.widget.FrameLayout", viewId = "app:id/$id", leaf = false)
            assertTrue(select(listOf(panel, surface))!!.videoBlocked)
            assertMedia(mediaBounds, select(listOf(panel, cover)))
        }
        val tutorial = node(mediaBounds, description = "长按倍速播放的设置方法", longClickable = true)
        assertEquals(tutorial.contentDescription, select(listOf(tutorial))?.candidate?.text)
    }

    @Test
    fun commentsAndCoversRemainSelectableOutsideThePlayer() {
        val player = node(Rect(0, 0, 360, 200), "android.widget.VideoView")
        val hidden = node(mediaBounds, "android.widget.VideoView", visible = false)
        val comment = node(Rect(20, 200, 340, 230), "android.widget.TextView", text = "视频播放器真好用")
        assertEquals(comment.text, select(listOf(player, hidden, comment))?.candidate?.text)
        for (id in listOf("video_thumbnail", "video_preview", "video_player_cover")) {
            val cover = node(mediaBounds, "android.widget.ImageView", viewId = "example.app:id/$id", description = "视频")
            assertMedia(mediaBounds, select(listOf(player, hidden, cover)))
        }
    }

    @Test
    fun aBoundedCoverCanExposeOnlyAnIdOrAnAccessibilityLabel() {
        val bounds = Rect(30, 130, 190, 220)
        val card = node(Rect(12, 90, 340, 410), "android.view.ViewGroup", leaf = false)
        for (id in listOf("cover", "iv_cover", "video_cover", "video_player_cover", "thumbnail",
            "iv_video_cover", "cover_image", "coverImageView", "thumbnail_view")) {
            val cover = node(bounds, "android.widget.FrameLayout", viewId = "example.app:id/$id")
            assertMedia(bounds, select(listOf(card, cover)))
        }
        // Before dedicated cover support, a labelled thumbnail was already a media region.
        val thumb = node(bounds, viewId = "example.app:id/video_thumbnail", description = "视频")
        assertMedia(bounds, select(listOf(card, thumb)))
        for (label in listOf("封面", "视频封面", "缩略图", "视频缩略图", "Thumbnail", "Video cover")) {
            assertMedia(bounds, select(listOf(card, node(bounds, description = label))))
        }
    }

    @Test
    fun anIndependentFeedCoverCanBeCustomDrawnAndHaveAPrefixedResourceName() {
        val wide = Rect(30, 130, 190, 220)
        val classic = Rect(30, 110, 190, 230)
        val items = listOf(
            node(wide, "android.widget.FrameLayout", viewId = "sample:id/feed_video_cover"),
            node(classic, "sample.SimpleDraweeView", viewId = "sample:id/cover"),
            node(classic, "sample.VideoCoverView"),
        )
        for (cover in items) assertMedia(cover.bounds, select(listOf(cover)))
    }

    @Test
    fun feedAndGridCoversKeepTheirOwnBoundsWhenOnlyTheWrapperHasAnId() {
        val b = Rect(20, 110, 180, 210)
        val title = node(Rect(20, 211, 180, 249), "android.widget.TextView", text = "Title", depth = 1)
        for (id in listOf("cover_layout", "cover_parent", "cover")) {
            val frame = node(b, "android.widget.FrameLayout", viewId = "sample:id/$id", leaf = false, depth = 1)
            val blank = node(b, "android.widget.FrameLayout", depth = 2)
            val tree = listOf(node(Rect(20, 110, 180, 290), leaf = false), frame, blank, title)
            assertMedia(b, select(tree))
            assertMedia(b, select(listOf(node(b, "android.widget.FrameLayout", viewId = "sample:id/$id"))))
            assertNull(select(listOf(frame))?.candidate)
            val body = node(b, "android.widget.TextView", text = "caption", depth = 2)
            assertEquals("caption", select(listOf(frame, body))?.candidate?.text)
            assertNull(select(listOf(frame, node(b, "android.widget.FrameLayout", depth = 3)))?.candidate)
            assertNull(select(listOf(frame, node(b, "android.widget.FrameLayout", depth = 2, visible = false)))?.candidate)
            assertNull(select(listOf(frame, blank, node(b, "android.widget.ImageButton")))?.candidate)
            assertTrue(select(tree + node(b, "android.widget.VideoView"))!!.videoBlocked)
        }
    }

    @Test
    fun searchAndFeedBadgesIdentifyAnOtherwiseAnonymousCoverInTheSameCard() {
        for ((w, h, badgeId) in listOf(
            Triple(172, 97, "duration_badge"), Triple(135, 76, "duration"), Triple(160, 100, "cover_bottom_info_container"),
        )) {
            val b = Rect(10, 150, 10 + w, 150 + h)
            val card = node(Rect(4, 130, 350, 275), "android.view.ViewGroup", leaf = false)
            val tile = node(b, "android.widget.FrameLayout", depth = 1)
            val badge = node(Rect(b.right - 36, b.bottom - 15, b.right, b.bottom),
                "android.widget.TextView", viewId = "sample:id/$badgeId", text = "02:18", depth = 1)
            val title = node(Rect(190, 150, 345, 225), "android.widget.TextView",
                viewId = "sample:id/title", text = "Video title", depth = 1)
            val tree = listOf(card, tile, badge, title)
            assertMedia(b, select(tree))
            assertEquals(title.text, select(tree, x = 200f)?.candidate?.text)
            assertNull(select(listOf(card, tile, title))?.candidate)
            assertNull(select(listOf(card, tile, badge))?.candidate)
            assertNull(select(listOf(card, tile, card, badge, title))?.candidate)
            val merged = node(b, "android.widget.FrameLayout", leaf = false, depth = 1)
            val body = node(Rect(12, 154, 111, 170), "android.widget.TextView", text = "Body", depth = 2)
            assertNull(select(listOf(card, merged, body, badge, title))?.candidate)
            val layer = node(b, "android.widget.FrameLayout", depth = 2)
            assertNull(select(listOf(card, merged, layer, body, badge, title))?.candidate)
            val text = node(Rect(10, 140, 120, 214), "android.widget.TextView", text = "Real text", depth = 1)
            assertEquals(text.text, select(tree + text)?.candidate?.text)
            assertNull(select(tree + node(b, "android.widget.EditText", editable = true))?.candidate)
            assertTrue(select(tree + node(b, "android.widget.VideoView"))!!.videoBlocked)
        }
    }

    @Test
    fun searchDurationCanBeNestedOnlyInsideItsLocalBadge() {
        val b = Rect(10, 150, 182, 247)
        val card = node(Rect(4, 130, 350, 275), "android.view.ViewGroup", leaf = false)
        val tile = node(b, "android.widget.FrameLayout", depth = 1)
        val title = node(Rect(190, 150, 345, 225), "android.widget.TextView",
            viewId = "sample:id/title", text = "Video title", depth = 1)
        val duration = node(Rect(145, 220, 176, 241), "android.widget.TextView",
            viewId = "sample:id/duration", text = "02:18", depth = 2)
        fun result(wrapper: Rect) = select(listOf(card, tile, node(wrapper, "android.widget.FrameLayout",
            leaf = false, depth = 1), duration, title))
        assertMedia(b, result(Rect(142, 217, 181, 245)))
        assertNull(result(Rect(8, 135, 349, 264))?.candidate)
        assertNull(result(Rect(25, 220, 65, 240))?.candidate)
    }

    @Test
    fun coverHintsNeverTurnBodyTextLinksOrActionsIntoPictures() {
        val id = "example.app:id/video_cover"
        for (item in listOf(
            node(mediaBounds, text = "正文", viewId = id),
            node(mediaBounds, text = "https://example.org/cover", description = "视频封面"),
            node(mediaBounds, description = "视频封面：https://example.org/cover", viewId = id),
            node(mediaBounds, description = "封面设计教程", viewId = id),
            node(mediaBounds, "android.widget.TextView", text = "视频封面", viewId = id),
        )) assertEquals(item.text ?: item.contentDescription, select(listOf(item))?.candidate?.text)

        for (name in listOf("discover", "cover_title", "cover_button", "thumbnail_menu")) {
            assertNull(select(listOf(node(mediaBounds, viewId = "example.app:id/$name")))?.candidate)
        }
    }

    @Test
    fun aCoverNeedsAnIndependentLocalBoundaryAndAnUnobstructedTouch() {
        val id = "example.app:id/video_cover"
        for (item in listOf(
            node(mediaBounds, "android.view.ViewGroup", viewId = id, leaf = false),
            node(mediaBounds, "android.widget.ImageButton", viewId = id),
            node(Rect(0, 0, 360, 720), viewId = id),
            node(Rect(8, 80, 352, 560), viewId = id),
            node(Rect(20, 180, 330, 220), "android.widget.FrameLayout", viewId = id),
        )) assertNull(select(listOf(item))?.candidate)

        val cover = node(mediaBounds, viewId = id)
        val title = node(mediaBounds, "android.widget.TextView", text = "独立标题")
        val action = node(mediaBounds, "android.widget.ImageButton")
        val editor = node(Rect(270, 170, 330, 212), "android.widget.EditText", editable = true)
        val player = node(mediaBounds, "android.widget.VideoView")
        assertEquals(title.text, select(listOf(cover, title))?.candidate?.text)
        assertNull(select(listOf(cover, action))?.candidate)
        assertNull(select(listOf(cover, editor))?.candidate)
        assertTrue(select(listOf(cover, player))!!.videoBlocked)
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
    fun aFileNameAndAChatImageHintCanDescribeTheSamePicture() {
        val file = "读书会-识图扫码测试.png"
        for (label in listOf("[图片]", "图片消息", "打开图片", "View image")) {
            val tile = node(mediaBounds, text = file, description = label, longClickable = true)
            assertMedia(mediaBounds, select(listOf(tile)))
            val body = node(mediaBounds, text = "正文", description = label, longClickable = true)
            assertEquals("正文", select(listOf(body))?.candidate?.text)
        }
        val text = node(mediaBounds, text = file, description = "下载文件", longClickable = true)
        assertEquals(file, select(listOf(text))?.candidate?.text)
    }

    @Test
    fun aBoundedPhotoWithOnlyAnImageActionLabelIsNotBodyText() {
        val picture = node(mediaBounds, description = "查看大图", longClickable = true)
        assertMedia(mediaBounds, select(listOf(picture)))
        val text = node(mediaBounds, "android.widget.TextView", text = "查看大图", longClickable = true)
        val button = node(Rect(24, 172, 240, 216), description = "查看大图", longClickable = true)
        val message = node(mediaBounds, description = "查看大图的步骤", longClickable = true)
        for (item in listOf(text, button, message)) {
            assertEquals(item.text ?: item.contentDescription, select(listOf(item))?.candidate?.text)
        }
    }

    @Test
    fun clickAndFilenameMayBelongToDifferentNodesOfOnePicture() {
        val tile = node(mediaBounds, "android.widget.FrameLayout", leaf = false, longClickable = true)
        val file = node(mediaBounds, text = "card.png", depth = 1)
        assertMedia(mediaBounds, select(listOf(tile, file)))
        val row = node(mediaBounds, "android.widget.TextView", text = file.text, depth = 1)
        assertEquals(file.text, select(listOf(tile, row))?.candidate?.text)
        val other = node(Rect(0, 0, 360, 440), leaf = false, longClickable = true)
        assertEquals(file.text, select(listOf(other, file))?.candidate?.text)
        assertEquals(file.text, select(listOf(tile, node(mediaBounds, text = file.text)))?.candidate?.text)
    }

    @Test
    fun aRepeatedFilenameInsideAPictureDoesNotReplaceItsPixels() {
        val image = node(mediaBounds, "android.widget.ImageView", description = "card.png", leaf = false)
        val label = node(Rect(36, 140, 322, 320), "android.widget.TextView", text = "card.png", depth = 1)
        assertMedia(mediaBounds, select(listOf(image, label)))
        for (value in listOf("other.png", "https://example.org/card.png", "标题")) {
            val body = node(label.bounds, "android.widget.TextView", text = value, depth = 1)
            assertEquals(value, select(listOf(image, body))?.candidate?.text)
        }
        val row = node(Rect(36, 180, 322, 218), "android.widget.TextView", text = "card.png", depth = 1)
        assertEquals("card.png", select(listOf(image, row))?.candidate?.text)
    }

    @Test
    fun aLandscapeTileWithoutARoleKeepsItsImageMenuInsteadOfAutomaticOcr() {
        val tile = node(Rect(30, 140, 250, 260), "android.widget.FrameLayout", longClickable = true)
        val selection = select(listOf(tile))!!
        assertTrue(selection.isImage())
        assertEquals(tile.bounds, selection.candidate!!.bounds)
        assertFalse(selection.tryOcr)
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
    fun aSmallerSurfaceSuppliesOnlyItsVisibleBoundsOutsideAPlayer() {
        val panel = node(Rect(0, 80, 360, 470), "android.widget.FrameLayout", leaf = false)
        val surface = node(Rect(-20, 120, 300, 340), "android.view.SurfaceView")
        assertMedia(Rect(0, 120, 300, 340), select(listOf(panel, surface)))
        assertEquals(Rect(-20, 120, 300, 340), surface.bounds)
        val player = node(panel.bounds, "android.widget.VideoView", leaf = false)
        assertTrue(select(listOf(player, surface))!!.videoBlocked)
        val card = node(panel.bounds, description = "Embedded video", leaf = false)
        assertTrue(select(listOf(card, surface))!!.videoBlocked)
    }

    @Test
    fun independentTextAndControlsInsideMediaKeepTheirPriority() {
        val media = node(mediaBounds, "android.widget.ImageView")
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
        depth: Int = 0,
    ) = AccessibilityNodeSnapshot(
        bounds = bounds, packageName = "example.app", className = className, text = text,
        contentDescription = description, viewId = viewId, leaf = leaf, visible = visible,
        longClickable = longClickable, password = password, editable = editable, depth = depth,
    )

    private val mediaBounds = Rect(20, 120, 340, 360)
}
