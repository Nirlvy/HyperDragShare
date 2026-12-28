package com.leaf.hyperdragshare.codex

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class QuickMenuTest {
    private val context = RuntimeEnvironment.getApplication()
    private val apps = (1..10).map { ShareTarget(ComponentName("app.$it", "Share"), "App $it", null) }
    private fun key(n: Int) = apps[n - 1].key()!!
    private fun options(block: Bundle.() -> Unit = {}) = DragShareSettings.fromBundle(Bundle().apply(block))

    @Test
    fun compactSelectionRespectsPinsRecentVisibilityAndDeduplication() {
        val prefs = options {
            putString("pinned_text", listOf(key(8), key(9), key(8)).joinToString("\n"))
            putString("recent_text", listOf(key(9), key(10), key(7), key(6), key(5)).joinToString("\n"))
            putStringArrayList("hidden_targets", arrayListOf(key(10)))
        }
        val ordered = ShareTargetRepository.applySettings(null, apps, prefs, false)
        val menu = QuickMenu.arrange(null, ordered, prefs, false, emptyList())
        assertEquals(listOf(8, 9, 7, 6).map(::key), menu.filterNot { it.isBuiltIn() }.map { it.key() })
        assertEquals(QuickMenu.MORE, menu.last().key())
        assertTrue(menu.first().isCopyTextToClipboard())
        assertFalse(menu.any { it.key() == key(10) })
    }

    @Test
    fun pinLocationsStayFixedWhenSuggestionsChange() {
        val prefs = options { putString("pinned_text", key(8)) }
        val action = ShareTarget.action("builtin:map", "map", null)
        val menu = QuickMenu.arrange(null, apps, prefs, false, listOf(action))
        assertEquals(key(8), menu.first().key())
        assertEquals(key(1), menu[1].key())
        assertFalse(menu.contains(action))
        assertEquals(QuickMenu.MORE, menu.last().key())
        assertEquals(QuickMenu.arrange(null, apps, prefs, false, emptyList()).map { it.key() },
            menu.map { it.key() })
    }

    @Test
    fun noMoreButtonForSmallListsAndExpandedMode() {
        val small = apps.take(4)
        assertEquals(small, QuickMenu.arrange(null, small, options(), true, emptyList()))
        val full = options { putBoolean("compact_menu", false) }
        assertEquals(apps, QuickMenu.arrange(null, apps, full, true, emptyList()))
    }

    @Test
    fun evenOneActionWithoutOtherAppsIsReachableInMore() {
        val action = ShareTarget.action("builtin:map", "map", null)
        val menu = QuickMenu.arrange(null, emptyList(), options(), false, listOf(action))
        assertEquals(QuickMenu.MORE, menu.single().key())
        val full = options { putBoolean("compact_menu", false) }
        assertSame(action, QuickMenu.arrange(null, emptyList(), full, false, listOf(action)).single())
    }

    @Test
    fun fiveAndSixPinsArePreservedInOrderWithoutAddingMoreRecentApps() {
        for (count in 5..6) {
            val pins = (2..count + 1).map(::key).reversed()
            val prefs = options {
                putString("pinned_text", pins.joinToString("\n"))
                putString("recent_text", key(10))
            }
            val menu = QuickMenu.arrange(null, apps, prefs, false, emptyList())
            assertEquals(pins + QuickMenu.MORE, menu.map { it.key() })
        }
    }

    @Test
    fun separateContentOrdersFallBackToLegacyOrder() {
        val prefs = options {
            putStringArrayList("target_order", arrayListOf(key(3)))
            putString("image_order", key(7))
        }
        assertEquals(key(3), ShareTargetRepository.orderForSettings(apps, prefs, false).first().key())
        assertEquals(key(7), ShareTargetRepository.orderForSettings(apps, prefs, true).first().key())
        assertEquals(key(7), ShareTargetRepository.applySettings(null, apps, prefs, true).first { !it.isBuiltIn() }.key())
        val edited = options { putString("text_order", key(5)); putString("image_order", key(9)) }
        assertEquals(key(5), edited.orderFor(false).first())
        assertEquals(key(9), edited.orderFor(true).first())
    }

    @Test
    fun customizedNameAndUnicodeBadgePreserveRouting() {
        val encoded = MenuAlias.encode(mapOf(key(1) to MenuAlias("A\tB\nC", "🚀X"), key(2) to MenuAlias("", "")))
        val prefs = options { putString("aliases", encoded) }
        assertEquals("🚀", prefs.customTargets[key(1)]?.glyph)
        assertNull(prefs.customTargets[key(2)])
        val item = QuickMenu.decorate(context, apps.first(), prefs)
        assertEquals("ABC", item.label)
        assertNotNull(item.icon)
        assertEquals(key(1), item.component?.flattenToString())
    }

    @Test
    fun settingsDiskAndProviderRoundTrip() {
        options {
            putBoolean("suggestions", false)
            putBoolean("compact_menu", false)
            putString("pinned_text", key(4))
            putString("pinned_image", key(9))
            putString("aliases", MenuAlias.encode(mapOf(key(1) to MenuAlias("入口", "图"))))
            putString("image_order", key(8))
            putString("text_order", key(5))
        }.saveLocal(context)
        val prefs = DragShareSettings.fromBundle(DragShareSettings.readLocal(context).toBundle())
        assertFalse(prefs.suggestions)
        assertFalse(prefs.compactMenu)
        assertEquals(listOf(key(4)), prefs.pinnedFor(false))
        assertEquals(listOf(key(9)), prefs.pinnedFor(true))
        assertEquals("入口", prefs.customTargets[key(1)]?.name)
        assertEquals(listOf(key(8)), prefs.orderFor(true))
        assertEquals(listOf(key(5)), prefs.orderFor(false))
    }

    @Test
    fun recentTargetsAreBoundedSeparatedAndNotOverwrittenByStaleSettings() {
        val old = options()
        for (i in 1..10) DragShareSettings.rememberTarget(context, key(i), false)
        DragShareSettings.rememberTarget(context, key(8), false)
        DragShareSettings.rememberTarget(context, key(3), true)
        DragShareSettings.rememberTarget(context, "invalid", true)
        old.saveLocal(context)
        val updated = DragShareSettings.fromBundle(DragShareSettings.readLocal(context).toBundle())
        assertEquals(listOf(8, 10, 9, 7, 6, 5).map(::key), updated.recentFor(false))
        assertEquals(listOf(key(3)), updated.recentFor(true))
        options { putBoolean("show_recent", false) }.saveLocal(context)
        DragShareSettings.rememberTarget(context, key(1), true)
        val cleared = DragShareSettings.readLocal(context)
        assertTrue(cleared.recentFor(false).isEmpty())
        assertTrue(cleared.recentFor(true).isEmpty())
    }

    @Test
    fun iconCacheIsPerMimeReturnsIndependentDrawablesAndExpires() {
        TargetCache.invalidate()
        var loads = 0
        fun query(mime: String) = TargetCache.query(context, mime) {
            loads++
            listOf(ShareTarget(apps[0].component, "First", ColorDrawable(0xffabcdef.toInt())))
        }
        val a = query("text/plain").single()
        val b = query("text/plain").single()
        assertNotSame(a.icon, b.icon)
        assertEquals(1, loads)
        query("image/png")
        assertEquals(2, loads)
        shadowMainLooper().idleFor(61, TimeUnit.SECONDS)
        query("text/plain")
        assertEquals(3, loads)
        TargetCache.invalidate()
        query("text/plain")
        assertEquals(4, loads)
        TargetCache.invalidate()
    }

    @Test
    fun disablingCompactModeClearsRecentAndStopsRecording() {
        options().saveLocal(context)
        DragShareSettings.rememberTarget(context, key(4), false)
        assertEquals(listOf(key(4)), DragShareSettings.readLocal(context).recentFor(false))
        options { putBoolean("compact_menu", false) }.saveLocal(context)
        DragShareSettings.rememberTarget(context, key(8), true)
        val cleared = DragShareSettings.readLocal(context)
        assertTrue(cleared.recentFor(false).isEmpty())
        assertTrue(cleared.recentFor(true).isEmpty())
    }

    @Test
    fun oneCustomIconDoesNotDisableCaching() {
        TargetCache.invalidate()
        val icon = object : ColorDrawable(0xffabcdef.toInt()) {
            override fun getConstantState(): ConstantState? = null
        }
        TargetCache.query(context, "text/plain") { listOf(ShareTarget(apps[0].component, "First", icon)) }
        val cached = TargetCache.query(context, "text/plain") { error("reloaded the whole menu") }.single()
        assertNotNull(cached.icon)
        assertNotSame(icon, cached.icon)
        TargetCache.invalidate()
    }

    @Test
    fun pickerRejectsExternalUrisMissingOrAmbiguousData() {
        for (data in listOf(
            Bundle(),
            Bundle().apply { putParcelable("image", Uri.parse("content://someone.else/secret")) },
            Bundle().apply { putParcelable("image", Uri.parse("content://${ImageStagingClient.AUTHORITY}/shared/bad")) },
            Bundle().apply { putParcelable("image", Uri.parse("content://com.leaf.hyperdragshare.codex.share/shared/12345678-1234-1234-1234-123456789abc.png")) },
            Bundle().apply { putString("text", "x"); putParcelable("image", Uri.parse("file:///invalid")) },
        )) {
            assertTrue(runCatching { MoreTargets.create(context, data) }.isFailure)
        }
    }

    @Test
    fun pickerIsOneShotExplicitAndTransfersPrivateImageBeforePublication() {
        val image = Uri.parse("content://${ImageStagingClient.AUTHORITY}/shared/12345678-1234-1234-1234-123456789abc.png")
        val pending = MoreTargets.create(context, Bundle().apply { putParcelable("image", image) })
            .getParcelable("picker", PendingIntent::class.java)!!
        assertTrue(pending.isImmutable)
        pending.send()
        val app = org.robolectric.shadow.api.Shadow.extract<org.robolectric.shadows.ShadowApplication>(context)
        val sent = app.nextStartedActivity
        assertEquals(MoreTargetsActivity::class.java.name, sent.component?.className)
        assertEquals(image, sent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertTrue(runCatching { pending.send() }.exceptionOrNull() is PendingIntent.CanceledException)
    }
}
