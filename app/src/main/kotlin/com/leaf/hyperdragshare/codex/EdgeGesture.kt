package com.leaf.hyperdragshare.codex

import kotlin.math.abs

internal object EdgeGesture {
    const val DWELL_MS = 90L

    /** Return the actual edge reached. A long press in the band alone is never sufficient. */
    fun side(
        settings: DragShareSettings,
        density: Float,
        width: Int,
        height: Int,
        topInset: Int,
        bottomInset: Int,
        startX: Float,
        startY: Float,
        x: Float,
        y: Float,
    ): Int? {
        if (width <= 0 || height <= 0 || !density.isFinite() || density <= 0f ||
            x !in 0f..width.toFloat() || y !in 0f..height.toFloat() ||
            !startX.isFinite() || !startY.isFinite()
        ) return null
        val position = when {
            settings.uiStyle == DragShareSettings.STYLE_PORTAL ->
                DragShareSettings.SIMPLE_MENU_POSITION_BOTTOM
            settings.uiStyle == DragShareSettings.STYLE_CIRCLE ||
                settings.simpleMenuPosition == DragShareSettings.SIMPLE_MENU_POSITION_NEAR_HAND ->
                if (x < width / 2f) DragShareSettings.SIMPLE_MENU_POSITION_LEFT
                else DragShareSettings.SIMPLE_MENU_POSITION_RIGHT
            else -> settings.simpleMenuPosition
        }
        val gap = when (position) {
            DragShareSettings.SIMPLE_MENU_POSITION_TOP -> y - topInset
            DragShareSettings.SIMPLE_MENU_POSITION_LEFT -> x
            DragShareSettings.SIMPLE_MENU_POSITION_RIGHT -> width - x
            else -> height - bottomInset - y
        }
        val band = minOf(44f * density, width / 4f, height / 4f)
        // The band begins inside the app content, not inside the status or navigation bar.
        if (gap !in 0f..band) return null
        val horizontal = position == DragShareSettings.SIMPLE_MENU_POSITION_LEFT ||
            position == DragShareSettings.SIMPLE_MENU_POSITION_RIGHT
        val along = if (horizontal) abs(y - startY) else abs(x - startX)
        val toward = if (horizontal) abs(x - startX) else abs(y - startY)
        // Allow diagonal pulls but reject scrolling almost parallel to the edge.
        if (along > 2f * toward) return null
        return position.takeIf {
            GestureMath.hasMovedTowardMenu(position, startX, startY, x, y, 16f * density)
        }
    }

    fun inCenter(x: Float, y: Float, width: Int, height: Int): Boolean =
        x in width * 0.32f..width * 0.68f && y in height * 0.32f..height * 0.68f
}
