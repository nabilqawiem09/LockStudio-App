package com.lockstudio.depth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap

// Makes and removes focus modes for scripts/device_test.py, without the photo picker.
class FocusProbe : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            "create" -> {
                FocusModes.create(context, intent.getStringExtra("name") ?: "Test")
                val picture = Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888)
                picture.eraseColor(intent.getIntExtra("colour", 0))
                DepthStore.save(context, DepthStore.Layers(picture, Bitmap.createBitmap(360, 800, Bitmap.Config.ARGB_8888)), newPicture = true)
                DepthStore.prefs(context).edit().putString(LockShortcutPolicy.key(false), "focus")
                    .putLong("revision", System.currentTimeMillis()).commit()
            }
            // [BARU] As a tap on a mode in LockStudio.
            "switch" -> FocusModes.switch(context, intent.getStringExtra("id"))
            "clear" -> {
                FocusModes.list(context).forEach { FocusModes.delete(context, it.id) }
                DepthStore.prefs(context).edit().remove(LockShortcutPolicy.key(false)).commit()
            }
        }
    }
}
