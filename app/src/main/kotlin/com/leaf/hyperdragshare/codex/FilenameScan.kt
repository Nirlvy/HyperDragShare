package com.leaf.hyperdragshare.codex

import android.graphics.Bitmap
import android.graphics.Rect

/**
 * Scanner-only pixels. A matched portal image supersedes the optional filename crop.
 * Neither changes the text or the visible region passed to other targets.
 */
internal class FilenameScan private constructor(
    val bounds: Rect?,
    val unavailable: HoldLog.Step? = null,
    val allowPortal: Boolean = bounds != null,
    // An additional exact callback boundary. Never use it for a screenshot.
    val portalBounds: Rect? = null,
) {
    var hasPortal = false
        private set
    private var crop: Bitmap? = null
    private var closed = false

    @Synchronized
    fun offer(bitmap: Bitmap) {
        if (closed || crop != null) bitmap.recycle() else crop = bitmap
    }

    @Synchronized
    fun preferPortal(bitmap: Bitmap) {
        if (closed) return bitmap.recycle()
        crop?.recycle()
        hasPortal = true
        crop = bitmap
    }

    @Synchronized
    fun hasCrop() = crop != null

    @Synchronized
    fun take(): Bitmap? {
        closed = true
        return crop.also { crop = null }
    }

    fun discard() = take()?.recycle()

    companion object {
        fun portalOnly() = FilenameScan(null)

        fun enabled(settings: DragShareSettings, pkg: String?, image: Boolean = false): Boolean =
            !pkg.isNullOrBlank() && !settings.isPaused() && settings.imageSharingEnabled &&
                AppRule.resolve(settings, pkg).allows(true) &&
                (image || (settings.textSharingEnabled && AppRule.resolve(settings, pkg).allows(false))) &&
                !settings.isAccessibilityPackageBlacklisted(pkg) && settings.isTargetVisible(DropTools.RECOGNIZE) &&
                ScanMode.enabled(settings).isNotEmpty()

        fun forText(
            candidate: AccessibilityCandidate,
            nodes: List<AccessibilityNodeSnapshot>,
            width: Int,
            height: Int,
            density: Float,
            settings: DragShareSettings,
            complete: Boolean,
        ): FilenameScan? {
            if (candidate.kind != AccessibilityCandidate.Kind.TEXT || candidate.editable ||
                !HoldMediaRegion.isImageFilename(candidate.text) || !enabled(settings, candidate.sourcePackage)
            ) return null

            // Never extend a filename row to include the message, neighbouring pixels or full page.
            val b = candidate.bounds
            val short = minOf(b.width(), b.height())
            val long = maxOf(b.width(), b.height())
            if (!complete) return FilenameScan(null, HoldLog.Step.FILE_TREE)
            val screen = Rect(0, 0, width, height)
            if (!b.isLocalTo(screen)) return FilenameScan(null, HoldLog.Step.FILE_SHAPE)

            val selected = nodes.indexOfFirst { it.traversalOrder == candidate.traversalOrder }
            val row = attachmentRow(candidate, selected, nodes, screen)?.bounds
            if (row != null) return FilenameScan(
                null, HoldLog.Step.FILE_ATTACHMENT, allowPortal = true,
                portalBounds = row.takeUnless { it == b }?.let { Rect(it) },
            )

            val inside = nodes.filter { it.visible && Rect.intersects(b, it.bounds) }
            if (HoldMediaRegion.hitsPlayer(inside)) return FilenameScan(null, HoldLog.Step.FILE_PROTECTED)
            for (node in inside) {
                if (node.password || node.editable || node.packageName != candidate.sourcePackage ||
                    HoldMediaRegion.isExcludedControl(node)
                ) return FilenameScan(null, HoldLog.Step.FILE_PROTECTED)
                // Other leaves may belong to an adjacent message, even in the same app.
                val other = node.text?.takeUnless { it.isBlank() } ?: node.contentDescription
                if (node.leaf && (node.bounds != b || other?.trim() != candidate.text?.trim())) {
                    return FilenameScan(null, HoldLog.Step.FILE_AMBIGUOUS)
                }
            }
            // Text deduplication can keep a parent before a leaf with the exact same name
            // and bounds. Only accept the single direct child in this preorder subtree.
            if (!candidate.leaf) {
                val child = nodes.getOrNull(selected + 1)
                if (selected < 0 || child == null || !child.visible || !child.leaf ||
                    child.depth != candidate.depth + 1 || child.windowLayer != nodes[selected].windowLayer ||
                    child.bounds != b || inside.singleOrNull { it.leaf } !== child ||
                    (nodes.getOrNull(selected + 2)?.depth ?: 0) > candidate.depth
                ) return FilenameScan(null, HoldLog.Step.FILE_AMBIGUOUS)
            }
            if (short < 72f * density || long > short * 3) {
                return FilenameScan(null, HoldLog.Step.FILE_SHAPE, allowPortal = true)
            }
            return FilenameScan(Rect(b))
        }

        // Run after media and player selection. A passive file icon can otherwise
        // become an image candidate and send the icon itself to the screenshotter.
        fun forIcon(
            candidate: AccessibilityCandidate,
            nodes: List<AccessibilityNodeSnapshot>,
            width: Int,
            height: Int,
            density: Float,
            settings: DragShareSettings,
            complete: Boolean,
        ): AccessibilityCandidateSelector.Selection? {
            if (candidate.kind != AccessibilityCandidate.Kind.IMAGE_REGION || !candidate.strongImage ||
                !candidate.leaf || candidate.depth == 0
            ) return null
            val selected = nodes.indexOfFirst { it.traversalOrder == candidate.traversalOrder }
            val icon = nodes.getOrNull(selected) ?: return null
            if (!icon.isImageRole() || icon.clickable || icon.longClickable ||
                maxOf(icon.bounds.width(), icon.bounds.height()) >= 72f * density
            ) return null
            val row = attachmentRow(candidate, selected, nodes, Rect(0, 0, width, height)) ?: return null
            // Neither the icon nor the sibling label is a valid callback boundary.
            // Keep the icon outside the portal's 10 dp tolerance on at least one edge.
            if (!complete || row.bounds.width() - icon.bounds.width() <= 20f * density) {
                return AccessibilityCandidateSelector.Selection(null)
            }
            val scan = if (enabled(settings, row.sourcePackage)) {
                FilenameScan(null, HoldLog.Step.FILE_ATTACHMENT, allowPortal = true)
            } else null
            return AccessibilityCandidateSelector.Selection(row, fileScan = scan)
        }

        private fun AccessibilityNodeSnapshot.isImageRole() =
            className == "android.widget.ImageView" || className == "android.widget.Image"

        private fun Rect.isLocalTo(screen: Rect) = !isEmpty && screen.contains(this) &&
            width().toLong() * height() < screen.width().toLong() * screen.height() * 0.8

        // A button can be the attachment itself. An unrelated button over a filename
        // must still block it, so verify the preorder subtree, not just containment.
        private fun attachmentRow(
            candidate: AccessibilityCandidate, selected: Int, nodes: List<AccessibilityNodeSnapshot>, screen: Rect,
        ): AccessibilityCandidate? {
            val item = nodes.getOrNull(selected) ?: return null
            fun AccessibilityNodeSnapshot.isButton() =
                className == "android.widget.Button" || className == "android.widget.ImageButton"

            val index = if (item.leaf && !item.isButton()) {
                (selected - 1 downTo 0).firstOrNull { nodes[it].depth < item.depth } ?: return null
            } else selected
            val row = nodes[index]
            if (!row.visible || !row.bounds.isLocalTo(screen) || !row.bounds.contains(candidate.bounds) ||
                (!row.isButton() && HoldMediaRegion.isExcludedControl(row))
            ) return null
            val children = nodes.asSequence().drop(index + 1).takeWhile { it.depth > row.depth }.take(3).toList()
            if (children.size > 2 || row.leaf != children.isEmpty() || (item !== row && item !in children)) return null
            fun AccessibilityNodeSnapshot.label() = text?.takeUnless { it.isBlank() } ?: contentDescription
            val fromIcon = candidate.kind == AccessibilityCandidate.Kind.IMAGE_REGION
            val value = if (fromIcon) {
                row.label()?.takeUnless { it.isBlank() } ?: children.singleOrNull { it !== item }?.label()
            } else candidate.text
            val name = value?.trim() ?: return null
            if (!HoldMediaRegion.isImageFilename(name)) return null
            fun AccessibilityNodeSnapshot.onlyFilename() =
                (text.isNullOrBlank() || text.trim() == name) &&
                    (contentDescription.isNullOrBlank() || contentDescription.trim() == name)
            if (!row.onlyFilename() || item.bounds != candidate.bounds ||
                (!fromIcon && item.label()?.trim() != name)
            ) return null

            var icon: Rect? = null
            var label: Rect? = null
            for (child in children) {
                val b = child.bounds
                if (!child.visible || !child.leaf || child.depth != row.depth + 1 ||
                    child.clickable || child.longClickable || b.isEmpty || !row.bounds.contains(b)
                ) return null
                if (child.isImageRole()) {
                    if (icon != null || !child.text.isNullOrBlank() || !child.contentDescription.isNullOrBlank() ||
                        b.width() > minOf(row.bounds.height(), row.bounds.width() / 2)
                    ) return null
                    icon = b
                } else {
                    if (label != null || !child.onlyFilename() ||
                        (child.text.isNullOrBlank() && child.contentDescription.isNullOrBlank())
                    ) return null
                    label = b
                }
            }
            if (!row.isButton() && (icon == null || row.isImageRole() ||
                    (row.label().isNullOrBlank() && !row.clickable && !row.longClickable))
            ) return null
            if (icon != null && label != null && Rect.intersects(icon, label)) return null

            // Check the entire proposed row, including the space outside the text.
            val allowed = children.toMutableSet()
            allowed.add(row)
            var depth = row.depth
            for (i in index - 1 downTo 0) {
                if (depth == 0) break
                val parent = nodes[i]
                if (parent.depth >= depth) continue
                depth = parent.depth
                if (!parent.leaf && parent.bounds.contains(row.bounds)) allowed.add(parent)
            }
            val inside = nodes.filter { it.visible && Rect.intersects(row.bounds, it.bounds) }
            if (HoldMediaRegion.hitsPlayer(inside) || inside.any {
                    it !in allowed || it.password || it.editable || it.packageName != candidate.sourcePackage ||
                        it.windowLayer != item.windowLayer || (it !== row && HoldMediaRegion.isExcludedControl(it))
                }
            ) return null
            return AccessibilityCandidate(AccessibilityCandidate.Kind.TEXT, row, value, false)
        }
    }
}
