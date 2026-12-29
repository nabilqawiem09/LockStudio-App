package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog

/** [BARU] What the editor's preview pretends is happening. Samples only: nothing here reaches the real lock screen. */
internal enum class PreviewScene(private val ms: String, private val en: String, val cards: Int, val bar: String = "") {
    USUAL("Biasa (3 notifikasi)", "Usual (3 notifications)", NotificationStackPolicy.previewCount),
    QUIET("Tiada notifikasi", "No notifications", 0),
    MANY("Banyak notifikasi", "Many notifications", 8),
    MUSIC("Muzik dimainkan", "Music playing", 1, "media"),
    CALL("Panggilan aktif", "Active call", 1, "call"),
    CHARGING("Sedang mengecas", "Charging", 1, "charging"),
    NAVIGATION("Navigasi", "Navigation", 1, "navigation");

    fun label(malay: Boolean) = if (malay) ms else en

    companion object {
        /** Kept only while the app runs. */
        @Volatile var now = USUAL
        fun choose(a: Activity, changed: () -> Unit) {
            val malay = StudioLocale.ms(a)
            AlertDialog.Builder(a).setTitle(if (malay) "Contoh keadaan dalam pratonton" else "Sample situation in the preview")
                .setSingleChoiceItems(entries.map { it.label(malay) }.toTypedArray(), now.ordinal) { d, i -> d.dismiss(); now = entries[i]; changed() }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }
}
