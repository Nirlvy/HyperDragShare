package com.leaf.hyperdragshare.codex

import android.graphics.drawable.GradientDrawable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import kotlin.math.roundToInt

internal const val TARGET_CORNER_DP = 16
internal val Colors.targetHighlight: Color get() = primary.copy(alpha = 0.16f)
internal val Colors.targetOutline: Color get() = primary.copy(alpha = 0.65f)

/** Resolve Miuix roles once per mode for the View-based drag windows. */
internal class OverlayColors private constructor(colors: Colors, val dark: Boolean) {
    val previewBackground = colors.surfaceContainer.copy(alpha = 0.97f).toArgb()
    val menuBackground = colors.surfaceContainer.toArgb()
    val floatingPanel = colors.surfaceContainer.copy(alpha = 0.90f).toArgb()
    val panelOutline = colors.onSurfaceContainer.copy(alpha = 0.10f).toArgb()
    val primaryText = colors.onSurfaceContainer.toArgb()
    val secondaryText = colors.onSurfaceVariantSummary.toArgb()
    val accent = colors.primary.toArgb()
    private val selectedFill = colors.targetHighlight.toArgb()
    private val selectedStroke = colors.targetOutline.toArgb()

    fun itemBackground(selected: Boolean, density: Float) = GradientDrawable().apply {
        cornerRadius = TARGET_CORNER_DP * density
        if (selected) {
            setColor(selectedFill)
            setStroke(density.roundToInt().coerceAtLeast(1), selectedStroke)
        } else {
            setColor(android.graphics.Color.TRANSPARENT)
        }
    }

    companion object {
        private val light by lazy { OverlayColors(lightColorScheme(), dark = false) }
        private val night by lazy { OverlayColors(darkColorScheme(), dark = true) }

        fun forMode(mode: Int) = if (mode == DragShareSettings.COLOR_DARK) night else light
    }
}
