package com.leaf.hyperdragshare.codex

import android.graphics.Canvas
import android.graphics.Point
import android.view.DragEvent
import android.view.View
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File

@Composable
internal fun ShelfDragArea(
    insets: PaddingValues,
    enabled: Boolean,
    receive: (DragEvent) -> Boolean,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var hovering by remember { mutableStateOf(false) }
    val canReceive by rememberUpdatedState(enabled)
    val onDropItem by rememberUpdatedState(receive)
    val target = remember {
        object : DragAndDropTarget {
            private var dropped = false
            override fun onStarted(event: DragAndDropEvent) { dropped = false }
            override fun onEntered(event: DragAndDropEvent) { hovering = true }
            override fun onExited(event: DragAndDropEvent) { hovering = false }
            override fun onEnded(event: DragAndDropEvent) { hovering = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                hovering = false
                if (!canReceive || dropped) return false
                dropped = true
                return onDropItem(event.toAndroidDragEvent())
            }
        }
    }
    Box(Modifier.fillMaxSize().padding(insets).dragAndDropTarget(
        shouldStartDragAndDrop = { event ->
            val drag = event.toAndroidDragEvent()
            canReceive && ShelfTransfer.accepts(drag.clipDescription, drag.localState, DragShareSettings.readLocal(context))
        },
        target = target,
    )) {
        content()
        if (hovering && enabled) {
            val colors = MiuixTheme.colorScheme
            Box(
                Modifier.fillMaxSize().padding(10.dp)
                    .background(colors.targetHighlight, RoundedCornerShape(24.dp))
                    .border(2.dp, colors.primary, RoundedCornerShape(24.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text("松手存入暂存区", color = colors.onPrimary,
                    modifier = Modifier.background(colors.primary, RoundedCornerShape(22.dp))
                        .padding(horizontal = 20.dp, vertical = 12.dp))
            }
        }
    }
}

/** Only a long press on the item itself can start an outbound system drag. */
@Composable
internal fun Modifier.shelfDragSource(item: ShelfItem, file: File?, enabled: Boolean): Modifier {
    val view = LocalView.current
    if (!enabled) return this
    return pointerInput(item, view, file) {
        coroutineScope {
            var preparing: Job? = null
            fun stop() { preparing?.cancel() }
            detectDragGesturesAfterLongPress(
                onDragStart = {
                    stop()
                    preparing = launch {
                        val context = view.context
                        val image = item.content as? ShelfContent.Image
                        fun allowed() = ShelfTransfer.allowed(DragShareSettings.readLocal(context), image != null) &&
                            item.expiresAt()?.let { it <= System.currentTimeMillis() } != true
                        try {
                            if (!allowed()) {
                                Toast.makeText(context, "已暂停或未开启此类拖动", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            val staged = if (image != null) withContext(ShelfWork.io) {
                                stageShelfImage(context.applicationContext, requireNotNull(file), image.suffix)
                            } else null
                            ensureActive()
                            if (!view.isAttachedToWindow || !view.hasWindowFocus() || !allowed()) return@launch
                            val clip = ShelfTransfer.outgoing((item.content as? ShelfContent.Text)?.value, staged)
                            if (!view.startDragAndDrop(clip, ShelfShadow(view), ShelfTransfer, ShelfTransfer.flags(image != null))) {
                                Toast.makeText(context, "无法开始拖动，请使用分享", Toast.LENGTH_SHORT).show()
                            }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            Toast.makeText(context, "无法拖出这条内容，请使用分享", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onDrag = { change, _ -> change.consume() },
                onDragEnd = ::stop,
                onDragCancel = ::stop,
            )
        }
    }
}

// Never use a screenshot of the host view as the drag shadow.
private class ShelfShadow(view: View) : View.DragShadowBuilder() {
    private val icon = ActionIcon.SHELF.drawable(view.context)
    private val size = icon.intrinsicWidth.coerceAtLeast(1)

    override fun onProvideShadowMetrics(outShadowSize: Point, outShadowTouchPoint: Point) {
        outShadowSize.set(size, size)
        outShadowTouchPoint.set(size / 2, size)
    }

    override fun onDrawShadow(canvas: Canvas) {
        icon.setBounds(0, 0, size, size)
        icon.draw(canvas)
    }
}
