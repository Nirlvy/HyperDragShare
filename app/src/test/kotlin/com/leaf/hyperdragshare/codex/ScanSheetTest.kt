package com.leaf.hyperdragshare.codex

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.core.view.allViews
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import top.yukonga.miuix.kmp.squircle.LocalSquircleEnabled
import java.time.Duration
import java.util.concurrent.TimeUnit

// The older native Skia bundled with Robolectric 33/34 rejects AGSL layout(color).
// Use Miuix's built-in rounded-corner fallback only for those test renderers.
@Composable
internal fun TestToolTheme(dark: Boolean, content: @Composable () -> Unit) {
    ToolTheme(dark) {
        if (android.os.Build.VERSION.SDK_INT >= 35) content()
        else CompositionLocalProvider(LocalSquircleEnabled provides false) { content() }
    }
}

/** Exercise the actual sheet in a synthetic in-memory window, without screen capture. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35], qualifiers = "w320dp-h680dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScanSheetTest {
    @Test
    fun lateResultsKeepTheVisibleSelectionAndTheSheetAtHalfHeight() {
        // Simulate vsync explicitly. An unbounded progress indicator would otherwise
        // keep scheduling the next Compose frame while the main looper is draining.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        RuntimeEnvironment.setFontScale(2f)
        // Exercise successive openings on the same display and frame clock.
        verifySheet(ScanMode.QR)
        verifySheet(ScanMode.OCR)
        // Keep one native Compose frame clock per Android runtime across these windows.
        verifyHoldLogPreferences()
        verifyShelfDrop()
        verifyWordSheet(scale = 2f, dark = true)
        verifyWordSheet(scale = 1f, dark = false)
        RuntimeEnvironment.setQualifiers("w680dp-h320dp-land-mdpi")
        verifyWordSheet(scale = 2f, dark = true)
    }

    private fun verifySheet(first: ScanMode) {
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = host.get()
            val second = ScanMode.entries.single { it != first }
            val text = mapOf(ScanMode.QR to "https://example.org/", ScanMode.OCR to "识别到的正文".repeat(200))
            val results = mutableStateMapOf<ScanMode, ScanResult>(
                first to ScanResult.Ready(text.getValue(first)),
                second to ScanResult.Working,
            )
            var height = 0
            var events = 0
            val prefs = DragShareSettings.defaults()
            val segmented = mutableListOf<String>()
            activity.setContent {
                CompositionLocalProvider(LocalDensity provides Density(1f, 2f)) {
                    TestToolTheme(dark = first == ScanMode.OCR) {
                        ScanSheet(
                            results = results,
                            prefs = prefs,
                            onRetry = { events++ },
                            onEdit = { _, _ -> events++ },
                            onCopy = { events++ },
                            onShare = { events++ },
                            onSegment = { segmented.add(it) },
                            onAction = { _, _ -> events++ },
                            onBack = { events++ },
                            modifier = Modifier.onGloballyPositioned { height = it.size.height },
                        )
                    }
                }
            }
            val main = shadowMainLooper()
            fun advance(frames: Int) = repeat(frames) {
                Snapshot.sendApplyNotifications()
                main.idleFor(16, TimeUnit.MILLISECONDS)
                // A separate dialog has its own Compose root. Drain its pending layout as well.
                ShadowDialog.getLatestDialog()?.window?.decorView?.allViews
                    ?.filterIsInstance<RootForTest>()?.forEach { it.measureAndLayoutForTest() }
            }
            advance(48)
            val screen = activity.resources.displayMetrics.heightPixels
            val dialog = requireNotNull(ShadowDialog.getLatestDialog()?.window?.decorView)
            val root = dialog.allViews.filterIsInstance<RootForTest>().first()
            assertEquals(2f, root.density.fontScale, 0.01f)
            fun nodes() = root.semanticsOwner.rootSemanticsNode.descendants()
            fun editor() = nodes().mapNotNull {
                it.config.getOrNull(SemanticsProperties.EditableText)?.text
            }.single()
            fun choose(title: String) {
                val chip = nodes().singleOrNull {
                    it.config.getOrNull(SemanticsProperties.Text)?.any { label -> label.text == title } == true &&
                        it.config.getOrNull(SemanticsActions.OnClick) != null
                } ?: error("Missing button $title")
                val bounds = chip.boundsInRoot
                assertTrue("inaccessible chip $title $bounds", bounds.width > 0 && bounds.height > 0 &&
                    bounds.left >= 0 && bounds.right <= dialog.width && bounds.top >= 0 && bounds.bottom <= screen)
                assertTrue(chip.config[SemanticsActions.OnClick].action?.invoke() == true)
                advance(18)
            }
            assertTrue("sheet=$height screen=$screen", height in (screen * 0.42).toInt()..(screen * 0.58).toInt())
            assertEquals(text[first], editor())
            val original = height
            results[second] = ScanResult.Ready(text.getValue(second))
            advance(30)
            assertEquals(text[first], editor())
            choose(second.title)
            assertEquals(text[second], editor())
            assertEquals(original, height)
            choose(first.title)
            assertEquals(text[first], editor())
            assertEquals(original, height)
            assertEquals(0, events)
            assertTrue(segmented.isEmpty())
            choose("分词")
            assertEquals(listOf(text[first]), segmented)
            val edited = "修改过的内容 " + text.getValue(second).take(24)
            choose(second.title)
            results[second] = ScanResult.Ready(edited)
            advance(12)
            choose("分词")
            assertEquals(listOf(text[first], edited), segmented)
            results[second] = ScanResult.Ready("  ")
            advance(12)
            assertTrue(nodes().single { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "分词" } == true
            }.config.contains(SemanticsProperties.Disabled))
            assertEquals(0, events)
        } finally {
            host.pause().stop().destroy()
        }
    }

    private fun SemanticsNode.descendants(): List<SemanticsNode> =
        listOf(this) + children.flatMap { it.descendants() }
}
