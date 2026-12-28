package com.leaf.hyperdragshare.codex

import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class PickerTargetsTest {
    private val app = RuntimeEnvironment.getApplication()
    private val apps = (1..4).map { ShareTarget(ComponentName("app.$it", "Share"), "App $it", null) }
    private val image = CapturedContent.stagedImage()
    private val staged = Uri.parse("content://${ImageStagingClient.AUTHORITY}/shared/12345678-1234-1234-1234-123456789abc.png")
    private val text = CapturedContent.text("See https://example.org/path", null, null)!!
    private fun prefs(block: Bundle.() -> Unit) = DragShareSettings.fromBundle(Bundle().apply(block))

    @Test
    fun visibleApplicationsAreFilteredDecoratedAndPinnedBeforeSearching() {
        val settings = prefs {
            putString("pinned_image", apps[3].key())
            putString("image_order", apps[2].key())
            putStringArrayList("hidden_targets", arrayListOf(apps[1].key()))
            putString("aliases", MenuAlias.encode(mapOf(apps[3].key()!! to MenuAlias("Work", ""))))
        }
        val choices = PickerTargets.apps(app, apps + apps + DropTools.all(app), settings, true)
        assertEquals(listOf(apps[3].key(), apps[2].key(), apps[0].key()), choices.map { it.key() })
        assertTrue(PickerTargets.matches(choices.first(), "wOrK"))
        assertTrue(PickerTargets.matches(choices.first(), "APP.4"))
        assertFalse(PickerTargets.matches(choices.first(), "app.2"))
    }

    @Test
    fun viewingActionsDoesNotLaunchARecipientOrCopyText() {
        val clipboard = app.getSystemService(ClipboardManager::class.java)!!
        val actions = PickerTargets.tools(app, DragShareSettings.defaults(), text)
        assertTrue(actions.any { it.key() == DropTools.SHELF })
        val copy = actions.first { it.suggestion?.kind == SuggestedAction.Kind.COPY_LINK }
        assertTrue(PickerTargets.matches(copy, "链接"))
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(clipboard.primaryClip)
        assertTrue(PickerTargets.choose(app, text, null, copy) { _, _ -> error("text must never publish") })
        assertEquals("https://example.org/path", clipboard.primaryClip!!.getItemAt(0).text)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun disabledActionsAreAbsentAndCannotPublishOrRunAfterASettingsChange() {
        val settings = prefs {
            putBoolean("suggestions", false)
            putStringArrayList("hidden_targets", arrayListOf(DropTools.SHELF, apps[0].key()))
        }
        val prior = PickerTargets.tools(app, DragShareSettings.defaults(), text)
        settings.saveLocal(app)
        assertTrue(PickerTargets.tools(app, settings, image).isEmpty())
        assertTrue(PickerTargets.tools(app, settings, text).isEmpty())
        for (target in prior) {
            assertFalse(PickerTargets.choose(app, text, null, target) { _, _ -> error("not an app") })
        }
        val fake = ShareTarget.action("builtin:unknown", "Unknown", null)
        for (target in listOf(fake, apps[0], ShareTarget(null, "null", null))) {
            assertFalse(PickerTargets.choose(app, image, staged, target) { _, _ -> error("unavailable target") })
        }
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test
    fun onlyAChosenImageRecipientTriggersPublicationAndGetsTheExactUri() {
        val public = Uri.parse("content://media/external/images/media/34")
        var count = 0
        val target = PickerTargets.apps(app, apps, DragShareSettings.defaults(), true).first()
        assertFalse(PickerTargets.choose(app, image, null, target) { _, _ -> error("missing staged file") })
        assertTrue(PickerTargets.choose(app, image, staged, target) { _, uri ->
            assertEquals(staged, uri)
            count++
            public
        })
        assertEquals(1, count)
        val intent = shadowOf(app).nextStartedActivity
        assertEquals(target.component, intent.component)
        assertEquals(public, intent.data)
        assertEquals(public, intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(public, intent.clipData!!.getItemAt(0).uri)
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
    }
}
