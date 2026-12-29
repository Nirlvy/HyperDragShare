package com.leaf.hyperdragshare.codex

import android.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActionIconTest {
    @Test
    fun nativeDragTargetsMatchTheModernHighlightAndKeepLabelsLegible() {
        for ((mode, scheme) in listOf(
            DragShareSettings.COLOR_LIGHT to lightColorScheme(),
            DragShareSettings.COLOR_DARK to darkColorScheme(),
        )) {
            val palette = OverlayColors.forMode(mode)
            assertEquals(scheme.primary.toArgb(), palette.accent)
            assertEquals(scheme.surfaceContainer.toArgb(), palette.menuBackground)
            val idle = palette.itemBackground(selected = false, density = 2f)
            val selected = palette.itemBackground(selected = true, density = 2f)
            assertEquals(Color.TRANSPARENT, idle.color?.defaultColor)
            assertEquals(32f, selected.cornerRadius, 0.01f)
            val highlight = requireNotNull(selected.color).defaultColor
            assertEquals(scheme.targetHighlight.toArgb(), highlight)
            for (backdrop in listOf(Color.WHITE, Color.BLACK)) {
                val panel = ColorUtils.compositeColors(palette.floatingPanel, backdrop)
                val fill = ColorUtils.compositeColors(highlight, panel)
                assertTrue(ColorUtils.calculateContrast(palette.primaryText, fill) >= 4.5)
            }
        }
    }

    @Test
    fun segmentationFallbackShowsWordBreaksEvenWithoutModuleResources() {
        val blue = ShareTargetRepository.BUILT_IN_ACTION_TILE_COLOR
        val tile = TextSegmentationTargetIconDrawable(null, blue).toBitmap(80, 80)
        assertEquals(0, Color.alpha(tile.getPixel(0, 0)))
        assertEquals(Color.WHITE, tile.getPixel(28, 26))
        assertEquals(blue, tile.getPixel(40, 26))
        assertEquals(Color.WHITE, tile.getPixel(50, 26))
        assertEquals(blue, tile.getPixel(48, 40))
        assertEquals(blue, tile.getPixel(34, 54))
        tile.recycle()
    }

    @Test
    fun everyVectorDrawsADistinctGlyphInsideATransparentCornerTile() {
        val icons = mutableSetOf<Int>()
        val app = RuntimeEnvironment.getApplication()
        for (icon in ActionIcon.entries) {
            val bitmap = icon.drawable(app).bitmap
            assertEquals(48, bitmap.width)
            assertEquals(48, bitmap.height)
            val pixels = IntArray(48 * 48)
            bitmap.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            assertEquals(icon.name, 0, Color.alpha(pixels[0]))
            val strokes = pixels.map { Color.red(it) > 212 && Color.green(it) > 212 && Color.blue(it) > 212 }
            assertTrue(icon.name, strokes.count { it } in 36..900)
            assertFalse(icon.name, strokes.indices.any { i ->
                strokes[i] && (i % 48 !in 2..45 || i / 48 !in 2..45)
            })
            assertTrue(icon.name, icons.add(strokes.hashCode()))
            bitmap.recycle()
        }
        assertEquals(SuggestedAction.Kind.entries.size, SuggestedAction.Kind.entries.map { it.icon }.distinct().size)
    }
}
