package com.lockstudio.depth

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Shows which focus mode is on, and opens the list. */
class FocusTile : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val active = FocusModes.active(this)
        tile.state = if (active != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.focus_tile)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = active?.name ?: if (StudioLocale.ms(this)) "Biasa" else "Normal"
        tile.updateTile()
    }

    override fun onClick() = if (isLocked) unlockAndRun { open() } else open()

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        val intent = Intent(this, FocusModesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else @Suppress("DEPRECATION") startActivityAndCollapse(intent)
    }
}
