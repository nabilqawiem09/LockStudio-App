package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import java.io.File
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalTime
import javax.net.ssl.HttpsURLConnection
import org.json.JSONArray
import org.json.JSONObject

/** [BARU] The prayer zones of Malaysia, as published by JAKIM on e-solat.gov.my. */
internal object PrayerZones {
    data class Zone(val code: String, val places: String)

    val all: List<Zone> = listOf(
        "JHR01|Pulau Aur dan Pulau Pemanggil",
        "JHR02|Johor Bahru, Kota Tinggi, Mersing, Kulai",
        "JHR03|Kluang, Pontian",
        "JHR04|Batu Pahat, Muar, Segamat, Gemas Johor, Tangkak",
        "KDH01|Kota Setar, Kubang Pasu, Pokok Sena (Daerah Kecil)",
        "KDH02|Kuala Muda, Yan, Pendang",
        "KDH03|Padang Terap, Sik",
        "KDH04|Baling",
        "KDH05|Bandar Baharu, Kulim",
        "KDH06|Langkawi",
        "KDH07|Puncak Gunung Jerai",
        "KTN01|Bachok, Kota Bharu, Machang, Pasir Mas, Pasir Puteh, Tanah Merah, Tumpat, Kuala Krai, Mukim Chiku",
        "KTN02|Gua Musang (Daerah Galas Dan Bertam), Jeli, Jajahan Kecil Lojing",
        "MLK01|Seluruh negeri Melaka",
        "NGS01|Tampin, Jempol",
        "NGS02|Jelebu, Kuala Pilah, Rembau",
        "NGS03|Port Dickson, Seremban",
        "PHG01|Pulau Tioman",
        "PHG02|Kuantan, Pekan, Muadzam Shah",
        "PHG03|Jerantut, Temerloh, Maran, Bera, Chenor, Jengka",
        "PHG04|Bentong, Lipis, Raub",
        "PHG05|Genting Sempah, Janda Baik, Bukit Tinggi",
        "PHG06|Cameron Highlands, Genting Highlands, Bukit Fraser",
        "PHG07|Daerah Rompin, (Mukim Rompin, Mukim Endau, Mukim Pontian)",
        "PLS01|Kangar, Padang Besar, Arau",
        "PNG01|Seluruh negeri Pulau Pinang",
        "PRK01|Tapah, Slim River, Tanjung Malim",
        "PRK02|Kuala Kangsar, Sungai Siput, Ipoh, Batu Gajah, Kampar",
        "PRK03|Lenggong, Pengkalan Hulu, Grik",
        "PRK04|Temengor, Belum",
        "PRK05|Kg Gajah, Teluk Intan, Bagan Datuk, Seri Iskandar, Beruas, Parit, Lumut, Sitiawan, Pulau Pangkor",
        "PRK06|Selama, Taiping, Bagan Serai, Parit Buntar",
        "PRK07|Bukit Larut",
        "SBH01|Bahagian Sandakan (Timur), Bukit Garam, Semawang, Temanggong, Tambisan, Bandar Sandakan, Sukau",
        "SBH02|Beluran, Telupid, Pinangah, Terusan, Kuamut, Bahagian Sandakan (Barat)",
        "SBH03|Lahad Datu, Silabukan, Kunak, Sahabat, Semporna, Tungku, Bahagian Tawau (Timur)",
        "SBH04|Bandar Tawau, Balong, Merotai, Kalabakan, Bahagian Tawau (Barat)",
        "SBH05|Kudat, Kota Marudu, Pitas, Pulau Banggi, Bahagian Kudat",
        "SBH06|Gunung Kinabalu",
        "SBH07|Kota Kinabalu, Ranau, Kota Belud, Tuaran, Penampang, Papar, Putatan, Bahagian Pantai Barat",
        "SBH08|Pensiangan, Keningau, Tambunan, Nabawan, Bahagian Pendalaman (Atas)",
        "SBH09|Beaufort, Kuala Penyu, Sipitang, Tenom, Long Pasia, Membakut, Weston, Bahagian Pendalaman (Bawah)",
        "SGR01|Gombak, Petaling, Sepang, Hulu Langat, Hulu Selangor, Shah Alam",
        "SGR02|Kuala Selangor, Sabak Bernam",
        "SGR03|Klang, Kuala Langat",
        "SWK01|Limbang, Lawas, Sundar, Trusan",
        "SWK02|Miri, Niah, Bekenu, Sibuti, Marudi",
        "SWK03|Pandan, Belaga, Suai, Tatau, Sebauh, Bintulu",
        "SWK04|Sibu, Mukah, Dalat, Song, Igan, Oya, Balingian, Kanowit, Kapit",
        "SWK05|Sarikei, Matu, Julau, Rajang, Daro, Bintangor, Belawai",
        "SWK06|Lubok Antu, Sri Aman, Roban, Debak, Kabong, Lingga, Engkelili, Betong, Spaoh, Pusa, Saratok",
        "SWK07|Serian, Simunjan, Samarahan, Sebuyau, Meludam",
        "SWK08|Kuching, Bau, Lundu, Sematan",
        "SWK09|Zon Khas (Kampung Patarikan)",
        "TRG01|Kuala Terengganu, Marang, Kuala Nerus",
        "TRG02|Besut, Setiu",
        "TRG03|Hulu Terengganu",
        "TRG04|Dungun, Kemaman",
        "WLY01|Kuala Lumpur, Putrajaya",
        "WLY02|Labuan",
    ).map { Zone(it.substringBefore('|'), it.substringAfter('|')) }

    private val states = linkedMapOf("JHR" to "Johor", "KDH" to "Kedah", "KTN" to "Kelantan", "MLK" to "Melaka",
        "NGS" to "Negeri Sembilan", "PHG" to "Pahang", "PRK" to "Perak", "PLS" to "Perlis", "PNG" to "Pulau Pinang",
        "SBH" to "Sabah", "SWK" to "Sarawak", "SGR" to "Selangor", "TRG" to "Terengganu", "WLY" to "Wilayah Persekutuan")

    fun zone(code: String?) = all.firstOrNull { it.code == code }
    fun state(code: String) = states[code.take(3)] ?: code
    fun groups(): List<Pair<String, List<Zone>>> = states.map { (key, name) -> name to all.filter { it.code.startsWith(key) } }

    private fun plain(text: String) = text.lowercase().replace(Regex("[^a-z]+"), " ").trim()

    /**
     * The zone for the names a map gives a place, most exact first, or null when they do not settle it.
     * The user confirms the answer, because district borders and prayer zones do not always agree.
     */
    fun match(state: String, places: List<String>): Zone? {
        val s = plain(state)
        val candidates = when {
            "kuala lumpur" in s || "putrajaya" in s -> return zone("WLY01")
            "labuan" in s -> return zone("WLY02")
            "penang" in s -> all.filter { it.code.startsWith("PNG") }
            "malacca" in s -> all.filter { it.code.startsWith("MLK") }
            else -> states.entries.firstOrNull { plain(it.value) in s }?.let { e -> all.filter { it.code.startsWith(e.key) } }.orEmpty()
        }
        if (candidates.size <= 1) return candidates.firstOrNull()
        for (place in places.map(::plain).filter { it.length > 2 }) {
            val fits = candidates.filter { zone ->
                zone.places.split(',', '(', ')').map(::plain).any { it.length > 2 && (it in place || place in it) }
            }
            if (fits.size == 1) return fits.first()
        }
        return null
    }
}

/** One day in minutes after midnight, in the order of [PrayerPolicy.names]. */
internal data class PrayerDay(val hijri: String, val minutes: List<Int>)

internal object PrayerPolicy {
    /** Only the five prayers count as the next prayer; Imsak and Syuruk are shown in the full table. */
    val names = listOf("Imsak", "Subuh", "Syuruk", "Zohor", "Asar", "Maghrib", "Isyak")
    val fields = listOf("imsak", "fajr", "syuruk", "dhuhr", "asr", "maghrib", "isha")
    val prayers = listOf(1, 3, 4, 5, 6)
    private val months = listOf(setOf("jan"), setOf("feb"), setOf("mac", "mar"), setOf("apr"), setOf("mei", "may"), setOf("jun"),
        setOf("jul"), setOf("ogo", "aug"), setOf("sep"), setOf("okt", "oct"), setOf("nov"), setOf("dis", "dec"))
    private val hijriMonths = listOf("Muharam", "Safar", "Rabiulawal", "Rabiulakhir", "Jamadilawal", "Jamadilakhir",
        "Rejab", "Syaaban", "Ramadan", "Syawal", "Zulkaedah", "Zulhijah")

    fun date(raw: String): LocalDate? = runCatching {
        val (d, m, y) = raw.split('-')
        val month = months.indexOfFirst { m.lowercase().take(3) in it } + 1
        LocalDate.of(y.toInt(), month, d.toInt())
    }.getOrNull()

    private fun minutes(raw: String): Int = LocalTime.parse(raw).let { it.hour * 60 + it.minute }

    /** Reads JAKIM's answer. A day that is incomplete or out of order is left out rather than guessed. */
    fun parse(json: JSONObject): Map<LocalDate, PrayerDay> {
        val days = json.optJSONArray("prayerTime") ?: return emptyMap()
        val out = linkedMapOf<LocalDate, PrayerDay>()
        for (i in 0 until days.length()) runCatching {
            val day = days.getJSONObject(i)
            val at = requireNotNull(date(day.getString("date")))
            val times = fields.map { minutes(day.getString(it)) }
            require(times.zipWithNext().all { (a, b) -> a < b })
            out[at] = PrayerDay(day.optString("hijri"), times)
        }
        return out
    }

    /** "292° 31′ 16″" in degrees, with or without HTML codes. */
    fun bearing(raw: String?): Float? {
        val n = Regex("\\d+").findAll(raw.orEmpty().replace(Regex("&#\\d+;"), " ")).map { it.value.toInt() }.toList()
        if (n.size < 3 || n[0] >= 360 || n[1] >= 60 || n[2] >= 60) return null
        return n[0] + n[1] / 60f + n[2] / 3600f
    }

    fun hijri(raw: String): Triple<Int, String, Int>? = runCatching {
        val (y, m, d) = raw.split('-').map { it.toInt() }
        require(d in 1..30)
        Triple(d, hijriMonths[m - 1], y)
    }.getOrNull()

    fun adjusted(day: PrayerDay, shift: List<Int>) = day.minutes.mapIndexed { i, m -> (m + (shift.getOrNull(i) ?: 0)).coerceIn(0, 1439) }

    /** The next prayer as its index and the minutes until it, looking into [tomorrow] after Isyak. */
    fun next(today: List<Int>, tomorrow: List<Int>?, minute: Int): Pair<Int, Int>? {
        prayers.firstOrNull { today[it] > minute }?.let { return it to today[it] - minute }
        return tomorrow?.let { 1 to 1440 - minute + it[1] }
    }
    /** The prayer that began at most [within] minutes ago. */
    fun begun(today: List<Int>, minute: Int, within: Int) = prayers.lastOrNull { minute - today[it] in 0..within }

    fun wait(minutes: Int, ms: Boolean): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (ms) (if (h > 0) "${h}j " else "") + "${m}m lagi" else "in " + (if (h > 0) "${h}h " else "") + "${m}m"
    }
}

/**
 * [BARU] Prayer times from JAKIM for the chosen zone, kept on the phone for the whole year. Without a
 * table for today nothing is shown: times are never estimated.
 */
internal object PrayerTimes {
    const val ZONE = "prayer_zone"
    private const val FILE = "prayer_times.json"
    private const val SOURCE = "https://www.e-solat.gov.my/index.php?r=esolatApi/takwimsolat"
    private const val RETRY = 10 * 60_000L
    private const val RENEW = 30L * 86_400_000L

    class Table(val zone: String, val bearing: Float?, val fetched: Long, val days: Map<LocalDate, PrayerDay>)

    @Volatile private var table: Table? = null
    @Volatile private var loaded = false
    @Volatile private var busy = false
    private var tried = -RETRY

    fun zone(c: Context) = PrayerZones.zone(DepthStore.prefs(c).getString(ZONE, null))
    fun shiftKey(index: Int) = "prayer_shift_" + PrayerPolicy.fields[index]
    fun shifts(p: SharedPreferences) = PrayerPolicy.fields.indices.map { p.getInt(shiftKey(it), 0).coerceIn(-30, 30) }

    /** The table of the chosen zone. Reads and renews it in the background; null until there is one. */
    fun table(c: Context): Table? {
        val zone = zone(c) ?: return null
        val now = table?.takeIf { it.zone == zone.code }
        val today = LocalDate.now()
        val stale = now == null || today !in now.days || today.plusDays(7) !in now.days || System.currentTimeMillis() - now.fetched > RENEW
        if (!loaded || stale) work(c.applicationContext, zone.code)
        return now
    }

    fun day(c: Context, ahead: Long = 0): PrayerDay? = table(c)?.days?.get(LocalDate.now().plusDays(ahead))
    fun today(c: Context): List<Int>? = day(c)?.let { PrayerPolicy.adjusted(it, shifts(DepthStore.prefs(c))) }
    private fun minute() = LocalTime.now().let { it.hour * 60 + it.minute }

    fun name(c: Context, index: Int): String {
        val friday = index == 3 && LocalDate.now().dayOfWeek == java.time.DayOfWeek.FRIDAY
        if (StudioLocale.ms(c)) return if (friday) "Jumaat" else PrayerPolicy.names[index]
        return if (friday) "Jumuah" else listOf("Imsak", "Fajr", "Sunrise", "Dhuhr", "Asr", "Maghrib", "Isha")[index]
    }

    /** The name, the clock time and the minutes until the next prayer. */
    fun next(c: Context): Triple<String, String, Int>? {
        val today = today(c) ?: return null
        val tomorrow = day(c, 1)?.let { PrayerPolicy.adjusted(it, shifts(DepthStore.prefs(c))) }
        val now = minute()
        val (index, wait) = PrayerPolicy.next(today, tomorrow, now) ?: return null
        val late = now + wait >= 1440
        return Triple(if (late) (if (StudioLocale.ms(c)) "Subuh" else "Fajr") else name(c, index), StudioTime.clock(c, (now + wait) % 1440), wait)
    }

    /** For the Now Bar: a prayer that is near, or has just begun. */
    fun near(c: Context): Pair<String, String>? {
        val today = today(c) ?: return null
        val now = minute()
        PrayerPolicy.begun(today, now, 10)?.let { return name(c, it) to if (StudioLocale.ms(c)) "Sudah masuk waktu" else "Time has begun" }
        val (name, at, wait) = next(c) ?: return null
        return if (wait > 30) null else "$name $at" to PrayerPolicy.wait(wait, StudioLocale.ms(c))
    }

    fun hijri(c: Context): Triple<Int, String, Int>? = day(c, DepthStore.prefs(c).getInt("hijri_shift", 0).coerceIn(-2, 2).toLong())?.let { PrayerPolicy.hijri(it.hijri) }

    /** Why there are no times yet. */
    fun missing(c: Context): String {
        val ms = StudioLocale.ms(c)
        return if (zone(c) == null) (if (ms) "Pilih zon solat" else "Choose a prayer zone")
            else if (busy) (if (ms) "Memuat turun jadual" else "Downloading timetable") else if (ms) "Perlukan internet sekali" else "Needs internet once"
    }

    fun renew(c: Context) { synchronized(this) { tried = -RETRY; loaded = false }; table(c) }

    private fun work(c: Context, zone: String) {
        synchronized(this) {
            val now = SystemClock.elapsedRealtime()
            if (busy || loaded && now - tried < RETRY) return
            busy = true
            tried = now
        }
        Thread {
            try {
                if (table?.zone != zone) read(c)?.takeIf { it.zone == zone }?.let { table = it }
                loaded = true
                val have = table?.takeIf { it.zone == zone }
                val today = LocalDate.now()
                if (have == null || today !in have.days || today.plusDays(7) !in have.days || System.currentTimeMillis() - have.fetched > RENEW)
                    fetch(c, zone)
            } catch (e: Exception) {
                Log.w("LockStudioPrayer", "Timetable not renewed: " + e.javaClass.simpleName)
            } finally {
                busy = false
            }
        }.start()
    }

    private fun fetch(c: Context, zone: String) {
        val today = LocalDate.now()
        val year = JSONObject(load("$SOURCE&period=year&zone=" + URLEncoder.encode(zone, "UTF-8"), null))
        require(year.optString("zone") == zone)
        val days = PrayerPolicy.parse(year).toMutableMap()
        // Near the end of the year the next one is fetched as well, so that January works without internet.
        if (today.monthValue >= 11) runCatching {
            val next = today.year + 1
            days += PrayerPolicy.parse(JSONObject(load("$SOURCE&period=duration&zone=" + URLEncoder.encode(zone, "UTF-8"), "datestart=$next-01-01&dateend=$next-12-31")))
        }
        require(today in days) { "No times for today" }
        val fresh = Table(zone, PrayerPolicy.bearing(year.optString("bearing")), System.currentTimeMillis(), days.filterKeys { it >= today.minusDays(3) })
        write(c, fresh)
        if (zone(c)?.code == zone) table = fresh
    }

    private fun load(url: String, body: String?): String {
        val conn = URL(url).openConnection() as HttpsURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 20_000
            if (body != null) { conn.doOutput = true; conn.outputStream.use { it.write(body.toByteArray()) } }
            check(conn.responseCode == 200)
            return conn.inputStream.use { it.readBytes().also { bytes -> require(bytes.size < 2_000_000) } }.toString(Charsets.UTF_8)
        } finally { conn.disconnect() }
    }

    private fun write(c: Context, t: Table) {
        val days = JSONArray()
        t.days.forEach { (date, day) -> days.put(date.toString() + "|" + day.hijri + "|" + day.minutes.joinToString(",")) }
        val json = JSONObject().put("zone", t.zone).put("fetched", t.fetched).put("days", days).apply { t.bearing?.let { put("bearing", it.toDouble()) } }
        val file = AtomicFile(File(c.filesDir, FILE))
        val out = file.startWrite()
        try { out.write(json.toString().toByteArray()); file.finishWrite(out) } catch (e: Exception) { file.failWrite(out); throw e }
    }

    private fun read(c: Context): Table? = runCatching {
        val json = JSONObject(AtomicFile(File(c.filesDir, FILE)).readFully().toString(Charsets.UTF_8))
        val items = json.getJSONArray("days")
        val days = (0 until items.length()).associate { i ->
            val (date, hijri, minutes) = items.getString(i).split('|')
            LocalDate.parse(date) to PrayerDay(hijri, minutes.split(',').map { it.toInt() }.also { require(it.size == PrayerPolicy.fields.size) })
        }
        Table(json.getString("zone"), json.optDouble("bearing").takeIf { it.isFinite() }?.toFloat(), json.getLong("fetched"), days)
    }.getOrNull()

    /** The whole day as text, for the settings screen. */
    fun lines(c: Context): List<Pair<String, String>> = today(c)?.mapIndexed { i, m -> name(c, i) to StudioTime.clock(c, m) }.orEmpty()
}
