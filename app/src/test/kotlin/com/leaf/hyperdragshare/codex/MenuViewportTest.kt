package com.leaf.hyperdragshare.codex

import android.content.ComponentName
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class MenuViewportTest {
    private val context = RuntimeEnvironment.getApplication()
    private val apps = (1..10).map { ShareTarget(ComponentName("app.$it", "Share"), "App $it", null) }

    @Test
    fun moreIsReachableBeforeScrollingAndAllPinsSurviveAtAnySize() {
        for (style in listOf(DragShareSettings.STYLE_MODERN, DragShareSettings.STYLE_SIMPLE,
            DragShareSettings.STYLE_PORTAL, DragShareSettings.STYLE_CIRCLE)) {
            for (density in listOf(1f, 2.625f)) for (font in listOf(1f, 2f)) {
                for (vertical in listOf(false, true)) for (n in listOf(0, 6)) {
                    val pins = apps.take(n).reversed().map { it.key()!! }
                    val settings = DragShareSettings.fromBundle(Bundle().apply {
                        putInt("ui_style", style)
                        putString("pinned_image", pins.joinToString("\n"))
                    })
                    val width = if (style == DragShareSettings.STYLE_MODERN) 296 else 320
                    fun px(value: Int) = (value * density).roundToInt()
                    val size = MenuViewport.measure(settings, px(width), px(264), vertical, density, font)
                    val targets = ShareTargetRepository.applySettings(null, apps, settings, true) +
                        DropTools.visible(context, settings, true)
                    val menu = QuickMenu.arrange(null, targets, settings, true, emptyList(), size.slots)
                    assertTrue(menu.indexOfFirst { it.key() == QuickMenu.MORE } in 0 until size.slots)
                    assertTrue("style=$style scale=$font vertical=$vertical",
                        menu.take(size.slots).any { !it.isBuiltIn() })
                    assertEquals(1, menu.count { it.key() == DropTools.RECOGNIZE })
                    assertTrue(menu.none { it.key() == DropTools.SHELF })
                    if (n > 0) assertEquals(pins, menu.filterNot { it.isBuiltIn() }.map { it.key() })
                    if (style == DragShareSettings.STYLE_CIRCLE) {
                        assertEquals(5, size.slots)
                        continue
                    }
                    val portal = style == DragShareSettings.STYLE_PORTAL
                    val padding = 2 * px(if (portal) 10 else if (settings.isModernStyle()) 6 else 4)
                    if (vertical && !portal) {
                        assertTrue(size.compactSide)
                        assertTrue(size.rowHeightDp >= 48)
                        assertTrue(size.slots * px(size.rowHeightDp) + padding <= px(264))
                    } else {
                        val item = size.itemWidth(menu.size)
                        assertTrue(item >= px(48))
                        assertTrue(item * minOf(size.slots, menu.size) + padding <= px(width))
                    }
                }
            }
        }
    }

    @Test
    fun normalPhoneAndTabletMenusUseFreeSpaceWithoutGrowingPastFourApps() {
        val settings = DragShareSettings.defaults()
        for (width in listOf(320, 360, 412, 600, 960)) {
            val viewport = MenuViewport.measure(settings, width - 24, 96, false, 1f, 1f)
            val targets = ShareTargetRepository.applySettings(null, apps, settings, false) +
                DropTools.visible(context, settings, false)
            val menu = QuickMenu.arrange(null, targets, settings, false, emptyList(), viewport.slots)
            assertEquals(QuickMenu.MORE, menu.last().key())
            assertTrue(menu.size <= viewport.slots)
            assertEquals(minOf(4, viewport.slots - 3), menu.count { !it.isBuiltIn() })
            assertEquals(listOf("复制", "分词"), menu.take(2).map { it.dragLabel(true) })
        }
    }

    @Test
    fun tallSideMenuAndShortLandscapeMenuUseTheSameOrder() {
        val settings = DragShareSettings.defaults()
        val tall = MenuViewport.measure(settings, 112, 680, true, 1f, 1f)
        val short = MenuViewport.measure(settings, 112, 264, true, 1f, 2f)
        assertFalse(tall.compactSide)
        assertTrue(short.compactSide)
        assertEquals(84, tall.rowHeightDp)
        val ordered = ShareTargetRepository.applySettings(null, apps, settings, true) +
            DropTools.visible(context, settings, true)
        fun menu(space: MenuViewport) = QuickMenu.arrange(null, ordered, settings, true, emptyList(), space.slots)
        assertEquals(menu(tall).take(4).map { it.key() }, menu(short).take(4).map { it.key() })
        assertEquals(listOf("复制", "保存", "识图", "App 1", "更多"), menu(short).map { it.dragLabel(true, true) })
    }

    @Test
    fun expandedMenuKeepsAllTargetsAndOriginalSizing() {
        val settings = DragShareSettings.fromBundle(Bundle().apply { putBoolean("compact_menu", false) })
        val space = MenuViewport.measure(settings, 296, 96, false, 1f, 2f)
        val all = apps + DropTools.visible(context, settings, true)
        val menu = QuickMenu.arrange(null, all, settings, true, emptyList(), space.slots)
        assertEquals(76, space.itemWidth(menu.size))
        assertEquals(all.toSet(), menu.toSet())
        assertFalse(menu.any { it.key() == QuickMenu.MORE })
    }
}
