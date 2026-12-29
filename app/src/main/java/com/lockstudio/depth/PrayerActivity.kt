package com.lockstudio.depth

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** [BARU] The prayer zone, today's table, small corrections, the Hijri date and the qibla. */
class PrayerActivity : StudioPage() {
    override fun build() {
        title(t("Waktu solat", "Prayer times"), t("Jadual rasmi JAKIM untuk zon kau, disimpan dalam telefon untuk sepanjang tahun.",
            "JAKIM's official table for your zone, kept on the phone for the whole year."))
        val zone = PrayerTimes.zone(this)
        val place = section(t("Zon", "Zone"))
        row(place, t("Zon solat", "Prayer zone"), zone?.let { PrayerZones.state(it.code) + " · " + it.code + "\n" + it.places } ?: t("Belum dipilih", "Not chosen")) { states() }
        row(place, t("Cari dari lokasi", "Find from location"), t("Sekali sahaja. Android menukar lokasi anggaran kepada nama daerah.", "Once only. Android turns the approximate location into a district name.")) { locate() }

        val table = PrayerTimes.table(this)
        val today = section(t("Hari ini", "Today"))
        val lines = PrayerTimes.lines(this)
        if (lines.isEmpty()) note(PrayerTimes.missing(this), today) else {
            val hijri = PrayerTimes.hijri(this)
            if (hijri != null) note("${hijri.first} ${hijri.second} ${hijri.third}H", today)
            lines.forEachIndexed { i, (name, at) ->
                val shift = prefs.getInt(PrayerTimes.shiftKey(i), 0)
                row(today, "$name   $at", if (shift == 0) "" else t("Dibetulkan ${signed(shift)} minit", "Corrected by ${signed(shift)} min")) {
                    ask(t("Pembetulan $name (minit)", "Correction for $name (minutes)"), if (shift == 0) "" else shift.toString(), "-30 – 30", 3, number = true) { v ->
                        prefs.edit().putInt(PrayerTimes.shiftKey(i), (v.toIntOrNull() ?: 0).coerceIn(-30, 30)).apply(); refresh()
                    }
                }
            }
        }
        if (table != null) {
            val source = section(t("Sumber", "Source"))
            note("JAKIM e-Solat (e-solat.gov.my) · ${table.zone}\n" +
                t("Dikemas kini ", "Updated ") + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(table.fetched)) + "\n" +
                t("Disimpan sampai ", "Kept until ") + table.days.keys.max(), source)
            table.bearing?.let { note(t("Kiblat ", "Qibla ") + "%.1f°".format(Locale.getDefault(), it) +
                if (QiblaCompass.available(this)) "" else t(" · telefon ini tiada kompas", " · this phone has no compass"), source) }
            row(source, t("Muat turun semula", "Download again")) { PrayerTimes.renew(this); say(t("Sedang memuat turun.", "Downloading.")); later() }
        }
        val more = section(t("Lain-lain", "More"))
        val shift = prefs.getInt("hijri_shift", 0)
        row(more, t("Pembetulan tarikh Hijrah", "Hijri date correction"), if (shift == 0) t("Ikut JAKIM", "As JAKIM") else t("${signed(shift)} hari", "${signed(shift)} days")) {
            choose(t("Pembetulan tarikh Hijrah", "Hijri date correction"), (-2..2).map { if (it == 0) t("Ikut JAKIM", "As JAKIM") else t("${signed(it)} hari", "${signed(it)} days") }, shift + 2) {
                prefs.edit().putInt("hijri_shift", it - 2).apply(); refresh()
            }
        }
        toggle(more, t("Tunjuk dalam Now Bar 30 minit sebelum waktu", "Show in the Now Bar 30 minutes before"), "now_activity_prayer", true)
        for ((id, name) in listOf("prayer" to t("Widget waktu solat", "Prayer times widget"), "hijri" to t("Widget tarikh Hijrah", "Hijri date widget"), "qibla" to t("Widget kiblat", "Qibla widget")))
            toggle(more, name, id in SmartWidgets.selected(this)) { SmartWidgets.setEnabled(this, id, it); refresh() }
        if (zone != null && table == null) later()
    }

    private fun signed(v: Int) = if (v > 0) "+$v" else "$v"

    /** The download runs in the background; the screen shows it when it is there. */
    private fun later() { root.removeCallbacks(again); root.postDelayed(again, 1500L) }
    private val again = Runnable { if (hasWindowFocus()) refresh() }

    private fun states() {
        val groups = PrayerZones.groups()
        menu(t("Negeri", "State"), *groups.map { (name, zones) -> name to { zones(name, zones) } }.toTypedArray())
    }
    private fun zones(state: String, zones: List<PrayerZones.Zone>) =
        menu(state, *zones.map { z -> (z.code + " · " + z.places) to { set(z) } }.toTypedArray())

    private fun set(zone: PrayerZones.Zone) {
        prefs.edit().putString(PrayerTimes.ZONE, zone.code).apply()
        PrayerTimes.renew(this)
        refresh(); later()
    }

    private fun locate() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION), 1); return
        }
        if (!Geocoder.isPresent()) { say(t("Telefon ini tidak boleh mencari nama tempat. Pilih zon sendiri.", "This phone cannot look up place names. Choose the zone yourself.")); return }
        say(t("Mencari zon…", "Finding the zone…"))
        work({ place() }) { result ->
            val place = result.getOrNull()
            val zone = place?.let { PrayerZones.match(it.first, it.second) }
            when {
                place == null -> say(t("Lokasi belum ada. Hidupkan lokasi telefon atau pilih zon sendiri.", "No location yet. Turn on the phone's location or choose the zone yourself."))
                zone == null -> { say(t("Zon tidak pasti. Pilih sendiri.", "Not sure which zone. Choose it yourself.")); states() }
                else -> AlertDialog.Builder(this).setTitle(t("Guna zon ini?", "Use this zone?"))
                    .setMessage(PrayerZones.state(zone.code) + " · " + zone.code + "\n" + zone.places)
                    .setPositiveButton(android.R.string.ok) { _, _ -> set(zone) }
                    .setNegativeButton(t("Pilih sendiri", "Choose myself")) { _, _ -> states() }.show()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun place(): Pair<String, List<String>>? {
        val manager = getSystemService(LocationManager::class.java)
        val at = listOf(LocationManager.NETWORK_PROVIDER, "fused", LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time } ?: return null
        @Suppress("DEPRECATION")
        val address = Geocoder(this, Locale("ms", "MY")).getFromLocation(at.latitude, at.longitude, 1)?.firstOrNull() ?: return null
        return address.adminArea.orEmpty() to listOfNotNull(address.subLocality, address.locality, address.subAdminArea)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) locate()
    }
}
