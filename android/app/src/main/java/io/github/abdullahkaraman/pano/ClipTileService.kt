package io.github.abdullahkaraman.pano

import android.app.PendingIntent
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Hızlı ayar kutucuğu: dokununca panoyu Mac'e gönderir. */
class ClipTileService : TileService() {

    override fun onStartListening() {
        qsTile?.apply {
            state = if (BridgeService.isConnected) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            subtitle = getString(if (BridgeService.isConnected) R.string.connected_to_mac else R.string.tile_not_connected)
            updateTile()
        }
    }

    override fun onClick() {
        val intent = Intent(this, SendActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    }
}
