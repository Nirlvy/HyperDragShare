package com.leaf.hyperdragshare.codex

import android.graphics.Rect

internal object HoldMediaRegion {
    private const val LABEL_END = """(?:$|[\s:：,，.。;；(（—-])"""
    private val imageLabel = Regex("^(?:image|photo|picture|图片|图像|照片)$LABEL_END", RegexOption.IGNORE_CASE)
    private val videoLabel = Regex("""^(?:(?:embedded\s+)?video|视频)$LABEL_END""", RegexOption.IGNORE_CASE)
    private val playerLabel = Regex("""^(?:video\s+player|视频播放器)$LABEL_END""", RegexOption.IGNORE_CASE)
    private val speedAction = Regex("""长按(?:屏幕)?\s*(?:快进|(?:\d(?:\.\d+)?\s*)?倍速(?:播放)?)""")
    private val playerContainer = Regex(
        """(?:^|_)(?:video_player|player_(?:view|container|surface_container)|(?:video|player)_(?:surface|texture|render)(?:_view)?)$""",
    )
    private val playerIds = setOf(
        "videoview", "videosurface", "videosurfaceview", "videotexture", "videotextureview",
        "videoplayer", "videoplayerview", "videoplayercontainer", "videoplayerlayout", "videoplayersurface",
        "player", "playerview", "playersurface", "playersurfaceview", "playercontainer",
        "exoplayerview", "exocontentframe", "exosurface",
    )
    // Some custom and Compose image tiles expose a filename as their only accessible label.
    private val imageFile = Regex(
        """[^\p{Cc}\\/:*?"<>|]{1,240}\.(?:png|jpe?g|webp|gif|heic|heif|avif|bmp)""",
        RegexOption.IGNORE_CASE,
    )
    private val chatImageLabel = Regex(
        """(?:\[图片\]|图片消息|打开图片|查看图片|查看大图|open image|view image|image attachment)""",
        RegexOption.IGNORE_CASE,
    )
    private val mediaId = Regex(
        """(?:^|_)(?:(?:media|image|photo|video)_(?:preview|thumbnail|player|surface|view)|(?:post|media|content)_(?:image|photo|video))$""",
    )
    private val coverId = Regex(
        """(?:(?:feed|card|search|result|iv|image|media|video|video_player|square)_){0,3}(?:cover|thumbnail)(?:_?(?:image(?:_?view)?|view))?""",
        RegexOption.IGNORE_CASE,
    )
    private val coverFrames = setOf("cover_layout", "cover_parent", "cover_container")
    private val coverBadges = setOf("duration", "duration_badge", "cover_bottom_info_container")
    private val titleIds = setOf("title", "title_v2", "video_title", "tv_title")
    private val coverLabel = Regex(
        """^(?:(?:视频)?(?:封面|缩略图)|(?:video\s+)?(?:cover|thumbnail))(?=$LABEL_END)""",
        RegexOption.IGNORE_CASE,
    )

    fun select(
        selection: AccessibilityCandidateSelector.Selection?,
        nodes: List<AccessibilityNodeSnapshot>,
        x: Float,
        y: Float,
        width: Int,
        height: Int,
        density: Float,
        settings: DragShareSettings,
    ): AccessibilityCandidateSelector.Selection? {
        if (selection != null && selection.candidate == null) return selection
        val screen = Rect(0, 0, width, height)
        if (!screen.hits(x, y) || AccessibilityCandidateSelector.isProtectedControl(
                nodes, x, y, settings.accessibilitySkipEditableControls,
            )
        ) return AccessibilityCandidateSelector.Selection(null)

        val hits = nodes.filter { it.visible && it.bounds.hits(x, y) }
        // Accessibility snapshots lack reliable z-order within a window. A player shields
        // overlapping nodes as well. An explicit rejection also prevents an OCR fallback.
        if (hitsPlayer(hits)) return AccessibilityCandidateSelector.Selection(null, videoBlocked = true)
        val screenArea = screen.area()
        val media = hits.mapNotNull { node ->
            val bounds = Rect(node.bounds)
            if (!bounds.intersect(screen)) return@mapNotNull null
            val evidence = node.mediaEvidence(bounds, density, screenArea, nodes) ?: return@mapNotNull null
            Region(node, bounds, evidence)
        }
        if (media.isEmpty()) {
            val candidate = selection?.candidate
            if (candidate?.kind != AccessibilityCandidate.Kind.TEXT && hits.any { it.isControl() }) {
                return AccessibilityCandidateSelector.Selection(null)
            }
            return selection?.takeUnless {
                candidate != null && (candidate.strongImage || !candidate.bounds.hits(x, y))
            }
        }

        val localMedia = media.filter { region ->
            val minSize = region.evidence.minSizeDp * density
            if (region.evidence == Evidence.COVER) {
                val b = region.bounds
                if (b != region.node.bounds || b.area() >= screenArea / 2 ||
                    maxOf(b.width(), b.height()) > minOf(b.width(), b.height()) * 3
                ) return@filter false
            }
            !region.node.packageName.isNullOrBlank() && region.bounds.area() < screenArea * 0.8 &&
                region.bounds.width() >= minSize && region.bounds.height() >= minSize
        }.minWithOrNull(
            compareBy<Region> { it.evidence == Evidence.LONG_CLICKABLE_LEAF }
                .thenBy { it.bounds.area() }.thenByDescending { it.node.depth },
        )

        // An enclosing card can expose a merged caption. Look for the separate text or
        // control actually under the finger before using the media region.
        val mediaArea = localMedia?.bounds?.area() ?: media.minOf { it.bounds.area() }
        val mediaNodes = media.mapTo(HashSet()) { it.node }
        val foreground = hits.filter {
            val overCover = localMedia?.evidence == Evidence.COVER && it.bounds == localMedia.bounds
            (it.bounds.area() < mediaArea || overCover) && it !in mediaNodes &&
                (it.leaf || it.isControl() || it.className.orEmpty().endsWith("TextView")) &&
                !it.repeatsImageName(localMedia, density)
        }
        val text = AccessibilityCandidateSelector.select(
            AccessibilityNodeClassifier(density, width, height).classify(foreground), x, y,
        )
        if (text?.candidate?.kind == AccessibilityCandidate.Kind.TEXT) return text
        if (localMedia == null || foreground.any { it.isControl() }) {
            return AccessibilityCandidateSelector.Selection(null)
        }

        val (node, bounds) = localMedia
        val source = if (bounds == node.bounds) node else AccessibilityNodeSnapshot(
            bounds = bounds,
            packageName = node.packageName,
            leaf = node.leaf,
            insideWebView = node.insideWebView,
            depth = node.depth,
            traversalOrder = node.traversalOrder,
        )
        return AccessibilityCandidateSelector.Selection(
            AccessibilityCandidate(AccessibilityCandidate.Kind.IMAGE_REGION, source, null, true),
        )
    }

    fun isImageFilename(value: String?): Boolean = imageFile.matches(value.orEmpty().trim())

    fun isExcludedControl(node: AccessibilityNodeSnapshot): Boolean = node.isControl()

    fun hitsPlayer(hits: List<AccessibilityNodeSnapshot>): Boolean {
        var surface = false
        var video = false
        for (node in hits) {
            val name = node.className.orEmpty().substringAfterLast('.')
            if (name.endsWith("VideoView") || name.endsWith("PlayerView") ||
                name.endsWith("VideoSurfaceView") || name.endsWith("VideoTextureView")
            ) return true
            if (node.isControl() || name.endsWith("TextView") || name.endsWith("ImageView") || name == "Image") continue
            val id = node.viewId?.substringAfterLast('/')?.lowercase()
            if (id != null && id.replace("_", "") in playerIds) return true
            val label = node.contentDescription.orEmpty().trim()
            if (playerLabel.containsMatchIn(label)) return true
            // A player can expose a generic surface and put its video label on the parent.
            // Either clue on its own also occurs on still images and feed thumbnails.
            val render = name.endsWith("SurfaceView") || name.endsWith("TextureView")
            if ((render || node.longClickable) && speedAction.matches(label)) return true
            if (render) surface = true
            if (videoLabel.containsMatchIn(label) || (id != null && playerContainer.containsMatchIn(id))) video = true
        }
        return surface && video
    }

    // Snapshot order is preorder. Only a directly enclosing, equally sized tile may
    // supply the click action for an otherwise unlabelled filename leaf.
    private fun AccessibilityNodeSnapshot.hasClickableOwner(nodes: List<AccessibilityNodeSnapshot>): Boolean {
        if (depth == 0) return false
        for (i in nodes.indexOf(this) - 1 downTo 0) {
            val owner = nodes[i]
            if (owner.depth >= depth) continue
            return owner.depth == depth - 1 && owner.visible && !owner.leaf &&
                owner.packageName == packageName && owner.windowLayer == windowLayer && owner.bounds == bounds &&
                (owner.clickable || owner.longClickable) && !owner.password && !owner.isControl() &&
                owner.text.isNullOrBlank() && owner.contentDescription.isNullOrBlank()
        }
        return false
    }

    // A filename can be exposed twice, on the image and on an inset label.
    // Keep independent captions, actionable labels and narrow file rows selectable.
    private fun AccessibilityNodeSnapshot.repeatsImageName(media: Region?, density: Float): Boolean {
        if (media == null || !leaf || clickable || longClickable || isControl() || password ||
            depth <= media.node.depth || packageName != media.node.packageName ||
            !media.bounds.contains(bounds) || minOf(bounds.width(), bounds.height()) < Evidence.FILENAME.minSizeDp * density
        ) return false
        val name = text.orEmpty().trim().ifEmpty { contentDescription.orEmpty().trim() }
        return imageFile.matches(name) && (contentDescription.isNullOrBlank() || contentDescription.trim() == name) &&
            (media.node.contentDescription?.trim() == name || media.node.text?.trim() == name)
    }

    private fun AccessibilityNodeSnapshot.mediaEvidence(
        bounds: Rect, density: Float, screenArea: Long, nodes: List<AccessibilityNodeSnapshot>,
    ): Evidence? {
        if (password || isControl()) return null
        val name = className.orEmpty().substringAfterLast('.')
        if (name == "Image" || name.endsWith("ImageView") ||
            name.endsWith("TextureView") || name.endsWith("SurfaceView")
        ) return Evidence.ROLE
        val card = name == "View" || name == "ViewGroup" ||
            name.endsWith("Layout") || name.endsWith("CardView")
        val coverView = name.endsWith("CoverView") || name.endsWith("ThumbnailView")
        if ((card || coverView || name.endsWith("DraweeView")) && (leaf || text.isNullOrBlank())) {
            val label = contentDescription.orEmpty().trim()
            val id = viewId.orEmpty().substringAfterLast('/')
            val cover = coverLabel.find(label)
            if (coverView || cover != null || id in coverFrames || coverId.matches(id)) {
                val descriptiveOnly = label.isEmpty() || cover?.value == label ||
                    videoLabel.matches(label) || imageLabel.matches(label)
                if (text.isNullOrBlank() && descriptiveOnly &&
                    (leaf || hasMatchingLayer(nodes))
                ) return Evidence.COVER
            } else if (card) {
                if (imageLabel.containsMatchIn(label) || videoLabel.containsMatchIn(label) ||
                    mediaId.containsMatchIn(id)
                ) return Evidence.LABEL_OR_ID
                if (id.isEmpty() && label.isEmpty() && text.isNullOrBlank() &&
                    hasCardMetadata(nodes, density) && (leaf || hasMatchingLayer(nodes))
                ) return Evidence.COVER
            }
        }

        val shortSide = minOf(bounds.width(), bounds.height())
        val longSide = maxOf(bounds.width(), bounds.height())
        // Do not reinterpret text rows, links, filenames in captions or the whole screen as pictures.
        if (card && shortSide >= Evidence.FILENAME.minSizeDp * density && longSide <= shortSide * 3 &&
            bounds.area() < screenArea * 0.8
        ) {
            val label = contentDescription.orEmpty().trim()
            val value = text.orEmpty().trim()
            if ((value.isEmpty() || value == label) && imageFile.matches(label)) return Evidence.FILENAME
            if (leaf && (label.isEmpty() || chatImageLabel.matches(label))) {
                val evidence = when {
                    value.isEmpty() && label.isNotEmpty() -> Evidence.CHAT_IMAGE
                    imageFile.matches(value) -> Evidence.FILENAME
                    else -> null
                }
                if (evidence != null && (clickable || longClickable || hasClickableOwner(nodes))) return evidence
            }
        }

        // A self-drawn media leaf can expose only its hit box and long-click action.
        if (name == "View" && leaf && longClickable && text.isNullOrBlank() &&
            contentDescription.isNullOrBlank() && shortSide >= Evidence.LONG_CLICKABLE_LEAF.minSizeDp * density &&
            longSide <= shortSide * 2f && bounds.area() < screenArea / 2
        ) return Evidence.LONG_CLICKABLE_LEAF
        return null
    }

    // Android may expose a named cover as a FrameLayout wrapping an unlabelled drawing layer.
    // The blank child must occupy this exact box. Never enlarge a crop to the enclosing post.
    private fun AccessibilityNodeSnapshot.hasMatchingLayer(nodes: List<AccessibilityNodeSnapshot>): Boolean {
        val index = nodes.indexOf(this)
        if (index < 0) return false
        var found = false
        for (i in index + 1 until nodes.size) {
            val child = nodes[i]
            if (child.depth <= depth) break
            if (!child.visible || child.bounds.isEmpty) continue
            // Multiple visible layers or a caption at a different position may be a merged post.
            if (found || child.depth != depth + 1 || !child.leaf || child.bounds != bounds ||
                child.packageName != packageName || child.windowLayer != windowLayer ||
                child.password || child.isControl() || !child.text.isNullOrBlank() ||
                !child.contentDescription.isNullOrBlank()
            ) return false
            val name = child.className.orEmpty().substringAfterLast('.')
            found = name == "View" || name == "ViewGroup" || name.endsWith("Layout") ||
                name.endsWith("ImageView") || name.endsWith("DraweeView")
            if (!found) return false
        }
        return found
    }

    // On some feeds only the duration badge and title keep their view ids. Both must
    // belong to this card. Their positions verify an existing node, never define a crop.
    private fun AccessibilityNodeSnapshot.hasCardMetadata(nodes: List<AccessibilityNodeSnapshot>, density: Float): Boolean {
        if (depth == 0 || insideWebView || bounds.width() < 80f * density ||
            bounds.width().toFloat() !in bounds.height() * 1.4f..bounds.height() * 2.1f
        ) return false
        var parent = nodes.indexOf(this) - 1
        while (parent >= 0 && nodes[parent].depth >= depth) parent--
        val card = nodes.getOrNull(parent) ?: return false
        if (card.depth != depth - 1 || !card.visible || card.leaf || card.password || card.isControl() ||
            card.packageName != packageName || card.windowLayer != windowLayer ||
            !card.bounds.contains(bounds) || card.bounds == bounds
        ) return false
        fun isLocalBadge(b: Rect) = bounds.contains(b) && !b.isEmpty &&
            b.height() <= bounds.height() / 2 && b.centerY() >= bounds.centerY()
        var badge = false
        var badgeBox: Rect? = null
        var title = false
        for (i in parent + 1 until nodes.size) {
            val item = nodes[i]
            if (item.depth < depth) break
            if (item.depth == depth) badgeBox = null
            if (!item.visible || item.packageName != packageName || item.windowLayer != windowLayer ||
                item.bounds.isEmpty || item.password || item.isControl()
            ) continue
            val b = item.bounds
            if (item.depth == depth && !item.leaf && isLocalBadge(b)) badgeBox = b
            val id = item.viewId?.substringAfterLast('/') ?: continue
            if (item.depth == depth && id in coverBadges && isLocalBadge(b)) badge = true
            if (item.depth == depth + 1 && id == "duration" && badgeBox?.contains(b) == true) badge = true
            if (id in titleIds && item.depth <= depth + 1 && card.bounds.contains(b) &&
                !Rect.intersects(b, bounds) && (!item.text.isNullOrBlank() || !item.contentDescription.isNullOrBlank())
            ) title = true
            if (badge && title) return true
        }
        return false
    }

    private fun AccessibilityNodeSnapshot.isControl(): Boolean {
        val name = className.orEmpty()
        return editable || name.endsWith("EditText") || name.endsWith("Button") ||
            name.endsWith("Switch") || name.endsWith("CheckBox") || name.endsWith("SeekBar") ||
            name.endsWith("Slider") || name.endsWith("RatingBar") || name.endsWith("Spinner")
    }

    private fun Rect.hits(x: Float, y: Float): Boolean =
        x >= left && x < right && y >= top && y < bottom

    private fun Rect.area(): Long = width().toLong() * height()

    private enum class Evidence(val minSizeDp: Float) {
        ROLE(20f),
        LABEL_OR_ID(44f),
        COVER(44f),
        CHAT_IMAGE(72f),
        FILENAME(72f),
        LONG_CLICKABLE_LEAF(80f),
    }

    private data class Region(val node: AccessibilityNodeSnapshot, val bounds: Rect, val evidence: Evidence)
}
