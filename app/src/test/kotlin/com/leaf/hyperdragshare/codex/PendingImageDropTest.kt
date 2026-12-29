package com.leaf.hyperdragshare.codex

import android.content.ClipboardManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.TextView
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Real preview, menu and release handling. Only PNG preparation and local file I/O are faked. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], qualifiers = "mdpi")
class PendingImageDropTest {
    private val app = RuntimeEnvironment.getApplication()
    private val clipboard = app.getSystemService(ClipboardManager::class.java)
    private val main = shadowMainLooper()
    private val callbacks = mutableListOf<ImageStagingClient.Callback>()
    private val saved = LinkedBlockingQueue<Bitmap>()
    private val controller = DragShareController(
        app, OverlayWindowPolicy.accessibility(),
        stageImage = { _, _, callback -> callbacks.add(callback) },
        saveImage = { _, bitmap -> saved.add(requireNotNull(bitmap)); Uri.EMPTY },
    )
    private val settings = DragShareSettings.fromBundle(Bundle().apply {
        putInt("ui_style", DragShareSettings.STYLE_SIMPLE)
    })
    private val first = Uri.parse("content://test.images/first")
    private val second = Uri.parse("content://test.images/second")
    private val timeout: Runnable? get() = ReflectionHelpers.getField(controller, "pendingLaunchTimeout")
    private val anchor: View? get() = ReflectionHelpers.getField(controller, "pendingLaunchAnchor")

    @After
    fun finish() {
        controller.destroy()
        clipboard.clearPrimaryClip()
    }

    private fun preview(): Bitmap {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        controller.show(CapturedContent.image(bitmap, null, null, true), 100f, 100f, settings)
        controller.onRootDragSessionStarted(100f, 100f)
        assertTrue(controller.isActive())
        return bitmap
    }

    private fun drop(save: Boolean = false) {
        fun pointer(action: Int, x: Float, y: Float) {
            controller.acceptPointerEvent(action, x, y, SystemClock.uptimeMillis(), "root")
            main.idle()
        }
        pointer(MotionEvent.ACTION_MOVE, 112f, app.resources.displayMetrics.heightPixels - 38f)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        val items = ReflectionHelpers.getField<List<View>>(controller, "menuItems")
        val item = items.first {
            val target = it.tag as ShareTarget
            if (save) target.isSaveToLocal() else target.isCopyImageToClipboard()
        }
        val position = IntArray(2)
        item.getLocationOnScreen(position)
        val x = position[0] + item.width / 2f
        val y = position[1] + item.height / 2f
        pointer(MotionEvent.ACTION_MOVE, x, y)
        assertSame(item.tag, ReflectionHelpers.getField<ShareTarget?>(controller, "selectedTarget"))
        pointer(MotionEvent.ACTION_UP, x, y)
        assertFalse(controller.isActive())
    }

    private fun lastMessage(): String? {
        val toast = ReflectionHelpers.getField<DragShareToast>(controller, "dragShareToast")
        return ReflectionHelpers.getField<TextView?>(toast, "view")?.text?.toString()
            ?: ShadowToast.getTextOfLatestToast()
    }

    @Test
    fun oldSuccessAndTimeoutCannotCopyTheFirstImageOrRemoveTheSecondWait() {
        preview()
        drop()
        val oldTimeout = requireNotNull(timeout)
        preview()
        drop()
        val currentTimeout = requireNotNull(timeout)
        val currentAnchor = anchor
        callbacks.first().onStaged(first)
        main.idle()
        oldTimeout.run()
        assertNull(clipboard.primaryClip)
        assertSame(currentTimeout, timeout)
        assertSame(currentAnchor, anchor)
        callbacks.last().onStaged(second)
        main.idle()
        assertEquals(second, clipboard.primaryClip?.getItemAt(0)?.uri)
        assertNull(timeout)
        assertNull(anchor)
    }

    @Test
    fun staleFailureLeavesTheNewDeadlineIntactAndLateSuccessCannotReviveATimeout() {
        preview()
        drop()
        preview()
        drop()
        val currentTimeout = requireNotNull(timeout)
        callbacks.first().onFailure(IOException())
        main.idle()
        assertSame(currentTimeout, timeout)
        assertEquals("正在准备图片", lastMessage())
        main.idleFor(8, TimeUnit.SECONDS)
        assertEquals("图片准备失败", lastMessage())
        assertNull(timeout)
        assertNull(anchor)
        callbacks.last().onStaged(second)
        main.idle()
        assertNull(clipboard.primaryClip)
    }

    @Test
    fun failedBeforeDropReportsImmediatelyWithoutStartingAnEightSecondWait() {
        preview()
        callbacks.single().onFailure(IOException())
        main.idle()
        assertTrue(controller.isActive())
        drop()
        assertEquals("图片准备失败", lastMessage())
        assertNull(timeout)
        assertNull(anchor)
        callbacks.single().onStaged(first)
        main.idle()
        assertNull(clipboard.primaryClip)
    }

    @Test
    fun noUriAfterDropEndsTheWaitImmediately() {
        preview()
        drop()
        assertNotNull(timeout)
        callbacks.single().onStaged(null)
        main.idle()
        assertEquals("图片准备失败", lastMessage())
        assertNull(timeout)
        assertNull(anchor)
        assertNull(clipboard.primaryClip)
    }

    @Test
    fun failedStagingStillAllowsLocalSaveOfTheOriginalBitmap() {
        val original = preview()
        callbacks.single().onFailure(IOException())
        main.idle()
        drop(save = true)
        assertSame(original, saved.poll(2, TimeUnit.SECONDS))
        assertNull(timeout)
        assertNull(anchor)
        assertNull(clipboard.primaryClip)
    }
}
