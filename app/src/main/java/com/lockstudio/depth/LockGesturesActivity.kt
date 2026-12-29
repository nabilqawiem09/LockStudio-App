package com.lockstudio.depth

import android.content.Intent

/** [BARU] Chooses what gestures on the lock screen do, and pocket mode. */
class LockGesturesActivity : StudioPage() {
    override fun build() {
        title(t("Gesture", "Gestures"), t("Untuk bahagian kosong wallpaper pada lockscreen. Butang, kad dan widget kekal dengan sentuhan sendiri, dan leret ke atas tetap membuka kunci.",
            "For the empty wallpaper of the lock screen. Buttons, cards and widgets keep their own touches, and swiping up still unlocks."))
        val list = section(t("Sentuhan", "Touches"))
        for (g in LockGesture.entries) row(list, name(g), LockGestureReader.label(this, LockGestureReader.action(this, g))) { pick(g) }
        note(t("Leret sisi bermula jauh sedikit dari tepi skrin, kerana tepi milik gesture Kembali Android.",
            "Start side swipes a little away from the edge, because the edge belongs to Android's Back gesture."), list)
        val used = LockGesture.entries.map { LockGestureReader.action(this, it) }.filter { it != "none" }
        used.groupingBy { it }.eachCount().filter { it.value > 1 }.keys.forEach {
            note(t("“${LockGestureReader.label(this, it)}” dipilih untuk lebih daripada satu gesture.", "“${LockGestureReader.label(this, it)}” is chosen for more than one gesture."), list)
        }
        val pocket = section(t("Mod poket", "Pocket mode"))
        if (!PocketGuard.available(this)) note(t("Telefon ini tiada sensor jarak.", "This phone has no proximity sensor."), pocket)
        else {
            toggle(pocket, t("Abaikan sentuhan dalam poket", "Ignore touches in a pocket"), PocketGuard.KEY, false)
            note(t("Jika skrin menyala semasa sensor di atas skrin tertutup, sentuhan diabaikan dan skrin padam semula selepas 6 saat. Cap jari dan PIN Android kekal berfungsi. Jika sensor tersekat 3 kali berturut-turut, mod ini berehat 2 minit.",
                "If the screen comes on while the sensor above it is covered, touches are ignored and the screen goes off after 6 seconds. Android's fingerprint and PIN keep working. If the sensor stays covered 3 times in a row, this pauses for 2 minutes."), pocket)
        }
        row(section(t("Set semula", "Reset")), t("Kembali ke gesture asal", "Back to the original gestures")) {
            prefs.edit().apply { LockGesture.entries.forEach { remove(it.key) } }.apply(); refresh()
        }
    }

    private fun name(g: LockGesture) = when (g) {
        LockGesture.DOUBLE_TAP -> t("Ketik dua kali", "Double tap")
        LockGesture.HOLD -> t("Tekan lama", "Touch and hold")
        LockGesture.LEFT -> t("Leret ke kiri", "Swipe left")
        LockGesture.RIGHT -> t("Leret ke kanan", "Swipe right")
    }

    private fun pick(g: LockGesture) {
        val ids = LockGesturePolicy.actions
        val current = LockGestureReader.action(this, g)
        fun save(id: String) { prefs.edit().putString(g.key, id).apply(); refresh() }
        val unlock = t(" (perlu unlock)", " (needs unlock)")
        choose(name(g), ids.map { LockGestureReader.label(this, it) + if (it in LockGesturePolicy.afterUnlock) unlock else "" } + (t("Aplikasi lain…", "Another app…")),
            ids.indexOf(current).let { if (it < 0) ids.size else it }) { i ->
            if (i < ids.size) { save(ids[i]); return@choose }
            work({
                packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { "app:" + it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                    .filter { it.first != "app:$packageName" && LockShortcutPolicy.appPackage(it.first) != null }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
            }) { result ->
                val apps = result.getOrNull().orEmpty()
                choose(t("Pilih aplikasi", "Choose an app"), apps.map { it.second }, apps.indexOfFirst { it.first == current }) { save(apps[it].first) }
            }
        }
    }
}
