package com.whitekid.xsearch

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Quick Settings tile: pull down the notification shade, tap x-search, start searching. */
class XSearchTile : TileService() {

    override fun onStartListening() {
        qsTile?.let { it.state = Tile.STATE_ACTIVE; it.updateTile() }
    }

    override fun onClick() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("xsearch://search"))
            .setClass(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}
