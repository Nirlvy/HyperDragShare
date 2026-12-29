package com.leaf.hyperdragshare.codex

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class FileScanPickerTest {
    private val app = RuntimeEnvironment.getApplication()
    private val photo = Uri.parse("content://media/picker/0/photos/3")

    private fun hidden(vararg keys: String) = DragShareSettings.fromBundle(Bundle().apply {
        putStringArrayList("hidden_targets", ArrayList(keys.toList()))
    })

    private fun launchIntent(): Intent {
        ScanActivity.pick(app)
        // Consume the host launch before asserting whether the host launched a system picker.
        return shadowOf(app).nextStartedActivityForResult.intent
    }

    @Test
    fun temporaryTargetFollowsTheExistingRecognitionSetting() {
        assertFalse(DropTools.PICK_SCAN in DropTools.keys)
        assertFalse(DropTools.all(app).any { it.key() == DropTools.PICK_SCAN })
        for ((prefs, label) in listOf(
            hidden() to "选图扫码",
            hidden(DropTools.OCR) to "选图扫码",
            hidden(DropTools.QR) to "选图提字",
        )) {
            val picker = DropTools.fileScan(app, prefs, pick = true)
            assertEquals(DropTools.PICK_SCAN, picker.key())
            assertEquals(label, picker.label)
            val direct = DropTools.fileScan(app, prefs, pick = false)
            assertEquals(DropTools.RECOGNIZE, direct.key())
            assertEquals(DropTools.visible(app, prefs, true).single { it.key() == direct.key() }.label, direct.label)
        }
        assertThrows(IllegalArgumentException::class.java) {
            MoreTargets.create(app, Bundle().apply {
                putString("tool", DropTools.PICK_SCAN)
                putString("text", "example.png")
            })
        }
    }

    @Test
    fun singleImagePickerGetsNoTextOrStreamAndCancellationFinishes() {
        val launch = launchIntent()
        assertEquals(ScanActivity::class.java.name, launch.component?.className)
        assertTrue(launch.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
        assertNull(launch.extras)
        assertNull(launch.data)
        val host = Robolectric.buildActivity(ScanActivity::class.java, launch).setup()
        val activity = host.get()
        val request = shadowOf(activity).nextStartedActivityForResult
        assertEquals(MediaStore.ACTION_PICK_IMAGES, request.intent.action)
        assertEquals("image/*", request.intent.type)
        assertFalse(request.intent.hasExtra(MediaStore.EXTRA_PICK_IMAGES_MAX))
        assertFalse(request.intent.hasExtra(Intent.EXTRA_TEXT))
        assertFalse(request.intent.hasExtra(Intent.EXTRA_STREAM))
        assertNull(request.intent.data)
        assertTrue(activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_CANCELED, null))
        assertTrue(activity.isFinishing)
        host.pause().stop().destroy()
    }

    @Test
    fun ordinaryScanNeverAcceptsAnExternalPhotoAsAStagedImage() {
        val intent = Intent(app, ScanActivity::class.java).putExtra(Intent.EXTRA_STREAM, photo)
        val host = Robolectric.buildActivity(ScanActivity::class.java, intent).create()
        assertTrue(host.get().isFinishing)
        assertNull(shadowOf(host.get()).nextStartedActivityForResult)
        host.destroy()
    }

    @Test
    fun disabledImagesOrHiddenRecognitionCannotStartThePicker() {
        for (prefs in listOf(
            hidden(DropTools.RECOGNIZE),
            DragShareSettings.fromBundle(Bundle().apply { putBoolean("image_sharing_enabled", false) }),
            DragShareSettings.fromBundle(Bundle().apply { putLong("pause_until_millis", System.currentTimeMillis() + 60_000L) }),
        )) {
            prefs.saveLocal(app)
            val host = Robolectric.buildActivity(ScanActivity::class.java, launchIntent()).create()
            assertTrue(host.get().isFinishing)
            assertNull(shadowOf(host.get()).nextStartedActivityForResult)
            host.destroy()
        }
    }

    @Test
    fun recognitionDisabledWhileChoosingPreventsReadingTheResult() {
        val host = Robolectric.buildActivity(ScanActivity::class.java, launchIntent()).setup()
        val activity = host.get()
        val request = shadowOf(activity).nextStartedActivityForResult
        hidden(DropTools.RECOGNIZE).saveLocal(app)
        activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, Intent().setData(photo))
        assertTrue(activity.isFinishing)
        host.pause().stop().destroy()
    }

    @Test
    fun pickerAcceptsNeitherFilePathsNorThePrivateProvider() {
        for (uri in listOf(
            Uri.parse("file:///tmp/scan.png"),
            Uri.parse("content://${ImageStagingClient.AUTHORITY}/shared/image.png"),
        )) {
            val host = Robolectric.buildActivity(ScanActivity::class.java, launchIntent()).setup()
            val activity = host.get()
            val request = shadowOf(activity).nextStartedActivityForResult
            activity.activityResultRegistry.dispatchResult(request.requestCode, Activity.RESULT_OK, Intent().setData(uri))
            assertTrue(activity.isFinishing)
            host.pause().stop().destroy()
        }
    }
}
