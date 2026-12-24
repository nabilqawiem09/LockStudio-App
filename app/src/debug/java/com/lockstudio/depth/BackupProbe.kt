package com.lockstudio.depth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.io.File

// Lets scripts/device_test.py exercise the backup without the system file picker.
class BackupProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val file = File(context.cacheDir, "probe.zip")
        when (intent.action) {
            "save" -> file.outputStream().use { FullBackup.write(context, it) }
            "restore" -> file.inputStream().use { FullBackup.restore(context, it) }
        }
    }
}
