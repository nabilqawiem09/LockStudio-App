package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log

// [BARU] When LockStudio may switch its own accessibility service back on.
internal object AccessGuardPolicy {
    enum class Act { NONE, RESTORE, REBIND }

    const val MAX_PER_HOUR = 3
    const val HOUR_MS = 3_600_000L

    // known: the user has switched the service on by hand at least once on this install.
    // userOff: the user switched it off in Android settings, which always wins.
    // attempts: automatic switch-ons in the last hour. Something else may be refusing us.
    fun act(enabled: Boolean, granted: Boolean, lockOn: Boolean, known: Boolean, userOff: Boolean,
            paused: Boolean, accessOn: Boolean, connected: Boolean, attempts: Int): Act = when {
        !enabled || !granted || !lockOn || !known || userOff || paused || attempts >= MAX_PER_HOUR -> Act.NONE
        !accessOn -> Act.RESTORE
        !connected -> Act.REBIND
        else -> Act.NONE
    }

    // A clock moved backwards must not block the guard for longer than an hour.
    fun recent(saved: String, now: Long): List<Long> =
        saved.split(',').mapNotNull { it.toLongOrNull() }.filter { now - it in 0L until HOUR_MS }

    fun switchedOffByUser(paused: Boolean, lastWindow: String?, settingsPackage: String): Boolean =
        !paused && lastWindow == settingsPackage
}

// [BARU] Notices that the accessibility service went off or stopped answering, and
// switches it back on. It needs the same one-time grant as Bank Shield; without the
// grant it only records the event.
internal object AccessGuard {
    const val PREF_ENABLED = "access_guard_enabled"
    private const val PREF_KNOWN = "access_guard_known"
    private const val PREF_USER_OFF = "access_guard_user_off"
    private const val PREF_ATTEMPTS = "access_guard_attempts"
    private const val BIND_MS = 8000L
    private val handler = Handler(Looper.getMainLooper())
    private val token = Any()
    private var observer: ContentObserver? = null
    private var lastOn: Boolean? = null
    private var notRunningSince = 0L

    fun enabled(c: Context) = DepthStore.prefs(c).getBoolean(PREF_ENABLED, true)

    fun watch(context: Context) {
        val c = context.applicationContext
        if (observer != null) return
        val created = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = later(c, 2000L)
        }
        c.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES), false, created)
        observer = created
        later(c, 12_000L) // Android needs a moment to bind an enabled service itself.
    }

    /** Checks now, because a lock screen is needed. */
    fun look(c: Context) {
        runCatching { check(c) }.onFailure { Log.w("AccessGuard", "Check failed", it) }
    }

    private fun later(c: Context, delay: Long) {
        handler.removeCallbacksAndMessages(token)
        handler.postAtTime({ runCatching { check(c) }.onFailure { Log.w("AccessGuard", "Check failed", it) } },
            token, android.os.SystemClock.uptimeMillis() + delay)
    }

    fun connected(c: Context) {
        DepthStore.prefs(c).edit().putBoolean(PREF_KNOWN, true).putBoolean(PREF_USER_OFF, false).apply()
        LockDiary.note("accessibility connected")
    }

    fun unbound(c: Context, lastWindow: String?) {
        val p = DepthStore.prefs(c)
        val off = AccessGuardPolicy.switchedOffByUser(p.getBoolean(BankShield.PREF_PAUSED_BY_US, false),
            lastWindow, settingsPackage(c))
        if (off) p.edit().putBoolean(PREF_USER_OFF, true).commit()
        LockDiary.note("accessibility disconnected" + if (off) ", switched off in settings" else "")
        // Android may stop or freeze this process as soon as the service is gone, before the
        // delayed check runs. So a service that went off is switched back on here already.
        if (!BankShield.accessibilityEnabled(c)) runCatching { check(c) }.onFailure { Log.w("AccessGuard", "Check failed", it) }
    }

    private fun settingsPackage(c: Context) = runCatching {
        c.packageManager.resolveActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), 0)?.activityInfo?.packageName
    }.getOrNull() ?: "com.android.settings"

    private fun check(c: Context) {
        val p = DepthStore.prefs(c)
        val on = BankShield.accessibilityEnabled(c)
        if (lastOn != on) LockDiary.note("accessibility setting is " + if (on) "on" else "off")
        lastOn = on
        if (p.getBoolean(BankShield.PREF_PAUSED_BY_US, false)) {
            BankShield.recoverPause(c)
            return
        }
        val now = System.currentTimeMillis()
        val recent = AccessGuardPolicy.recent(p.getString(PREF_ATTEMPTS, "").orEmpty(), now)
        val act = AccessGuardPolicy.act(enabled(c), BankShield.canWriteSecureSettings(c),
            p.getBoolean("overlay_enabled", false), p.getBoolean(PREF_KNOWN, false),
            p.getBoolean(PREF_USER_OFF, false), false, on,
            LockscreenAccessibilityService.recoveryConnected, recent.size)
        // Android may still be binding a service that was switched on a moment ago.
        val uptime = android.os.SystemClock.elapsedRealtime()
        if (act == AccessGuardPolicy.Act.REBIND && (notRunningSince == 0L || uptime - notRunningSince < BIND_MS)) {
            if (notRunningSince == 0L) notRunningSince = uptime
            later(c, notRunningSince + BIND_MS - uptime)
            return
        }
        notRunningSince = 0L
        if (act == AccessGuardPolicy.Act.NONE) return
        remember(p, recent + now)
        if (act == AccessGuardPolicy.Act.RESTORE) {
            LockDiary.note("switching accessibility back on: " + BankShield.enableAccessibility(c))
            return
        }
        // Enabled but not running: only a real off and on makes Android bind it again.
        // The pause mark lets the next start finish the job if this process dies in between.
        LockDiary.note("accessibility is on but not running, restarting it")
        BankShield.markPaused(c, true)
        BankShield.disableAccessibility(c)
        handler.postDelayed({
            if (BankShield.enableAccessibility(c)) BankShield.markPaused(c, false)
        }, 600L)
    }

    private fun remember(p: SharedPreferences, times: List<Long>) =
        p.edit().putString(PREF_ATTEMPTS, times.takeLast(10).joinToString(",")).apply()

    fun show(a: Activity) {
        val ms = StudioLocale.ms(a)
        fun t(m: String, e: String) = if (ms) m else e
        val on = enabled(a)
        val text = t("Kalau Accessibility LockStudio termati sendiri, LockStudio hidupkannya semula. Kalau kau sendiri matikan dalam tetapan Android, LockStudio tak kacau.",
            "If LockStudio's accessibility service goes off by itself, LockStudio switches it back on. If you switch it off in Android settings, it stays off.") + "\n\n" +
            t("Sekarang: ", "Now: ") + (if (on) t("hidup", "on") else t("mati", "off")) + "\n" +
            if (BankShield.canWriteSecureSettings(a)) t("Kebenaran sekali: ada", "One-time permission: granted")
            else t("Kebenaran sekali: belum ada. Ikut langkah LADB dalam skrin Perisai bank.",
                "One-time permission: missing. Follow the LADB steps on the Bank shield screen.")
        AlertDialog.Builder(a).setTitle(t("Hidupkan semula Accessibility", "Switch accessibility back on")).setMessage(text)
            .setPositiveButton(if (on) t("Matikan", "Turn off") else t("Hidupkan", "Turn on")) { _, _ ->
                DepthStore.prefs(a).edit().putBoolean(PREF_ENABLED, !on).apply()
                if (!on) later(a.applicationContext, 500L)
            }
            .setNegativeButton(android.R.string.cancel, null).show()
    }
}
