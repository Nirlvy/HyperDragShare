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
            if (b.isEmpty || !Rect(0, 0, width, height).contains(b) ||
                b.width().toLong() * b.height() >= width.toLong() * height * 0.8
            ) return FilenameScan(null, HoldLog.Step.FILE_SHAPE)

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
                val parent = nodes.indexOfFirst { it.traversalOrder == candidate.traversalOrder }
                val child = nodes.getOrNull(parent + 1)
                if (parent < 0 || child == null || !child.visible || !child.leaf ||
                    child.depth != candidate.depth + 1 || child.windowLayer != nodes[parent].windowLayer ||
                    child.bounds != b || inside.singleOrNull { it.leaf } !== child ||
                    (nodes.getOrNull(parent + 2)?.depth ?: 0) > candidate.depth
                ) return FilenameScan(null, HoldLog.Step.FILE_AMBIGUOUS)
            }
            if (short < 72f * density || long > short * 3) {
                return FilenameScan(null, HoldLog.Step.FILE_SHAPE, allowPortal = true)
            }
            return FilenameScan(Rect(b))
        }
    }
}
