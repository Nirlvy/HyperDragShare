package com.leaf.hyperdragshare.codex

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

/** Exercise settings controls on the scan sheet test's native Compose frame clock. */
internal fun verifyHoldLogPreferences() {
    RuntimeEnvironment.setFontScale(1.5f)
    val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    try {
        val activity = host.get()
        HoldLog.configure(activity, true)
        repeat(14) { HoldLog.record(HoldLog.Step.INPUT_RETRY) }
        val theme = ThemeController(ColorSchemeMode.Light)
        var exports = 0
        activity.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                MiuixTheme(controller = theme) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        // Robolectric's native API 33/34 renderer rejects the Miuix card's
                        // AGSL layout(color). Check the actual controls in the same column.
                        if (Build.VERSION.SDK_INT >= 35) {
                            Card { HoldLogPreferences { exports++ } }
                        } else {
                            HoldLogPreferences { exports++ }
                        }
                    }
                }
            }
        }
        fun advance() = repeat(24) {
            Snapshot.sendApplyNotifications()
            shadowMainLooper().idleFor(16, TimeUnit.MILLISECONDS)
        }
        advance()
        val root = activity.window.decorView.allViews.filterIsInstance<RootForTest>().first()
        fun nodes() = root.semanticsOwner.rootSemanticsNode.descendants()
        fun label(node: SemanticsNode) =
            node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
        fun button(title: String) = nodes().singleOrNull {
            label(it).contains(title) && it.config.getOrNull(SemanticsActions.OnClick) != null
        } ?: error("Missing action $title: " + nodes().map(::label))
        fun tap(title: String) {
            val node = button(title)
            val bounds = node.boundsInRoot
            assertTrue("inaccessible $title $bounds", bounds.width > 0 && bounds.height > 0 &&
                bounds.left >= 0 && bounds.right <= 320 && bounds.top >= 0 && bounds.bottom <= 680)
            assertTrue(node.config[SemanticsActions.OnClick].action?.invoke() == true)
            advance()
        }
        val top = button("导出排查记录").boundsInRoot.top
        tap("查看最近记录")
        assertEquals(top, button("导出排查记录").boundsInRoot.top, 1f)
        assertTrue(nodes().any { label(it).lines().size == 12 })
        tap("导出排查记录")
        assertEquals(1, exports)
        tap("清空排查记录")
        assertTrue(HoldLog.entries.value.isEmpty())
        assertTrue(nodes().any { label(it).contains("暂无记录") })
        tap("收起排查记录")
        assertFalse(nodes().any { label(it).contains("暂无记录") })

        val settings = mutableStateOf(DragShareSettings.defaults())
        activity.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                MiuixTheme(controller = theme) {
                    Column(Modifier.padding(horizontal = 12.dp)) {
                        HoldDurationPreference(settings.value) {
                            it.saveLocal(activity)
                            settings.value = it
                        }
                    }
                }
            }
        }
        advance()
        fun slider() = nodes().single { it.config.getOrNull(SemanticsActions.SetProgress) != null }
        val info = slider().config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(0.5f..3f, info.range)
        assertEquals(24, info.steps)
        assertEquals("2 秒", slider().config[SemanticsProperties.StateDescription])
        val bounds = slider().boundsInRoot
        assertTrue("inaccessible duration $bounds", bounds.width > 0 && bounds.height > 0 &&
            bounds.left >= 0 && bounds.right <= 320 && bounds.top >= 0 && bounds.bottom <= 680)
        for ((seconds, ms) in listOf(0.5f to 500L, 0.6f to 600L, 1.74f to 1700L, 3f to 3000L)) {
            assertTrue(slider().config[SemanticsActions.SetProgress].action?.invoke(seconds) == true)
            advance()
            assertEquals(ms, DragShareSettings.readLocal(activity).holdDurationMs)
            assertEquals(HoldDuration.label(ms), slider().config[SemanticsProperties.StateDescription])
        }
    } finally {
        HoldLog.configure(host.get(), false)
        host.pause().stop().destroy()
    }
}

private fun SemanticsNode.descendants(): List<SemanticsNode> =
    listOf(this) + children.flatMap { it.descendants() }
