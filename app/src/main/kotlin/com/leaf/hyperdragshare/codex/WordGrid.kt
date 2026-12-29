package com.leaf.hyperdragshare.codex

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs

private class WordHits {
    var viewport: LayoutCoordinates? = null
    val cells = mutableMapOf<Int, LayoutCoordinates>()

    fun hit(position: Offset): Int? {
        val root = viewport?.takeIf { it.isAttached } ?: return null
        return cells.entries.firstOrNull { (_, cell) ->
            cell.isAttached && root.localBoundingBoxOf(cell, clipBounds = false).contains(position)
        }?.key
    }
}

private class Sweep(val anchor: Int, val baseline: Set<Int>, var last: Int = anchor)

@Composable
internal fun WordGrid(
    text: String,
    words: List<IntRange>,
    selected: Set<Int>,
    onChange: (Set<Int>) -> Unit,
    onSweep: (Boolean) -> Unit,
    modifier: Modifier,
) {
    // Bound the number of composed views even for long OCR results. Let text itself wrap
    // inside each group so long URLs, custom fonts and font scaling never clip a word.
    val groups = remember(text, words) {
        buildList {
            var start = 0
            for (i in 1 until words.size) {
                val gap = words[i - 1].last + 1 until words[i].first
                if (i - start >= 40 || gap.any { text[it] == '\n' || text[it] == '\r' }) {
                    add(start until i)
                    start = i
                }
            }
            add(start until words.size)
        }
    }
    val state = rememberLazyListState()
    val hits = remember(words) { WordHits() }
    var sweep by remember(words) { mutableStateOf<Sweep?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val current by rememberUpdatedState(selected)
    val change by rememberUpdatedState(onChange)
    val sweeping by rememberUpdatedState(onSweep)
    val edge = with(LocalDensity.current) { 24.dp.toPx() }
    fun move(drag: Sweep, position: Offset) {
        val next = hits.hit(position) ?: return
        if (drag.last == next) return
        drag.last = next
        change(sweepSelection(words, drag.baseline, drag.anchor, next))
    }
    LaunchedEffect(sweep) {
        val drag = sweep ?: return@LaunchedEffect
        while (true) {
            withFrameNanos { }
            val height = hits.viewport?.size?.height ?: continue
            val delta = when {
                finger.y < edge -> -edge / 4
                finger.y > height - edge -> edge / 4
                else -> continue
            }
            if (state.scrollBy(delta) != 0f) {
                move(drag, finger.copy(y = finger.y.coerceIn(0f, (height - 1).coerceAtLeast(0).toFloat())))
            }
        }
    }
    val colors = MiuixTheme.colorScheme
    LazyColumn(
        state = state, verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier.fillMaxWidth().onGloballyPositioned { hits.viewport = it }
            .pointerInput(words) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val anchor = hits.hit(down.position) ?: return@awaitEachGesture
                    try {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val touch = event.changes.singleOrNull() ?: break
                            if (touch.id != down.id || touch.isConsumed) break
                            if (sweep == null) {
                                if (!touch.pressed) break
                                val offset = touch.position - down.position
                                if (offset.getDistance() < viewConfiguration.touchSlop) continue
                                // Only a clearly horizontal start enters selection. Let a diagonal flick scroll.
                                if (abs(offset.x) <= abs(offset.y) * 1.25f) break
                                val drag = Sweep(anchor, current)
                                sweep = drag
                                sweeping(true)
                                change(sweepSelection(words, drag.baseline, anchor, anchor))
                            }
                            touch.consume()
                            finger = touch.position
                            move(requireNotNull(sweep), finger)
                            if (!touch.pressed) break
                        }
                    } finally {
                        if (sweep != null) sweeping(false)
                        sweep = null
                    }
                }
            },
    ) {
        items(groups.size) { group ->
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                for (index in groups[group]) {
                    val word = words[index]
                    val checked = word.first in selected
                    DisposableEffect(hits, index) { onDispose { hits.cells.remove(index) } }
                    Box(
                        Modifier.onGloballyPositioned { hits.cells[index] = it }
                            .sizeIn(minHeight = 48.dp, minWidth = 48.dp)
                            .toggleable(checked, role = Role.Checkbox) { value ->
                                onChange(if (value) selected + word.first else selected - word.first)
                            }.padding(vertical = 3.dp)
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (checked) colors.primary else colors.surfaceContainer)
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text.substring(word), fontSize = 16.sp,
                            color = if (checked) colors.onPrimary else colors.onSurface)
                    }
                }
            }
        }
    }
}
