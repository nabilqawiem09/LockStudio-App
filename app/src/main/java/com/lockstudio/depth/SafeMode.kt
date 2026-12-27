package com.lockstudio.depth

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/** When repeated crashes make the lock screen simpler, free of Android APIs for JVM tests. */
internal object SafeModePolicy {
    const val OFF = 0
    /** Glass, weather, waves and other heavy effects rest; the chosen picture, clock and cards stay. */
    const val LIGHT = 1
    /** Only a plain clock and unlocking. */
    const val PLAIN = 2

    const val BURST_MS = 10 * 60_000L
    const val BURST = 2
    const val DAY_MS = 24 * 3_600_000L
    const val DAY = 4

    /** [version] is the app version that crashed: an update may hold the repair, so it starts afresh. */
    data class State(val level: Int = OFF, val since: Long = 0L, val version: Long = 0L, val crashes: List<Long> = emptyList())

    /** One level is given back for each quiet day. A clock moved backwards does not hold it longer. */
    fun current(state: State, now: Long, version: Long): State {
        if (state.version != version) return State(version = version)
        val crashes = state.crashes.filter { now - it in 0L until DAY_MS }
        if (state.level == OFF) return state.copy(crashes = crashes)
        val rest = now - state.since
        return if (rest in 0L until DAY_MS) state.copy(crashes = crashes)
        else State(state.level - 1, now, version, crashes)
    }

    fun crashed(state: State, now: Long, version: Long): State {
        val before = current(state, now, version)
        val crashes = before.crashes + now
        val repeated = crashes.count { now - it < BURST_MS } >= BURST || crashes.size >= DAY
        // A single crash also restarts the quiet day.
        val since = if (before.level > OFF) now else before.since
        return if (repeated && before.level < PLAIN) State(before.level + 1, now, version)
        else before.copy(since = since, crashes = crashes.takeLast(DAY))
    }

    fun write(times: List<Long>) = times.joinToString(",")
    fun read(saved: String?) = saved.orEmpty().split(',').mapNotNull { it.toLongOrNull() }
}

/** Keeps the clock and unlocking alive when something in the look keeps crashing. */
internal object SafeMode {
    private const val FILE = "safe_mode" // Not part of a backup: it describes this install.
    @Volatile private var level = SafeModePolicy.OFF

    /** True while the heavy effects rest. Read on every frame. */
    val reduced get() = level >= SafeModePolicy.LIGHT
    val plain get() = level >= SafeModePolicy.PLAIN

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun version(c: Context) = c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode

    private fun load(c: Context) = prefs(c).let {
        SafeModePolicy.State(it.getInt("level", 0), it.getLong("since", 0L), it.getLong("version", 0L), SafeModePolicy.read(it.getString("crashes", "")))
    }

    // Written at once, because the process may be about to end.
    private fun save(c: Context, s: SafeModePolicy.State) {
        prefs(c).edit().putInt("level", s.level).putLong("since", s.since).putLong("version", s.version)
            .putString("crashes", SafeModePolicy.write(s.crashes)).commit()
    }

    fun install(c: Context) {
        runCatching { readExits(c) }
        refresh(c)
        if (level > SafeModePolicy.OFF) LockDiary.note("safe mode level $level is on")
    }

    /** Also called when the screen goes off, so that effects return between two locks and never during one. */
    fun refresh(c: Context) {
        runCatching {
            val saved = load(c)
            val now = SafeModePolicy.current(saved, System.currentTimeMillis(), version(c))
            if (now != saved) save(c, now)
            if (now.level < saved.level) LockDiary.note("safe mode level is now ${now.level}")
            level = now.level
        }
    }

    /** From the crash handler. The new level counts from the next start. */
    @Synchronized fun crashed(c: Context, at: Long = System.currentTimeMillis()) {
        val saved = load(c)
        val next = SafeModePolicy.crashed(saved, at, version(c))
        save(c, next)
        if (next.level > saved.level) prefs(c).edit().putBoolean("tell", true).commit()
    }

    // Crashes in native code and freezes never reach the crash handler; Android remembers them.
    private fun readExits(c: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        val seen = prefs(c).getLong("exits_seen", -1L)
        val exits = c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 8)
        val newest = exits.maxOfOrNull { it.timestamp } ?: 0L
        if (newest > seen) prefs(c).edit().putLong("exits_seen", newest).commit()
        if (seen < 0L) return
        exits.filter { it.timestamp > seen && (it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || it.reason == ApplicationExitInfo.REASON_ANR) }
            .sortedBy { it.timestamp }.forEach { exit ->
                crashed(c, exit.timestamp)
                // The crash handler never saw this one, so nothing else would tell of it.
                if (exit.reason == ApplicationExitInfo.REASON_CRASH_NATIVE)
                    LockDiary.note("CRASH in native code, signal ${exit.status} ${exit.description.orEmpty()}".trim())
                // Where a freeze happened, for the problem report.
                if (exit.reason == ApplicationExitInfo.REASON_ANR) runCatching {
                    exit.traceInputStream?.bufferedReader()?.useLines { DiaryFormat.freeze(it) }
                }.getOrNull()?.forEach { LockDiary.note(it) }
            }
    }

    fun leave(c: Context) {
        save(c, SafeModePolicy.State(version = version(c)))
        prefs(c).edit().remove("tell").apply()
        level = SafeModePolicy.OFF
        LockscreenAccessibilityService.reloadPicture()
        LockDiary.note("safe mode switched off by the user")
    }

    fun status(c: Context) = when {
        plain -> IntelligentStudio.t(c, "Hidup: jam ringkas sahaja", "On: plain clock only")
        reduced -> IntelligentStudio.t(c, "Hidup: kesan berat berehat", "On: heavy effects are resting")
        else -> IntelligentStudio.t(c, "Tidak diperlukan sekarang", "Not needed now")
    }

    /** Says once why the lock screen looks simpler. */
    fun tell(a: Activity, changed: () -> Unit) {
        if (!reduced || !prefs(a).getBoolean("tell", false)) return
        prefs(a).edit().remove("tell").apply()
        show(a, changed)
    }

    fun show(a: Activity, changed: () -> Unit) {
        fun t(ms: String, en: String) = IntelligentStudio.t(a, ms, en)
        val text = status(a) + "\n\n" + t(
            "Kalau LockStudio crash berulang, kesan berat seperti kaca, ombak, hujan dan animasi ditutup dulu. Kalau masih crash, hanya jam ringkas dan buka kunci yang tinggal. Tetapan kau tidak diubah.\n\nKesan dicuba semula sendiri selepas sehari tanpa crash, atau selepas update.",
            "If LockStudio keeps crashing, heavy effects such as glass, waves, rain and animations are switched off first. If it still crashes, only a plain clock and unlocking remain. Your settings are not changed.\n\nEffects are tried again after a day without a crash, or after an update.")
        AlertDialog.Builder(a).setTitle(t("Mod selamat", "Safe mode")).setMessage(text).apply {
            if (reduced) {
                setPositiveButton(t("Hidupkan semula kesan", "Turn effects back on")) { _, _ -> leave(a.applicationContext); changed() }
                setNeutralButton(t("Laporan masalah", "Problem report")) { _, _ -> LockDiary.show(a) }
            }
        }.setNegativeButton(android.R.string.ok, null).show()
    }
}
