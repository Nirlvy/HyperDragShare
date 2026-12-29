package com.leaf.hyperdragshare.codex

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Bundle
import android.view.View
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ShelfTransferTest {
    private val prefs = DragShareSettings.defaults()
    private val app = RuntimeEnvironment.getApplication()
    private val external = Uri.parse("content://photos.example.test/p/7")
    private fun image(uri: Uri = external) =
        ClipData("photo", arrayOf("image/png", "text/uri-list"), ClipData.Item(uri))
    private fun parse(clip: ClipData, settings: DragShareSettings = prefs) =
        ShelfTransfer.parse(clip, null, settings)
    private fun setting(key: String) = DragShareSettings.fromBundle(Bundle().apply { putBoolean(key, false) })
    private fun staged() = Uri.parse("content://${ImageStagingClient.AUTHORITY}/shared/${UUID.randomUUID()}.png")

    @Test
    fun onlyOneExplicitTextItemAndNoDropBackIntoTheSameShelf() {
        val input = "  春天\n照片.png  "
        val clip = ShelfTransfer.outgoing(input, null)
        assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        assertNull(ShelfTransfer.parse(clip, ShelfTransfer, prefs))
        val payload = requireNotNull(parse(clip))
        assertEquals(ShelfTransfer.Drop.Text(input), payload)
        val store = ShelfWork.store(app)
        val item = ShelfTransfer.save(app, store, payload).single()
        assertEquals(input, (item.content as ShelfContent.Text).value)
        assertFalse(item.pinned)
        clip.addItem(ClipData.Item("second"))
        assertNull(parse(clip))
        assertNull(parse(ClipData.newHtmlText("html", "txt", "<b>txt</b>")))
        assertNull(parse(ClipData.newPlainText("", " \n ")))
        assertNull(parse(ClipData.newPlainText("", "字".repeat(ShelfStore.MAX_TEXT_BYTES / 2))))
    }

    @Test
    fun imagesRequireAnExternalContentUriAndCannotCarryAnotherPayload() {
        assertEquals(ShelfTransfer.Drop.Image(external), parse(image()))
        assertNull(parse(image(staged())))
        assertNull(parse(image(Uri.parse("file:///tmp/source.png"))))
        assertNull(parse(image(Uri.parse("content://1@photos.example.test/p/1"))))
        assertNull(parse(image().apply { addItem(ClipData.Item(external)) }))
        assertNull(parse(ClipData("fake", arrayOf("image/png"), ClipData.Item("file.png"))))
        assertNull(parse(ClipData("nested", arrayOf("text/plain"), ClipData.Item(Intent(Intent.ACTION_VIEW)))))
        assertNull(parse(ClipData("mix", arrayOf("image/png"), ClipData.Item("caption", null, external))))
        assertNull(parse(ClipData.newRawUri("no type", external)))
    }

    @Test
    fun checkTypeSwitchesAndPauseAgainAtDrop() {
        val plain = ClipData.newPlainText("", "some text")
        val paused = DragShareSettings.fromBundle(Bundle().apply { putLong("pause_until_millis", System.currentTimeMillis() + 60_000L) })
        assertTrue(ShelfTransfer.accepts(image().description, null, prefs))
        assertNull(parse(image(), setting("image_sharing_enabled")))
        assertNull(parse(plain, setting("text_sharing_enabled")))
        assertNull(parse(image(), paused))
        assertNull(parse(plain, paused))
        assertNotNull(parse(image(), setting("text_sharing_enabled")))
        assertNotNull(parse(plain, setting("image_sharing_enabled")))
    }

    @Test
    fun outboundImageUsesOnlyTheStagedReadOnlyItem() {
        val uri = staged()
        val clip = ShelfTransfer.outgoing(null, uri)
        assertEquals(1, clip.itemCount)
        assertEquals(uri, clip.getItemAt(0).uri)
        assertNull(clip.getItemAt(0).text)
        assertTrue(clip.description.hasMimeType("image/png"))
        assertEquals(View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ, ShelfTransfer.flags(true))
        assertEquals(View.DRAG_FLAG_GLOBAL, ShelfTransfer.flags(false))
        assertThrows(IllegalArgumentException::class.java) { ShelfTransfer.outgoing("x", uri) }
        assertThrows(IllegalArgumentException::class.java) { ShelfTransfer.outgoing(null, external) }
    }

    @Test
    fun unavailableRecipientsAreRemovedBeforeSortingOrPinning() {
        val candidate = ActivityInfo().apply {
            name = "example.Send"
            packageName = "example"
            exported = true
            applicationInfo = ApplicationInfo()
        }
        assertTrue(TargetAvailability.allows(app, candidate))
        candidate.enabled = false
        assertFalse(TargetAvailability.allows(app, candidate))
        candidate.enabled = true
        candidate.applicationInfo.flags = ApplicationInfo.FLAG_SUSPENDED
        assertFalse(TargetAvailability.allows(app, candidate))
        candidate.applicationInfo.flags = 0
        candidate.permission = "test.permission.BLOCKED"
        assertFalse(TargetAvailability.allows(app, candidate))
        candidate.permission = null
        candidate.exported = false
        assertFalse(TargetAvailability.allows(app, candidate))
        candidate.exported = true
        candidate.packageName = BuildConfig.APPLICATION_ID
        assertFalse(TargetAvailability.allows(app, candidate))
    }
}
