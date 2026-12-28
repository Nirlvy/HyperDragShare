package com.leaf.hyperdragshare.codex

import android.graphics.Color
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ActionIconTest {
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
