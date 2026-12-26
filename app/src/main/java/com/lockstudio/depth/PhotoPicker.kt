package com.lockstudio.depth

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import android.provider.MediaStore

// Every picture, GIF and video chooser opens the phone's photo grid, not the file browser.
// The picker only lends the chosen item for a while, so callers copy it into the app's own
// files straight away and never keep the address.
internal object PhotoPicker {
    const val IMAGE = "image/*"
    const val GIF = "image/gif"
    const val VIDEO = "video/*"

    // Best first. The file browser is only for a phone with neither a photo picker nor a gallery.
    private fun intents(type: String): List<Intent> {
        val album = if (type == VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        return listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType(type) else null,
            Intent(Intent.ACTION_PICK).setDataAndType(album, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            Intent(Intent.ACTION_OPEN_DOCUMENT).setType(type).addCategory(Intent.CATEGORY_OPENABLE)
        )
    }

    /** False when nothing on the phone can choose this kind of item. */
    fun open(activity: Activity, type: String, request: Int): Boolean {
        for (intent in intents(type)) {
            try {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(intent, request)
                return true
            } catch (_: ActivityNotFoundException) {
            } catch (_: SecurityException) {
            }
        }
        return false
    }
}
