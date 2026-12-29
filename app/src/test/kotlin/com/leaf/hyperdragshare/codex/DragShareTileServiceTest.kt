package com.leaf.hyperdragshare.codex

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowLooper.shadowMainLooper
import org.robolectric.shadows.ShadowService
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [DragShareTileServiceTest.SystemTile::class])
class DragShareTileServiceTest {
    // Robolectric 4.14's built-in tile shadow omits ShadowService, which breaks onDestroy().
    @Implements(TileService::class)
    class SystemTile : ShadowService() {
        private val tile = Shadow.newInstanceOf(Tile::class.java)
        var page: PendingIntent? = null
        var legacyPage: Intent? = null

        @Implementation fun getQsTile(): Tile = tile
        @Implementation fun isLocked() = false
        @Implementation(maxSdk = 33)
        fun startActivityAndCollapse(intent: Intent) {
            legacyPage = intent
        }

        @Implementation(minSdk = 34)
        fun startActivityAndCollapse(pendingIntent: PendingIntent) {
            page = pendingIntent
        }
    }

    private val app = RuntimeEnvironment.getApplication()
    private val lifecycle = Robolectric.buildService(DragShareTileService::class.java).create()
    private val service = lifecycle.get()
    private val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES

    private fun start(enabled: Boolean, connected: Boolean) {
        val component = ComponentName(app, DragShareAccessibilityService::class.java)
        Settings.Secure.putString(app.contentResolver, key, if (enabled) component.flattenToString() else "other/.Other")
        AccessibilityRuntimeStatus.setConnected(connected)
        service.onStartListening()
        shadowMainLooper().idle()
    }

    @After
    fun tearDown() {
        service.onStopListening()
        lifecycle.destroy()
        AccessibilityRuntimeStatus.setConnected(false)
        shadowMainLooper().idle()
    }

    @Test
    fun offUsesTheSystemSettingWithoutEnablingAnythingOrChangingPause() {
        DragShareSettings.setPause(app, true)
        val deadline = DragShareSettings.readLocal(app).pauseUntilMillis
        start(enabled = false, connected = false)
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertTrue(service.qsTile.subtitle.toString().contains("已关闭"))
        service.onClick()
        val settingsPage = if (Build.VERSION.SDK_INT >= 34) {
            val pending = Shadow.extract<SystemTile>(service).page!!
            assertTrue(pending.isImmutable)
            shadowOf(pending).savedIntent
        } else {
            Shadow.extract<SystemTile>(service).legacyPage!!
        }
        assertEquals(Settings.ACTION_ACCESSIBILITY_SETTINGS, settingsPage.action)
        assertEquals(deadline, DragShareSettings.readLocal(app).pauseUntilMillis)
        assertEquals("other/.Other", Settings.Secure.getString(app.contentResolver, key))
    }

    @Test
    fun anEnabledButDisconnectedServiceOffersAConnectionCheck() {
        start(enabled = true, connected = false)
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertTrue(service.qsTile.subtitle.toString().contains("未连接"))
        service.onClick()
        assertFalse(DragShareSettings.readLocal(app).isPaused())
        assertEquals(true, AccessibilityRuntimeStatus.isServiceEnabled(app))
    }

    @Test
    fun listeningTileShowsTheSwitchTurningOffEvenBeforeUnbind() = runBlocking {
        start(enabled = true, connected = true)
        Settings.Secure.putString(app.contentResolver, key, "other/.Other")
        app.contentResolver.notifyChange(Settings.Secure.getUriFor(key), null)
        // The observer reads on Dispatchers.IO, then posts its result to the main looper.
        withTimeout(5_000L) {
            while (service.qsTile.state == Tile.STATE_ACTIVE) {
                delay(5)
                shadowMainLooper().idle()
            }
        }
        assertEquals(Tile.STATE_INACTIVE, service.qsTile.state)
        assertTrue(service.qsTile.subtitle.toString().contains("已关闭"))
        service.onClick()
        assertFalse(DragShareSettings.readLocal(app).isPaused())
    }

    @Test
    fun connectedTileTogglesPauseAndStopsWatchingWhenItIsHidden() {
        start(enabled = true, connected = true)
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
        service.onClick()
        assertTrue(DragShareSettings.readLocal(app).isPaused())
        assertTrue(service.qsTile.subtitle.toString().contains("已暂停"))
        service.onClick()
        assertFalse(DragShareSettings.readLocal(app).isPaused())
        assertEquals(Tile.STATE_ACTIVE, service.qsTile.state)
        assertNull(Shadow.extract<SystemTile>(service).page)
        assertNull(Shadow.extract<SystemTile>(service).legacyPage)
        assertNull(shadowOf(app).nextStartedActivity)
        service.onStopListening()
        assertNull(ReflectionHelpers.getField<Any?>(service, "updates"))
    }
}
