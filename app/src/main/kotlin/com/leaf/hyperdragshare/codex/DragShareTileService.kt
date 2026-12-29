package com.leaf.hyperdragshare.codex

import android.content.Intent
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class DragShareTileService : TileService() {
    private var updates: Job? = null
    private var enabled: Boolean? = null
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { refresh() }
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            if (updates != null) refresh()
        }
    }

    override fun onStartListening() {
        super.onStartListening()
        if (updates != null) return
        contentResolver.registerContentObserver(DragShareSettings.settingsUri(), false, observer)
        enabled = AccessibilityRuntimeStatus.isServiceEnabled(this)
        refresh()
        updates = CoroutineScope(Dispatchers.Main.immediate).launch {
            combine(
                AccessibilityRuntimeStatus.observeServiceSwitch(applicationContext),
                AccessibilityRuntimeStatus.input,
            ) { configured, _ -> configured }.collect {
                enabled = it
                refresh()
            }
        }
    }

    override fun onStopListening() {
        stopUpdates()
        super.onStopListening()
    }

    override fun onDestroy() {
        stopUpdates()
        super.onDestroy()
    }

    private fun stopUpdates() {
        updates?.cancel() ?: return
        updates = null
        contentResolver.unregisterContentObserver(observer)
        handler.removeCallbacks(expire)
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        enabled = AccessibilityRuntimeStatus.isServiceEnabled(this)
        if (enabled == false || !AccessibilityRuntimeStatus.input.value.connected) {
            openServiceSettings()
            return
        }
        DragShareSettings.setPause(this, !DragShareSettings.readLocal(this).isPaused())
        // A delayed unlock can finish after the shade has already stopped listening.
        if (updates != null) refresh()
    }

    private fun openServiceSettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            TileServiceCompat.startActivityAndCollapse(
                this, PendingIntentActivityWrapper(this, 0, intent, 0, false),
            )
        }.onFailure { openAccessibilitySettings(this) }
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val settings = DragShareSettings.readLocal(this)
        val now = System.currentTimeMillis()
        val paused = settings.isPaused(now)
        handler.removeCallbacks(expire)
        if (paused) handler.postDelayed(expire, settings.pauseUntilMillis - now)
        val connected = AccessibilityRuntimeStatus.input.value.connected
        tile.state = if (enabled != false && connected && !paused) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile_title)
        tile.subtitle = when {
            enabled == false -> "无障碍已关闭 · 点按设置"
            !connected -> "服务未连接 · 点按检查"
            paused -> "已暂停 · 点按恢复"
            else -> "点按暂停 15 分钟"
        }
        tile.updateTile()
    }
}
