package com.leaf.hyperdragshare.codex

import android.content.ClipData
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContextImpl

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35], shadows = [IncomingImageTest.SingleGrant::class])
class IncomingImageTest {
    private val app = RuntimeEnvironment.getApplication()
    private val image = Uri.parse("content://sample.photos/photo/7")
    private val other = Uri.parse("content://sample.photos/photo/8")

    // Simulate an explicit URI grant, independently of what the sender claims in its flags.
    @Implements(className = "android.app.ContextImpl", isInAndroidSdk = false)
    class SingleGrant : ShadowContextImpl() {
        @Implementation
        fun checkUriPermission(uri: Uri, pid: Int, uid: Int, flags: Int): Int =
            if (uri.toString() == "content://sample.photos/photo/7" && pid == Process.myPid() &&
                uid == Process.myUid() && flags == Intent.FLAG_GRANT_READ_URI_PERMISSION
            ) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
    }

    private fun send(uri: Uri = image) = Intent(Intent.ACTION_SEND).setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun view(uri: Uri = image) = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "image/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    private fun clip(uri: Uri = image) = ClipData.newRawUri("image", uri)

    @Test
    fun standardSendAndOpenAcceptTheSameSingleGrantedImage() {
        for (intent in listOf(
            send(), view(), view().setData(image), send().apply { clipData = clip() },
            send().apply { removeExtra(Intent.EXTRA_STREAM); clipData = clip() },
            view().putExtra(Intent.EXTRA_STREAM, image).apply { clipData = clip() },
        )) {
            assertEquals(image, IncomingImage.read(app, intent))
        }
        assertNull(IncomingImage.read(app, send(other)))
        assertNull(IncomingImage.read(app, view().setFlags(0)))
    }

    @Test
    fun rejectMultipleInconsistentAndMalformedInputs() {
        for (intent in listOf(
            send().setAction(Intent.ACTION_SEND_MULTIPLE), send().setAction(Intent.ACTION_EDIT),
            send().setType("text/plain"), send().setType("image/"), send().setType("image/png/extra"),
            send().apply { removeExtra(Intent.EXTRA_STREAM) },
            view().setDataAndType(null, "image/png").putExtra(Intent.EXTRA_STREAM, image),
            send().setDataAndType(other, "image/png"), view().putExtra(Intent.EXTRA_STREAM, other),
            send().apply { clipData = clip(other) },
            send().apply { clipData = clip().apply { addItem(ClipData.Item(image)) } },
            view().apply { clipData = ClipData.newIntent("nested", send()) },
            view().putExtra(Intent.EXTRA_STREAM, "file.png"),
            view().putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(image, other)),
            send().addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION),
            view().addFlags(Intent.FLAG_GRANT_PREFIX_URI_PERMISSION),
            send().addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),
        )) {
            assertNull(intent.toString(), IncomingImage.read(app, intent))
        }
    }

    @Test
    fun invalidSourcesAreRefusedEvenWhenReadable() {
        val granted = object : ContextWrapper(app) {
            override fun checkUriPermission(uri: Uri, pid: Int, uid: Int, modeFlags: Int) =
                PackageManager.PERMISSION_GRANTED
        }
        for (value in listOf(
            "file:///photo.png", "https://sample.photos/photo/7", "content:///photo/7",
            "content://0@sample.photos/photo/7", "content://0%40sample.photos/photo/7",
            "content://${ImageStagingClient.AUTHORITY}/shared/test.png",
            "content://0@${ImageStagingClient.AUTHORITY}/shared/test.png",
        )) {
            val uri = Uri.parse(value)
            assertNull(value, IncomingImage.read(granted, send(uri)))
            assertNull(value, IncomingImage.read(granted, view(uri)))
        }
    }

    @Test
    fun onlyThePublicImageReceiverResolvesAndOurMenusExcludeIt() {
        val pm = app.packageManager
        fun handlers(intent: Intent) = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo }.filter { it.packageName == app.packageName }
        for (intent in listOf(send(), view())) {
            val receiver = handlers(intent).single()
            assertTrue(receiver.exported)
            assertEquals(IncomingImageActivity::class.java.name, receiver.name)
        }
        assertTrue(handlers(view(Uri.parse("https://sample.photos/photo/7"))).isEmpty())
        assertTrue(handlers(send().setType("text/plain")).isEmpty())
        assertTrue(handlers(send().setAction(Intent.ACTION_SEND_MULTIPLE)).isEmpty())
        assertFalse(pm.getActivityInfo(ComponentName(app, ScanActivity::class.java), 0).exported)
        assertFalse(ShareTargetRepository.query(app, "image/png").any { it.packageName() == app.packageName })
    }

    @Test
    fun directScanIgnoresPrivateExtrasAndStartsNoOtherActivity() {
        val intent = send().putExtra("scan_mode", "qr").putExtra("tool", DropTools.PICK_SCAN)
            .putExtra(Intent.EXTRA_TEXT, "unused")
        val host = Robolectric.buildActivity(IncomingImageActivity::class.java, intent).create()
        val activity = host.get()
        assertFalse(activity.isFinishing)
        assertEquals(listOf(ScanMode.QR, ScanMode.OCR), activity.enabledModes(DragShareSettings.defaults()))
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        host.destroy()
    }

    @Test
    fun disabledModesPausedImagesAndPrivatePickerRequestsDoNotOpenAnything() {
        fun reject(intent: Intent) {
            val host = Robolectric.buildActivity(IncomingImageActivity::class.java, intent).create()
            assertTrue(host.get().isFinishing)
            assertNull(shadowOf(host.get()).nextStartedActivityForResult)
            host.destroy()
        }
        reject(send().setAction(BuildConfig.APPLICATION_ID + ".PICK_SCAN"))
        reject(view(other))
        for (options in listOf(
            Bundle().apply { putLong("pause_until_millis", System.currentTimeMillis() + 60_000L) },
            Bundle().apply { putBoolean("image_sharing_enabled", false) },
            Bundle().apply { putStringArrayList("hidden_targets", arrayListOf(DropTools.RECOGNIZE)) },
        )) {
            DragShareSettings.fromBundle(options).saveLocal(app)
            reject(send())
        }
    }
}
