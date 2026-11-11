package io.github.abdullahkaraman.pano

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Hızlı ayar kutucuğu: dokununca panoyu Mac'e gönderir. */
class ClipTileService : TileService() {

    companion object {
        private const val PREFS = "pano"
        private const val KEY_ADDED = "tile_added"

        /** Kurulum ekranı kutucuğun eklenip eklenmediğini buradan bilir. */
        fun isAdded(context: Context) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ADDED, false)

        fun setAdded(context: Context, added: Boolean) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ADDED, added).apply()
    }

    override fun onTileAdded() = setAdded(this, true)

    override fun onTileRemoved() = setAdded(this, false)

    override fun onStartListening() {
        setAdded(this, true)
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
