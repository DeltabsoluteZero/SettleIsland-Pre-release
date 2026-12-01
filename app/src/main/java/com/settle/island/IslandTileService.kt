package com.settle.island

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings shade tile to toggle SettleIsland on or off from anywhere. */
class IslandTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val sp = Prefs.sp(this)
        val next = !sp.getBoolean("enabled", true)
        sp.edit().putBoolean("enabled", next).apply()
        if (next) {
            try {
                NotificationListenerService.requestRebind(ComponentName(this, SettleIslandService::class.java))
            } catch (_: Exception) {}
        }
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val enabled = Prefs.sp(this).getBoolean("enabled", true)
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "SettleIsland"
        tile.subtitle = if (enabled) "Active" else "Paused"
        tile.updateTile()
    }
}
