package com.leaf.hyperdragshare.codex

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.allViews
import org.junit.Assert.*
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import java.util.concurrent.TimeUnit

/** Simulated dialog only. Exercise the actual word controls, including pointer arbitration. */
internal fun verifyWordSheet(scale: Float, dark: Boolean) {
    RuntimeEnvironment.setFontScale(scale)
    val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    try {
        val link = "看https://x.cn"
        val input = "今天 明天 " + link + "\n" + "春夏秋冬\n".repeat(30)
        val selection = WordSelection(input, intArrayOf(0, 1, 3, 4, 6, 6 + link.lastIndex, -1))
        val sent = mutableListOf<Pair<WordAction, String>>()
        val suggested = mutableListOf<Pair<SuggestedAction?, String>>()
        var closed = false
        host.get().setContent {
            TestToolTheme(dark) {
                WordSheet(selection, false, { action, data -> sent.add(action to data) }, { closed = true },
                    { target, data -> suggested.add(target.suggestion to data) })
            }
        }
        fun advance(frames: Int = 12) = repeat(frames) {
            Snapshot.sendApplyNotifications()
            shadowMainLooper().idleFor(16, TimeUnit.MILLISECONDS)
            ShadowDialog.getLatestDialog()?.window?.decorView?.allViews
                ?.filterIsInstance<RootForTest>()?.forEach { it.measureAndLayoutForTest() }
        }
        advance(48)
        val window = requireNotNull(ShadowDialog.getLatestDialog().window).decorView
        val root = window.allViews.filterIsInstance<RootForTest>().first()
        assertEquals(scale, root.density.fontScale, 0.01f)
        fun SemanticsNode.descendants(): List<SemanticsNode> = listOf(this) + children.flatMap { it.descendants() }
        fun nodes() = root.semanticsOwner.rootSemanticsNode.descendants()
        fun findButton(label: String): SemanticsNode? = nodes().singleOrNull {
                it.config.getOrNull(SemanticsActions.OnClick) != null &&
                    (it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true ||
                        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true)
        }
        fun button(label: String): SemanticsNode {
            val node = findButton(label) ?: error("Missing button $label at $scale, " +
                nodes().mapNotNull { it.config.getOrNull(SemanticsProperties.Text) })
            val b = node.boundsInRoot
            assertTrue("$label has bounds $b in ${window.width}x${window.height}",
                b.left >= 0 && b.top >= 0 && b.right <= window.width && b.bottom <= window.height &&
                    b.width >= 47 && b.height >= 47)
            return node
        }
        // The real local rule and package lookup run off the simulated Compose frame clock.
        fun awaitLink() {
            repeat(120) {
                advance(3)
                if (findButton("提取链接")?.config?.contains(SemanticsProperties.Disabled) == false) return
                Thread.yield()
            }
            assertFalse(button("提取链接").config.contains(SemanticsProperties.Disabled))
        }
        fun press(label: String) {
            assertTrue(button(label).config[SemanticsActions.OnClick].action?.invoke() == true)
            advance()
        }
        fun checkDisabled() {
            for (name in listOf("复制", "分享", "搜索", "查词")) {
                assertTrue(name, button(name).config.contains(SemanticsProperties.Disabled))
            }
        }
        checkDisabled()
        assertTrue(sent.isEmpty())
        val a = button("今天").boundsInRoot.center
        val b = button("明天").boundsInRoot.center
        assertEquals(a.y, b.y, 1f)
        fun swipe(dx: Float, dy: Float, origin: Offset = a, cancel: Boolean = false, during: () -> Unit = {}) {
            val start = SystemClock.uptimeMillis()
            for (i in 0..6) {
                val action = when (i) {
                    0 -> MotionEvent.ACTION_DOWN
                    6 -> if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
                    else -> MotionEvent.ACTION_MOVE
                }
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    origin.x + dx * i / 6, origin.y + dy * i / 6, 0)
                try {
                    (root as View).dispatchTouchEvent(event)
                } finally {
                    event.recycle()
                }
                advance(2)
                if (i == 4) during()
            }
            advance()
        }
        swipe(b.x - a.x, 0f)
        press("分享")
        assertEquals(WordAction.SHARE to "今天 明天", sent.single())
        press("明天")
        press("查词")
        assertEquals(WordAction.DICTIONARY to "今天", sent.last())
        press("拆字")
        press("搜索")
        assertEquals(WordAction.SEARCH to "今天", sent.last())
        press("今")
        press("复制")
        assertEquals(WordAction.COPY to "天", sent.last())
        press("全选")
        press("复制")
        assertEquals(WordAction.COPY to input, sent.last())
        press("清空")
        checkDisabled()
        assertTrue(suggested.isEmpty())
        if (window.height > window.width) {
            press(link)
            awaitLink()
            assertTrue(suggested.isEmpty())
            press("提取链接")
            assertEquals(SuggestedAction(SuggestedAction.Kind.COPY_LINK, "https://x.cn") to link, suggested.single())
            val beforeSweep = button("提取链接").boundsInRoot
            val firstChar = button("今").boundsInRoot.center
            swipe(button("天").boundsInRoot.center.x - firstChar.x, 0f, firstChar, cancel = true) {
                val frozen = button("提取链接")
                assertEquals(beforeSweep, frozen.boundsInRoot)
                assertTrue(frozen.config.contains(SemanticsProperties.Disabled))
            }
            awaitLink()
            assertFalse(button("提取链接").config.contains(SemanticsProperties.Disabled))
            assertEquals(1, suggested.size)
            press("提取链接")
            assertEquals("今天" + link, suggested.last().second)
            press("全选")
            press("清空")
            checkDisabled()
            assertFalse(root.semanticsOwner.rootSemanticsNode.descendants().any { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "提取链接" } == true
            })
        }
        fun scrollPosition() = root.semanticsOwner.rootSemanticsNode.descendants()
            .mapNotNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) }
            .first { it.maxValue() > 0 }.value()
        val before = scrollPosition()
        swipe(if (dark) 0f else 94f, -90f)
        assertTrue("Long text must scroll", scrollPosition() > before)
        checkDisabled()
        assertEquals(5, sent.size)
        assertFalse(closed)
        press("关闭")
        assertTrue(closed)
    } finally {
        host.pause().stop().destroy()
    }
}
