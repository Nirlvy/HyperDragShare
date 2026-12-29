package com.leaf.hyperdragshare.codex

import android.graphics.Rect

/** Only a bounded text-like leaf under the finger can participate in automatic OCR. */
internal object QuickDragRegion {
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
        val selected = HoldMediaRegion.select(selection, nodes, x, y, width, height, density, settings)
        if (!settings.imageSharingEnabled || (selected != null && !selected.isImage())) return selected

        fun isLine(b: Rect): Boolean =
            b.left >= 0 && b.top >= 0 && b.right <= width && b.bottom <= height &&
                b.width() >= 72f * density && b.height() >= 14f * density &&
                b.height() <= minOf(220f * density, height / 3f) && b.width() >= b.height() * 1.5f

        // Some apps expose a long-clickable custom leaf without text or an image role.
        // Never infer a rectangular crop from the touch alone.
        val item = selected?.candidate?.takeIf { candidate ->
            !candidate.sourcePackage.isNullOrBlank() &&
                (candidate.strongImage || (candidate.leaf && isLine(candidate.bounds)))
        } ?: nodes.asSequence().filter { n ->
            n.visible && n.leaf && n.longClickable && !n.editable && !n.password &&
                !n.packageName.isNullOrBlank() && n.text.isNullOrBlank() && n.contentDescription.isNullOrBlank() &&
                n.bounds.contains(x.toInt(), y.toInt()) && isLine(n.bounds) &&
                n.className.orEmpty().let { it.endsWith("Layout") || it.endsWith("ViewGroup") }
        }.minByOrNull { it.bounds.width().toLong() * it.bounds.height() }?.let {
            AccessibilityCandidate(AccessibilityCandidate.Kind.IMAGE_REGION, it, null, false)
        } ?: return null
        val region = item.bounds
        if (nodes.any { n ->
                n.visible && (n.password || n.editable || n.className.orEmpty().endsWith("EditText")) &&
                    Rect.intersects(n.bounds, region)
            }
        ) return AccessibilityCandidateSelector.Selection(null)
        // Wide chat pictures can fit the same crop bounds as a text line. Keep
        // the image (and its scanner) unless the crop is short or very narrow.
        val lineShape = region.height() < 72f * density || region.width() > region.height() * 3
        val tryOcr = !item.strongImage && item.leaf && isLine(region) && lineShape && settings.textSharingEnabled &&
            AppRule.resolve(settings, item.sourcePackage) == AppRule.INHERIT &&
            settings.isTargetVisible(DropTools.OCR)
        return AccessibilityCandidateSelector.Selection(item, tryOcr)
    }
}
