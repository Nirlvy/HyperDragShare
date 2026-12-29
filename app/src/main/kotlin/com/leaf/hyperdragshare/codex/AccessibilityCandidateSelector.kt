package com.leaf.hyperdragshare.codex

/** Applies the documented editable/text/image selection priority at a point. */
internal object AccessibilityCandidateSelector {
    /** An editable field also shields its text children and the image behind it. */
    fun isProtectedControl(
        nodes: List<AccessibilityNodeSnapshot>,
        x: Float,
        y: Float,
        skipControls: Boolean,
    ): Boolean = nodes.any { node ->
        val bounds = node.bounds
        val name = node.className.orEmpty()
        val control = node.editable || name.endsWith("EditText") || name.endsWith("SeekBar") ||
            name.endsWith("Slider") || name.endsWith("RatingBar")
        node.visible && (node.password || (skipControls && control)) &&
            x >= bounds.left && x < bounds.right && y >= bounds.top && y < bounds.bottom
    }

    fun select(buckets: AccessibilityNodeClassifier.Buckets?, x: Float, y: Float): Selection? {
        if (buckets == null) {
            return null
        }
        var hit = firstContaining(buckets.webEditable, x, y)
        if (hit != null) return Selection(hit)
        hit = firstContaining(buckets.nativeEditable, x, y)
        if (hit != null) return Selection(hit)
        hit = firstContaining(buckets.nativeText, x, y)
        if (hit != null) return Selection(hit)

        val webText = firstContaining(buckets.webText, x, y)
        val webImage = firstContaining(buckets.webNonText, x, y)
        if (webText != null && webImage != null) {
            return Selection(if (webImage.isInside(webText)) webImage else webText)
        }
        if (webText != null) return Selection(webText)
        if (webImage != null) return Selection(webImage)

        hit = firstContaining(buckets.nativeNonText, x, y)
        return if (hit == null) null else Selection(hit)
    }

    private fun firstContaining(
        candidates: List<AccessibilityCandidate>?,
        x: Float,
        y: Float,
    ): AccessibilityCandidate? {
        if (candidates == null) {
            return null
        }
        for (candidate in candidates) {
            if (candidate.contains(x, y)) {
                return candidate
            }
        }
        return null
    }

    class Selection(
        val candidate: AccessibilityCandidate?,
        val tryOcr: Boolean = false,
        val videoBlocked: Boolean = false,
        val fileScan: FilenameScan? = null,
    ) {
        fun isImage(): Boolean =
            candidate != null && candidate.kind == AccessibilityCandidate.Kind.IMAGE_REGION
    }
}
