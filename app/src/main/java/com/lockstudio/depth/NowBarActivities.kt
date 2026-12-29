package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences

/** [BARU] Every activity the Now Bar can show, in one list for the bar itself and all its settings. */
internal object NowBarActivities {
    const val ORDER = "now_bar_order"

    /** Id, Malay and English name, first the ones that matter most. */
    val list: List<Triple<String, String, String>> = listOf(
        Triple("call", "Panggilan", "Call"),
        Triple("navigation", "Navigasi", "Navigation"),
        Triple("external_timer", "Pemasa aplikasi", "App timer"),
        Triple("recording", "Rakaman", "Recording"),
        Triple("focus", "Fokus", "Focus"),
        Triple("countdown", "Kira detik", "Countdown"),
        Triple("prayer", "Waktu solat", "Prayer time"),
        Triple("media", "Muzik", "Music"),
        Triple("charging", "Pengecasan", "Charging"),
        Triple("progress", "Kemajuan aplikasi", "App progress"),
        Triple("alarm", "Penggera", "Alarm"),
        Triple("dnd", "Jangan ganggu", "Do not disturb"))
    private val ids = list.map { it.first }

    /** The user's order; an activity it does not name yet keeps its usual place among the others. */
    fun order(raw: String?): List<String> {
        val chosen = raw.orEmpty().split(",").filter { it in ids }.distinct().toMutableList()
        if (chosen.isEmpty()) return ids
        for ((i, id) in ids.withIndex()) if (id !in chosen) {
            val before = ids.take(i).lastOrNull { it in chosen }
            chosen.add(if (before == null) 0 else chosen.indexOf(before) + 1, id)
        }
        return chosen
    }

    /** A call always comes first. Without a chosen order the bar's own order stays. */
    fun <T> sort(items: List<T>, raw: String?, id: (T) -> String): List<T> {
        if (raw.isNullOrBlank()) return items
        val order = order(raw)
        return items.sortedBy { if (id(it) == "call") -1 else order.indexOf(id(it)).let { i -> if (i < 0) order.size else i } }
    }

    fun percent(progress: Int, max: Int, indeterminate: Boolean): Float =
        if (indeterminate || max <= 0 || progress !in 0..max) -1f else progress.toFloat() / max

    fun choose(a: Activity, p: SharedPreferences, changed: () -> Unit) {
        val ms = StudioLocale.ms(a)
        val order = order(p.getString(ORDER, null)).filter { it != "call" }
        val names = list.associate { it.first to if (ms) it.second else it.third }
        AlertDialog.Builder(a).setTitle(if (ms) "Ketik untuk letak paling atas" else "Tap to put first")
            .setItems(order.mapIndexed { i, id -> "${i + 1}. ${names[id]}" }.toTypedArray()) { _, i ->
                p.edit().putString(ORDER, (listOf(order[i]) + order.filterIndexed { j, _ -> j != i }).joinToString(",")).apply()
                changed(); choose(a, p, changed)
            }
            .setNeutralButton(if (ms) "Set semula" else "Reset") { _, _ -> p.edit().remove(ORDER).apply(); changed() }
            .setPositiveButton(if (ms) "Siap" else "Done", null).show()
    }
}
