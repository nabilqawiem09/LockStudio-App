package com.lockstudio.depth

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.os.Build
import android.widget.Button
import android.widget.LinearLayout
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/** [BARU] Makes, orders and explains the routines that turn focus modes on by themselves. */
class RoutinesActivity : StudioPage() {
    private var draft: Routine? = null
    private val dayNames get() = if (StudioLocale.ms(this)) listOf("Isn", "Sel", "Rab", "Kha", "Jum", "Sab", "Ahd")
        else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    override fun build() { draft?.let(::editor) ?: overview() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (draft == null) { @Suppress("DEPRECATION") super.onBackPressed() } else { draft = null; refresh(); top() }
    }

    private fun modeName(id: String) = if (id.isEmpty()) t("Biasa", "Normal")
        else FocusModes.list(this).firstOrNull { it.id == id }?.name ?: t("Mod sudah dipadam", "Mode was deleted")

    private fun overview() {
        title(t("Rutin automatik", "Routines"), t(
            "Rutin menghidupkan mod fokus apabila semua syaratnya dipenuhi, dan kembali ke mod asal apabila syarat tamat. Jika kau tukar mod sendiri, pilihan kau kekal sampai rutin itu tamat.",
            "A routine turns on a focus mode while all its conditions hold, and goes back to the earlier mode when they end. If you change the mode yourself, your choice stays until that routine ends."))
        val routines = RoutineEngine.list(this)
        val modes = FocusModes.list(this)
        val main = section(t("Kawalan", "Control"))
        toggle(main, t("Benarkan rutin", "Allow routines"), RoutineEngine.on(this)) {
            prefs.edit().putBoolean(RoutineEngine.ON, it).apply(); RoutineEngine.sync(this)
        }
        if (modes.isEmpty()) row(main, t("Buat mod fokus dahulu", "Create a focus mode first"),
            t("Rutin perlukan sekurang-kurangnya satu mod", "Routines need at least one mode")) { startActivity(Intent(this, FocusModesActivity::class.java)) }
        val running = RoutineEngine.running(this)
        val overruled = RoutineEngine.overruled(this)
        if (routines.isNotEmpty()) {
            val list = section(t("Rutin, keutamaan dari atas", "Routines, first one wins"))
            routines.forEachIndexed { i, r ->
                val winner = routines.take(i).firstOrNull { RoutinePolicy.conflict(it, r) }
                val status = when {
                    !r.enabled -> t("Dimatikan", "Off")
                    r.id == running -> t("Sedang berjalan", "Running now")
                    r.id == overruled -> t("Diganti oleh pilihan kau, sambung kali seterusnya", "Overruled by your choice until next time")
                    winner != null -> t("${winner.name} didahulukan jika bertindih", "${winner.name} goes first when both apply")
                    else -> ""
                }
                row(list, r.name, listOf(modeName(r.mode) + " · " + conditions(r), status).filter { it.isNotEmpty() }.joinToString("\n")) { options(r, i, routines) }
            }
        }
        accentButton(t("Rutin baharu", "New routine")) {
            if (routines.size >= RoutinePolicy.LIMIT) say(t("Paling banyak ${RoutinePolicy.LIMIT} rutin.", "At most ${RoutinePolicy.LIMIT} routines."))
            else templates()
        }
        val events = RoutineEngine.history(this)
        if (events.isNotEmpty()) {
            val past = section(t("Sejarah", "History"))
            val format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
            note(events.take(12).joinToString("\n") { e ->
                format.format(Date(e.at)) + "  " + when (e.kind) {
                    "on" -> t("${e.routine} hidup", "${e.routine} started")
                    "off" -> t("${e.routine} tamat", "${e.routine} ended")
                    else -> t("${e.routine} diganti dengan tangan", "${e.routine} overruled by hand")
                } + " → " + e.mode.ifEmpty { t("Biasa", "Normal") }
            }, past)
            row(past, t("Kosongkan sejarah", "Clear history")) { RoutineEngine.clearHistory(this); refresh() }
        }
    }

    private fun accentButton(text: String, action: () -> Unit) = root.addView(Button(this).apply {
        this.text = text; textSize = 16f; typeface = FlowUi.medium
        setTextColor(FlowUi.onAccent(context)); background = getDrawable(R.drawable.flow_button_accent)
        setOnClickListener { action() }
    }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })

    private fun options(r: Routine, index: Int, all: List<Routine>) {
        fun save(list: List<Routine>) { RoutineEngine.save(this, list); refresh() }
        fun moved(to: Int) = all.toMutableList().apply { add(to, removeAt(index)) }
        menu(r.name,
            t("Ubah", "Edit") to { draft = r; refresh(); top() },
            (if (r.enabled) t("Matikan", "Turn off") else t("Hidupkan", "Turn on")) to { save(all.map { if (it.id == r.id) it.copy(enabled = !it.enabled) else it }) },
            if (index > 0) t("Naikkan keutamaan", "Move up") to { save(moved(index - 1)) } else null,
            if (index < all.size - 1) t("Turunkan keutamaan", "Move down") to { save(moved(index + 1)) } else null,
            t("Padam", "Delete") to { confirm(t("Padam ${r.name}?", "Delete ${r.name}?"),
                t("Mod fokusnya tidak dipadam.", "Its focus mode stays."), t("Padam", "Delete")) { save(all.filter { it.id != r.id }) } })
    }

    private fun templates() {
        fun make(ms: String, en: String, change: (Routine) -> Routine): Pair<String, () -> Unit> = t(ms, en).let { name ->
            name to {
                // A mode with the same name as the template is the likely choice.
                val modes = FocusModes.list(this)
                val mode = modes.firstOrNull { it.name.equals(ms, true) || it.name.equals(en, true) } ?: modes.firstOrNull()
                draft = change(Routine(UUID.randomUUID().toString(), name, mode?.id.orEmpty())); refresh(); top()
            }
        }
        menu(t("Mula dengan", "Start with"),
            make("Tidur", "Sleep") { it.copy(from = 23 * 60, to = 7 * 60, notices = 1) },
            make("Kerja", "Work") { it.copy(days = 31, from = 9 * 60, to = 18 * 60) },
            make("Memandu", "Driving") { it.copy(notices = 1) },
            make("Mengecas", "Charging") { it.copy(charging = Routine.CHARGING) },
            make("Jimat bateri", "Battery saver") { it.copy(batteryBelow = 20, charging = Routine.ON_BATTERY) },
            make("Muzik", "Music") { it.copy(headphones = true) },
            make("Jangan ganggu", "Do not disturb") { it.copy(dnd = true) },
            make("Kosong", "Blank") { it })
    }

    private fun conditions(r: Routine): String {
        val out = mutableListOf<String>()
        if (r.days != 127) out += when (r.days) {
            31 -> t("Isnin hingga Jumaat", "Monday to Friday"); 96 -> t("Hujung minggu", "Weekends")
            else -> dayNames.filterIndexed { i, _ -> r.days shr i and 1 == 1 }.joinToString(" ").ifEmpty { t("Tiada hari", "No days") }
        }
        if (r.timed) out += clock(r.from) + " – " + clock(r.to)
        if (r.charging == Routine.CHARGING) out += t("Mengecas", "Charging")
        if (r.charging == Routine.ON_BATTERY) out += t("Tidak mengecas", "Not charging")
        if (r.batteryBelow > 0) out += t("Bateri ${r.batteryBelow}% ke bawah", "Battery at ${r.batteryBelow}% or less")
        if (r.saver) out += t("Penjimat bateri", "Battery saver")
        if (r.dnd) out += t("Jangan ganggu", "Do not disturb")
        if (r.headphones) out += t("Fon kepala", "Headphones")
        if (r.bluetooth.isNotEmpty()) out += r.bluetoothName.ifEmpty { "Bluetooth" }
        return out.joinToString(" · ").ifEmpty { t("Tiada syarat lagi", "No condition yet") }
    }

    private fun editor(r: Routine) {
        fun set(next: Routine) { draft = next; refresh() }
        title(r.name, t("Semua syarat yang dipilih mesti dipenuhi serentak.", "All chosen conditions must hold at the same time."))
        val basic = section(t("Asas", "Basics"))
        row(basic, t("Nama", "Name"), r.name) {
            ask(t("Nama", "Name"), r.name, t("Contoh: Tidur", "For example: Sleep"), FocusModePolicy.NAME_LENGTH) { v ->
                FocusModePolicy.name(v).takeIf { it.isNotEmpty() }?.let { set(r.copy(name = it)) }
            }
        }
        row(basic, t("Mod yang dihidupkan", "Mode to turn on"), modeName(r.mode)) {
            val modes = FocusModes.list(this)
            choose(t("Mod yang dihidupkan", "Mode to turn on"), listOf(t("Biasa", "Normal")) + modes.map { it.name },
                if (r.mode.isEmpty()) 0 else modes.indexOfFirst { it.id == r.mode } + 1) { set(r.copy(mode = if (it == 0) "" else modes[it - 1].id)) }
        }
        val notices = listOf(t("Ikut tetapan biasa", "Keep my setting"), t("Yang penting sahaja", "Important only"), t("Sembunyikan semua", "Hide all"))
        row(basic, t("Notifikasi pada lockscreen", "Notifications on the lock screen"), notices[r.notices]) {
            choose(t("Notifikasi pada lockscreen", "Notifications on the lock screen"), notices, r.notices) { set(r.copy(notices = it)) }
        }
        val time = section(t("Masa", "Time"))
        row(time, t("Hari", "Days"), if (r.days == 127) t("Setiap hari", "Every day") else dayNames.filterIndexed { i, _ -> r.days shr i and 1 == 1 }.joinToString(" ")) {
            var days = r.days
            AlertDialog.Builder(this).setTitle(t("Hari", "Days"))
                .setMultiChoiceItems(dayNames.toTypedArray(), BooleanArray(7) { days shr it and 1 == 1 }) { _, i, on -> days = if (on) days or (1 shl i) else days and (1 shl i).inv() }
                .setPositiveButton(android.R.string.ok) { _, _ -> if (days == 0) say(t("Pilih sekurang-kurangnya satu hari.", "Choose at least one day.")) else set(r.copy(days = days)) }
                .setNegativeButton(android.R.string.cancel, null).show()
        }
        toggle(time, t("Pada waktu tertentu", "Only between certain hours"), r.timed) { set(if (it) r.copy(from = 22 * 60, to = 6 * 60) else r.copy(from = -1, to = -1)) }
        if (r.timed) {
            row(time, t("Mula", "From"), clock(r.from)) { time(r.from) { set(r.copy(from = it)) } }
            row(time, t("Tamat", "Until"), clock(r.to) + if (r.to <= r.from) t(" (esok)", " (next day)") else "") { time(r.to) { set(r.copy(to = it)) } }
        }
        val phone = section(t("Keadaan telefon", "Phone state"))
        val power = listOf(t("Tidak kisah", "Either way"), t("Mengecas", "Charging"), t("Tidak mengecas", "Not charging"))
        row(phone, t("Pengecasan", "Charging"), power[r.charging]) { choose(t("Pengecasan", "Charging"), power, r.charging) { set(r.copy(charging = it)) } }
        val levels = listOf(0, 10, 15, 20, 30, 40, 50)
        fun level(v: Int) = if (v == 0) t("Tidak kisah", "Any level") else t("$v% ke bawah", "$v% or less")
        row(phone, t("Tahap bateri", "Battery level"), level(r.batteryBelow)) { choose(t("Tahap bateri", "Battery level"), levels.map(::level), levels.indexOf(r.batteryBelow)) { set(r.copy(batteryBelow = levels[it])) } }
        toggle(phone, t("Penjimat bateri hidup", "Battery saver is on"), r.saver) { set(r.copy(saver = it)) }
        toggle(phone, t("Jangan ganggu hidup", "Do not disturb is on"), r.dnd) { set(r.copy(dnd = it)) }
        toggle(phone, t("Fon kepala bersambung", "Headphones are connected"), r.headphones) { set(r.copy(headphones = it)) }
        row(phone, t("Peranti Bluetooth bersambung", "Bluetooth device is connected"), r.bluetoothName.ifEmpty { t("Tiada", "None") }) { bluetooth(r) }
        accentButton(t("Simpan", "Save")) { save(r) }
    }

    private fun save(r: Routine) {
        if (!r.conditional) { say(t("Pilih sekurang-kurangnya satu syarat.", "Choose at least one condition.")); return }
        val all = RoutineEngine.list(this)
        val next = if (all.any { it.id == r.id }) all.map { if (it.id == r.id) r else it } else all + r
        RoutineEngine.save(this, next)
        draft = null; refresh(); top()
        next.firstOrNull { it.id != r.id && RoutinePolicy.conflict(it, r) }?.let {
            say(t("Rutin ini boleh bertindih dengan ${it.name}. Yang di atas didahulukan.", "This can overlap with ${it.name}. The upper one goes first."))
        }
    }

    private fun bluetooth(r: Routine) {
        if (!NamedBattery.allowed(this)) {
            if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
            return
        }
        val devices = RoutineEngine.devices(this)
        if (devices.isEmpty()) { say(t("Tiada peranti berpasangan, atau Bluetooth dimatikan.", "No paired devices, or Bluetooth is off.")); return }
        choose(t("Peranti Bluetooth", "Bluetooth device"), listOf(t("Tiada", "None")) + devices.map { it.second },
            devices.indexOfFirst { it.first == r.bluetooth } + 1) {
            val d = devices.getOrNull(it - 1)
            draft = r.copy(bluetooth = d?.first.orEmpty(), bluetoothName = d?.second.orEmpty()); refresh()
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (NamedBattery.allowed(this)) draft?.let(::bluetooth)
        else say(t("Tanpa kebenaran Bluetooth, syarat ini tidak boleh digunakan.", "Without the Bluetooth permission this condition cannot be used."))
    }
}
