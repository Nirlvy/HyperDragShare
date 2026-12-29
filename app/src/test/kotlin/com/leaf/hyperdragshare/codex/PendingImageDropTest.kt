package com.leaf.hyperdragshare.codex

import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Rect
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
import org.robolectric.Shadows.shadowOf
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
    private val stages = mutableListOf<Bitmap?>()
    private val saved = LinkedBlockingQueue<Bitmap>()
    private val controller = DragShareController(
        app, OverlayWindowPolicy.accessibility(),
        stageImage = { _, bitmap, callback -> stages.add(bitmap); callbacks.add(callback) },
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

    private fun filenamePreview(crop: Boolean = true): Bitmap? {
        settings.saveLocal(app)
        val filename = "photo.png"
        val box = Rect(10, 20, 250, if (crop) 200 else 60)
        val node = AccessibilityNodeSnapshot(
            bounds = box, packageName = "sample.app", className = "android.widget.TextView", text = filename,
        )
        val candidate = AccessibilityCandidate(AccessibilityCandidate.Kind.TEXT, node, filename, false)
        val scan = requireNotNull(FilenameScan.forText(candidate, listOf(node), 360, 720, 1f, settings, true))
        val bitmap = scan.bounds?.let { Bitmap.createBitmap(it.width(), it.height(), Bitmap.Config.ARGB_8888) }
        if (bitmap != null) scan.offer(bitmap)
        controller.show(CapturedContent.text(filename, node.packageName, box, scan), 100f, 100f, settings)
        controller.onRootDragSessionStarted(100f, 100f)
        assertTrue(callbacks.isEmpty())
        return bitmap
    }

    @Test
    fun aLatePreviewEncoderCannotWinAgainstADropOnThePortalImageScanner() {
        settings.saveLocal(app)
        val visible = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val portal = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        val content = requireNotNull(CapturedContent.image(visible, "sample.app", null, true))
        content.preferPortal(portal)
        controller.show(content, 100f, 100f, settings)
        controller.onRootDragSessionStarted(100f, 100f)
        assertSame(visible, stages.single())
        drop(key = DropTools.RECOGNIZE)
        assertSame(portal, stages[1])
        callbacks[0].onStaged(first)
        main.idle()
        assertNull(shadowOf(app).nextStartedActivity)
        assertNotNull(anchor)
        callbacks[1].onStaged(second)
        main.idle()
        val scan = shadowOf(app).nextStartedActivity
        assertEquals(ScanActivity::class.java.name, scan.component?.className)
        assertEquals(second, scan.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertNull(shadowOf(app).nextStartedActivity)
        assertTrue(portal.isRecycled)
        assertNull(anchor)
    }

    @Test
    fun aLateAttachmentUsesTheDirectScanTargetAndStagesOnlyAtRelease() {
        assertNull(filenamePreview(crop = false))
        val owner = ReflectionHelpers.getField<Any>(controller, "session")
        val payload = ReflectionHelpers.getField<CapturedContent>(owner, "payload")
        val image = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        assertTrue(controller.attachScanImage(payload, image) { true })
        assertTrue(stages.isEmpty())
        assertNull(shadowOf(app).nextStartedActivity)
        drop(key = DropTools.RECOGNIZE)
        assertSame(image, stages.single())
        callbacks.single().onStaged(first)
        main.idle()
        val scan = shadowOf(app).nextStartedActivity
        assertEquals(ScanActivity::class.java.name, scan.component?.className)
        assertNull(scan.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(first, scan.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertTrue(image.isRecycled)
    }

    @Test
    fun aQueuedArrivalCannotUpgradeAHighlightedPickerEvenWhenTheMenuLaterCloses() {
        assertNull(filenamePreview(crop = false))
        val owner = ReflectionHelpers.getField<Any>(controller, "session")
        val payload = ReflectionHelpers.getField<CapturedContent>(owner, "payload")
        val image = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        fun move(x: Float, y: Float) {
            controller.acceptPointerEvent(MotionEvent.ACTION_MOVE, x, y, SystemClock.uptimeMillis(), "root")
            main.idleFor(300, TimeUnit.MILLISECONDS)
        }
        move(112f, app.resources.displayMetrics.heightPixels - 38f)
        val picker = ReflectionHelpers.getField<List<View>>(controller, "menuItems")
            .single { (it.tag as ShareTarget).key() == DropTools.PICK_SCAN }
        val location = IntArray(2)
        picker.getLocationOnScreen(location)
        move(location[0] + picker.width / 2f, location[1] + picker.height / 2f)
        assertSame(picker.tag, ReflectionHelpers.getField<ShareTarget?>(controller, "selectedTarget"))
        assertFalse(controller.attachScanImage(payload, image) { true })
        move(100f, 200f)
        assertFalse(controller.attachScanImage(payload, image) { true })
        assertFalse(payload.fileScan!!.hasCrop())
        assertTrue(stages.isEmpty())
        image.recycle()
    }

    @Test
    fun scanStagesOnlyAfterTheDropAndNeverIncludesTheFilename() {
        val bitmap = requireNotNull(filenamePreview())
        drop(key = DropTools.RECOGNIZE)
        assertNotNull(anchor)
        assertFalse(bitmap.isRecycled)
        assertNull(shadowOf(app).nextStartedActivity)
        callbacks.single().onStaged(first)
        main.idle()
        val scan = shadowOf(app).nextStartedActivity
        assertEquals(ScanActivity::class.java.name, scan.component?.className)
        assertNull(scan.getStringExtra(Intent.EXTRA_TEXT))
        assertEquals(first, scan.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertTrue(bitmap.isRecycled)
        assertNull(anchor)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun filenameCopyDiscardsTheCropWithoutStagingOrSharingIt() {
        val bitmap = requireNotNull(filenamePreview())
        drop(key = DragShareSettings.TARGET_COPY_TEXT)
        assertEquals("photo.png", clipboard.primaryClip!!.getItemAt(0).text)
        assertNull(clipboard.primaryClip!!.getItemAt(0).uri)
        assertTrue(bitmap.isRecycled)
        assertTrue(callbacks.isEmpty())
        assertTrue(saved.isEmpty())
    }

    @Test
    fun filenamePickerReceivesNoPageData() {
        assertNull(filenamePreview(crop = false))
        drop(key = DropTools.PICK_SCAN)
        val picker = shadowOf(app).nextStartedActivity
        assertEquals(ScanActivity::class.java.name, picker.component?.className)
        assertNull(picker.extras)
        assertNull(picker.data)
        assertTrue(callbacks.isEmpty())
    }

    @Test
    fun disablingImagesDuringStagingRejectsTheLateScan() {
        val bitmap = requireNotNull(filenamePreview())
        drop(key = DropTools.RECOGNIZE)
        DragShareSettings.fromBundle(Bundle().apply { putBoolean("image_sharing_enabled", false) }).saveLocal(app)
        callbacks.single().onStaged(first)
        main.idle()
        assertTrue(bitmap.isRecycled)
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(anchor)
    }

    private fun drop(save: Boolean = false, key: String? = null) {
        fun pointer(action: Int, x: Float, y: Float) {
            controller.acceptPointerEvent(action, x, y, SystemClock.uptimeMillis(), "root")
            main.idle()
        }
        pointer(MotionEvent.ACTION_MOVE, 112f, app.resources.displayMetrics.heightPixels - 38f)
        main.idleFor(300, TimeUnit.MILLISECONDS)
        val items = ReflectionHelpers.getField<List<View>>(controller, "menuItems")
        val item = items.first {
            val target = it.tag as ShareTarget
            when {
                key != null -> target.key() == key
                save -> target.isSaveToLocal()
                else -> target.isCopyImageToClipboard()
            }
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
