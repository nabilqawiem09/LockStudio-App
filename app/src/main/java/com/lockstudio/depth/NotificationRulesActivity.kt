package com.lockstudio.depth

import android.app.AlertDialog
import android.content.Intent
import android.view.WindowManager
import android.os.Bundle

/** [BARU] Order, important people and apps, text hidden per app, and the optional history. */
class NotificationRulesActivity : StudioPage() {
    private var history = false
    private var past: List<PastNotification>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) // Past messages stay out of the recent apps picture.
    }
    override fun onStop() { super.onStop(); past = null }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (history) { history = false; refresh(); top() } else @Suppress("DEPRECATION") super.onBackPressed() }

    override fun build() { if (history) history() else rules() }

    private fun rules() {
        title(t("Peraturan notifikasi", "Notification rules"), t("Untuk skrin kunci LockStudio sahaja. Notifikasi Android sendiri tidak diubah atau dipadam.",
            "For the LockStudio lock screen only. Android's own notifications are not changed or removed."))
        val rules = NotificationRules.read(prefs)
        val order = section(t("Susunan", "Order"))
        val modes = listOf(NotificationRules.ALL, NotificationRules.FIRST, NotificationRules.ONLY)
        val names = listOf(t("Terbaru dahulu", "Newest first"), t("Yang penting dahulu", "Important first"), t("Yang penting sahaja", "Important only"))
        row(order, t("Apa yang ditunjukkan", "What is shown"), names[modes.indexOf(rules.mode)]) {
            choose(t("Apa yang ditunjukkan", "What is shown"), names, modes.indexOf(rules.mode)) { prefs.edit().putString(NotificationRules.MODE_KEY, modes[it]).apply(); refresh() }
        }
        if (rules.mode != NotificationRules.ALL && rules.priorityApps.isEmpty() && rules.people.isEmpty())
            note(t("Pilih orang atau aplikasi penting di bawah. Panggilan, penggera dan navigasi sentiasa dikira penting.",
                "Choose important people or apps below. Calls, alarms and navigation always count as important."), order)
        val who = section(t("Penting", "Important"))
        row(who, t("Orang penting", "Important people"), rules.people.sorted().joinToString(", ").ifEmpty { t("Belum ada", "None yet") }) { people(rules.people) }
        row(who, t("Aplikasi penting", "Important apps"), count(rules.priorityApps.size)) { apps(t("Aplikasi penting", "Important apps"), NotificationRules.APPS_KEY) }
        val private = section(t("Privasi", "Privacy"))
        row(private, t("Sembunyikan isi untuk aplikasi", "Hide the text of apps"), count(rules.privateApps.size)) { apps(t("Tunjuk nama aplikasi sahaja", "Show the app name only"), NotificationRules.PRIVATE_KEY) }
        row(private, t("Jangan tunjuk aplikasi ini", "Never show these apps"), count(LockAppPrivacy.hidden(prefs).size)) { apps(t("Sembunyikan notifikasi, bunyi LockStudio dan media", "Hide notifications, LockStudio sounds and media"), "hidden_notification_apps") }
        val past = section(t("Sejarah", "History"))
        val days = listOf(0, 1, 3, 7)
        fun name(d: Int) = when (d) { 0 -> t("Mati", "Off"); 1 -> t("1 hari", "1 day"); else -> t("$d hari", "$d days") }
        row(past, t("Simpan sejarah", "Keep a history"), name(NotificationHistory.days(this))) {
            choose(t("Simpan sejarah", "Keep a history"), days.map(::name), days.indexOf(NotificationHistory.days(this))) { NotificationHistory.setDays(this, days[it]); refresh() }
        }
        note(t("Disimpan dalam telefon ini sahaja, tidak masuk backup atau laporan, dan hanya boleh dibaca selepas unlock. Mati asalnya; mematikannya memadam semua.",
            "Kept on this phone only, never in a backup or report, and readable only after unlocking. Off by default; turning it off deletes everything."), past)
        if (NotificationHistory.days(this) > 0) row(past, t("Lihat sejarah", "See the history")) { history = true; refresh(); top() }
    }

    private fun count(n: Int) = if (n == 0) t("Tiada", "None") else t("$n aplikasi", "$n apps")

    private fun people(chosen: Set<String>) {
        fun save(next: Set<String>) { prefs.edit().putStringSet(NotificationRules.PEOPLE_KEY, next).apply(); refresh() }
        val full = chosen.size >= NotificationRulesPolicy.MAX_PEOPLE
        // Names as the chat apps write them right now, so that a tap is enough.
        val recent = LockNotificationService.entries(this).filter { it.chatIdentity != null }
            .map { NotificationRulesPolicy.name(it.conversationTitle.ifBlank { it.latestSender.ifBlank { it.title } }) }
            .filter { n -> n.isNotEmpty() && chosen.none { it.equals(n, true) } }.distinct().take(12)
        val add = { name: String -> NotificationRulesPolicy.name(name).takeIf { it.isNotEmpty() }?.let { save(chosen + it) }; Unit }
        val items = mutableListOf<Pair<String, () -> Unit>>()
        if (!full) {
            items += t("Taip nama…", "Type a name…") to { ask(t("Nama seperti dalam chat", "Name as in the chat"), "", t("Contoh: Mak", "For example: Mum"), NotificationRulesPolicy.NAME_LENGTH, done = add) }
            recent.forEach { n -> items += (t("Tambah ", "Add ") + n) to { add(n) } }
        }
        chosen.sorted().forEach { n -> items += (t("Buang ", "Remove ") + n) to { save(chosen - n) } }
        menu(t("Orang penting", "Important people"), *items.toTypedArray())
    }

    private fun apps(title: String, key: String) {
        work({
            val chosen = prefs.getStringSet(key, emptySet()).orEmpty()
            val launcher = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            val known = (launcher + LockNotificationService.notificationApps(this)).filter { it.first != packageName }.distinctBy { it.first }
            chosen to (known + chosen.filter { c -> known.none { it.first == c } }.map { it to it })
                .sortedWith(compareBy({ it.first !in chosen }, { it.second.lowercase() }))
        }) { result ->
            val (chosen, apps) = result.getOrNull() ?: return@work
            val next = chosen.toMutableSet()
            AlertDialog.Builder(this).setTitle(title)
                .setMultiChoiceItems(apps.map { it.second }.toTypedArray(), BooleanArray(apps.size) { apps[it].first in chosen }) { _, i, on -> if (on) next += apps[i].first else next -= apps[i].first }
                .setPositiveButton(android.R.string.ok) { _, _ -> prefs.edit().putStringSet(key, next.toSet()).apply(); refresh() }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
    }

    private fun history() {
        title(t("Sejarah notifikasi", "Notification history"))
        val list = past
        if (list == null) {
            note(t("Membuka…", "Opening…"))
            NotificationHistory.read(this) { items -> runOnUiThread { if (!isDestroyed && history) { past = items; refresh() } } }
            return
        }
        if (list.isEmpty()) { note(t("Belum ada apa-apa.", "Nothing here yet.")); return }
        val time = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
        val date = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
        list.take(200).groupBy { date.format(java.util.Date(it.at)) }.forEach { (day, items) ->
            val block = section(day)
            for (n in items) row(block, n.title.ifBlank { n.app }, (if (n.title.isBlank()) "" else n.app + " · ") + time.format(java.util.Date(n.at)) +
                if (n.body.isBlank()) "" else "\n" + n.body.take(160)) {
                menu(n.app, t("Buka aplikasi", "Open the app") to {
                        packageManager.getLaunchIntentForPackage(n.pkg)?.let { runCatching { startActivity(it) } } ?: say(t("Aplikasi tidak boleh dibuka.", "The app cannot be opened.")); Unit },
                    t("Padam ini", "Delete this") to { forget { it == n } },
                    t("Padam semua daripada ${n.app}", "Delete all from ${n.app}") to { forget { it.pkg == n.pkg } })
            }
        }
        val end = section(t("Kawalan", "Control"))
        row(end, t("Padam semua sejarah", "Delete the whole history")) {
            confirm(t("Padam semua sejarah?", "Delete the whole history?"), "", t("Padam", "Delete")) { forget { true } }
        }
    }
    private fun forget(match: (PastNotification) -> Boolean) = NotificationHistory.remove(this, match) { runOnUiThread { past = null; refresh() } }
}
