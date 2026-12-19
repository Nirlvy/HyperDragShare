package com.leaf.hyperdragshare.codex

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class DragShareTileService : TileService() {
    private val handler = Handler(Looper.getMainLooper())
    private val expire = Runnable { refresh() }
    private val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = refresh()
    }

    override fun onStartListening() {
        super.onStartListening()
        contentResolver.registerContentObserver(DragShareSettings.settingsUri(), false, observer)
        refresh()
    }

    override fun onStopListening() {
        contentResolver.unregisterContentObserver(observer)
        handler.removeCallbacks(expire)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        if (isLocked) unlockAndRun { toggle() } else toggle()
    }

    private fun toggle() {
        DragShareSettings.setPause(this, !DragShareSettings.readLocal(this).isPaused())
        refresh()
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val settings = DragShareSettings.readLocal(this)
        val now = System.currentTimeMillis()
        val paused = settings.isPaused(now)
        handler.removeCallbacks(expire)
        if (paused) handler.postDelayed(expire, settings.pauseUntilMillis - now)
        tile.state = if (paused) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
        tile.label = getString(R.string.tile_title)
        tile.subtitle = if (paused) "已暂停 · 点按恢复" else "点按暂停 15 分钟"
        tile.updateTile()
    }
}
