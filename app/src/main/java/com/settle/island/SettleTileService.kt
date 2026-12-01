package com.settle.island

import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class SettleTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        syncTile()
    }

    override fun onClick() {
        super.onClick()
        val sp = Prefs.sp(this)
        val next = !sp.getBoolean("enabled", true)
        sp.edit().putBoolean("enabled", next).apply()
        syncTile()
    }

    private fun syncTile() {
        val tile = qsTile ?: return
        val enabled = Prefs.sp(this).getBoolean("enabled", true)
        tile.state = if (enabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "SettleIsland"
        if (Build.VERSION.SDK_INT >= 29) {
            tile.subtitle = if (enabled) "Active" else "Paused"
        }
        tile.icon = Icon.createWithResource(this, android.R.drawable.ic_media_play)
        tile.updateTile()
    }

    companion object {
        fun requestSync(c: Context) {
            try {
                requestListeningState(c, ComponentName(c, SettleTileService::class.java))
            } catch (_: Throwable) {}
        }
    }
}
