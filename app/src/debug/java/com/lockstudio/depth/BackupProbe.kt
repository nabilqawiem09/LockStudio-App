package com.lockstudio.depth

import android.content.BroadcastReceiver
import android.content.Context
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import java.io.File

// Lets scripts/device_test.py exercise the backup without the system file picker.
class BackupProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val file = File(context.cacheDir, "probe.zip")
        when (intent.action) {
            "save" -> file.outputStream().use { FullBackup.write(context, it) }
            "restore" -> file.inputStream().use { FullBackup.restore(context, it) }
            "release" -> DepthStore.prefs(context).edit().putInt("diagnose_release", intent.getIntExtra("ms", 1500)).commit()
            // As on a phone, where Android's own lock screen and the Home screen have their own wallpapers.
            "wallpapers" -> for ((which, key) in listOf(WallpaperManager.FLAG_SYSTEM to "home", WallpaperManager.FLAG_LOCK to "lock")) {
                val picture = Bitmap.createBitmap(540, 1200, Bitmap.Config.ARGB_8888).apply { eraseColor(intent.getIntExtra(key, 0)) }
                WallpaperManager.getInstance(context).setBitmap(picture, null, true, which)
            }
        }
    }
}
