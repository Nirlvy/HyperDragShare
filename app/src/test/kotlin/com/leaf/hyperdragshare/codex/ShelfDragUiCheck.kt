package com.leaf.hyperdragshare.codex

import android.content.ClipData
import android.view.DragEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import org.junit.Assert.*
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import org.robolectric.util.ReflectionHelpers
import java.util.concurrent.TimeUnit

/** Drive the real Compose target with synthetic Android drag events, without a device. */
internal fun verifyShelfDrop() {
    val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    try {
        val activity = host.get()
        val drops = mutableListOf<ShelfTransfer.Drop>()
        val clip = ClipData.newPlainText("sample", "放入暂存区")
        activity.setContent {
            TestToolTheme(dark = true) {
                ShelfDragArea(PaddingValues(top = 70.dp), enabled = true, receive = { event ->
                    val data = ShelfTransfer.parse(event.clipData, event.localState, DragShareSettings.defaults())
                    if (data != null) drops.add(data) else false
                }) {}
            }
        }
        repeat(12) {
            Snapshot.sendApplyNotifications()
            shadowMainLooper().idleFor(16, TimeUnit.MILLISECONDS)
        }
        val root = activity.window.decorView.allViews.filterIsInstance<RootForTest>().first()
        root.measureAndLayoutForTest()
        fun dispatch(action: Int, y: Float = 250f, state: Any? = null): Boolean {
            val event = ReflectionHelpers.callStaticMethod<DragEvent>(DragEvent::class.java, "obtain")
            ReflectionHelpers.setField(event, "mAction", action)
            ReflectionHelpers.setField(event, "mX", 155f)
            ReflectionHelpers.setField(event, "mY", y)
            ReflectionHelpers.setField(event, "mClipDescription", clip.description)
            ReflectionHelpers.setField(event, "mLocalState", state)
            if (action == DragEvent.ACTION_DROP) ReflectionHelpers.setField(event, "mClipData", clip)
            return (root as View).dispatchDragEvent(event)
        }
        assertFalse(dispatch(DragEvent.ACTION_DRAG_STARTED, state = ShelfTransfer))
        assertTrue(dispatch(DragEvent.ACTION_DRAG_STARTED))
        dispatch(DragEvent.ACTION_DRAG_LOCATION)
        dispatch(DragEvent.ACTION_DRAG_EXITED)
        dispatch(DragEvent.ACTION_DRAG_ENDED)
        assertTrue(drops.isEmpty())
        assertTrue(dispatch(DragEvent.ACTION_DRAG_STARTED))
        dispatch(DragEvent.ACTION_DRAG_LOCATION, 15f)
        dispatch(DragEvent.ACTION_DRAG_LOCATION)
        assertTrue(drops.isEmpty())
        assertTrue(dispatch(DragEvent.ACTION_DROP))
        dispatch(DragEvent.ACTION_DROP)
        dispatch(DragEvent.ACTION_DRAG_ENDED)
        assertEquals(listOf(ShelfTransfer.Drop.Text("放入暂存区")), drops)
    } finally {
        host.pause().stop().destroy()
    }
}
