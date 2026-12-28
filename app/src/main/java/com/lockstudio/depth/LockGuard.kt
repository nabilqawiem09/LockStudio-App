package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock

/** Decides whether the lock screen is missing and why, free of Android APIs for JVM tests. */
internal object LockGuardPolicy {
    enum class Look { SHOWN, NOT_NEEDED, LOST }
    enum class Reason { SERVICE_OFF, SERVICE_STOPPED, APP_STOPPED, NO_PICTURE, STUCK, NOT_OPENED, CLOSED }
    data class Incident(val at: Long, val reason: Reason, val fixed: Boolean)

    const val KEPT = 20
    /** An unlock this soon after waking is the user being quick, not a missing lock screen. */
    const val QUICK_MS = 3000L

    // expected: the phone was locked and the user has not closed the lock screen or begun to unlock.
    // yielded: a call, or an app such as an alarm or the camera, has the screen.
    fun look(on: Boolean, awake: Boolean, locked: Boolean, expected: Boolean, yielded: Boolean, shown: Boolean): Look = when {
        !on || !awake || !locked || yielded -> Look.NOT_NEEDED
        shown -> Look.SHOWN
        !expected -> Look.NOT_NEEDED
        else -> Look.LOST
    }

    fun reason(accessOn: Boolean, connected: Boolean, picture: Boolean, opened: Boolean, closed: Boolean = false): Reason = when {
        !accessOn -> Reason.SERVICE_OFF
        !connected -> Reason.SERVICE_STOPPED
        opened -> Reason.STUCK
        closed -> Reason.CLOSED
        !picture -> Reason.NO_PICTURE
        else -> Reason.NOT_OPENED
    }

    /** The user reached the phone without ever seeing the lock screen. */
    fun missed(on: Boolean, expected: Boolean, yielded: Boolean, seen: Boolean, awakeForMs: Long) =
        on && expected && !yielded && !seen && awakeForMs >= QUICK_MS

    fun write(incidents: List<Incident>) = incidents.takeLast(KEPT).joinToString(",") { "${it.at}:${it.reason}:${if (it.fixed) 1 else 0}" }

    fun read(saved: String?): List<Incident> = saved.orEmpty().split(',').mapNotNull { item ->
        val parts = item.split(':')
        val reason = Reason.entries.firstOrNull { it.name == parts.getOrNull(1) } ?: return@mapNotNull null
        Incident(parts[0].toLongOrNull() ?: return@mapNotNull null, reason, parts.getOrNull(2) == "1")
    }
}

/**
 * Checks after every wake that the lock screen really appeared. It lives in the app itself, not in the
 * accessibility service, so it also notices when that service is the part that stopped. All calls are on the main thread.
 */
internal object LockGuard {
    private const val FILE = "lock_guard" // Not part of a backup: it describes this phone.
    private const val LOOK_MS = 7000L
    private const val AGAIN_MS = 6500L
    // Android keeps an alarm under 10 seconds on time; a minute can become almost two. It never wakes the
    // phone, and Android holds it back while the screen is off, so it is due as soon as the screen turns on.
    private const val WATCH_MS = 9000L
    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var expected = false
    private var seen = false
    private var awakeAt = 0L
    private var suspected: LockGuardPolicy.Reason? = null
    private var retried = false

    private fun prefs(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private fun on(c: Context) = DepthStore.prefs(c).getBoolean("overlay_enabled", false)
    private fun awake(c: Context) = c.getSystemService(PowerManager::class.java).isInteractive
    private fun locked(c: Context) = c.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun yielded(c: Context) = NativeLockSession.callHasScreen(c) || NativeLockSession.waitingForCallEnd ||
        LockscreenAccessibilityService.appAbove()
    fun awakeForMs() = SystemClock.elapsedRealtime() - awakeAt

    fun install(context: Context) {
        val c = context.applicationContext
        if (app != null) return
        app = c
        expected = prefs(c).getBoolean("expected", false)
        val events = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> screenOff(c)
                    Intent.ACTION_SCREEN_ON -> screenOn(c)
                    Intent.ACTION_USER_PRESENT -> unlocked(c)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(events, filter, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") c.registerReceiver(events, filter)
        // The app was stopped while the lock screen was up. The service opens it again when it returns.
        if (expected && on(c) && awake(c) && locked(c)) {
            suspected = LockGuardPolicy.Reason.APP_STOPPED
            awakeAt = SystemClock.elapsedRealtime()
            schedule(c, LOOK_MS)
        }
    }

    /** True while a locked phone should be showing LockStudio, also after this process was replaced. */
    fun expected() = expected

    /** The lock screen is in front, or belongs there again. */
    fun expect() = setExpected(true)
    /** The user closed it, began to unlock, or opened another app above it. */
    fun done() = setExpected(false)

    private fun setExpected(value: Boolean) {
        if (expected == value) return
        expected = value
        val c = app ?: return
        prefs(c).edit().putBoolean("expected", value).apply()
        if (value) watch(c) else runCatching { BootRecovery.stopWatch(c) }
    }

    /** Keeps an alarm waiting that starts the app again if Android ends it while the lock screen is needed. */
    fun watch(c: Context) {
        if (!expected || !on(c) || !locked(c) && awake(c)) return
        runCatching { BootRecovery.watch(c, WATCH_MS) }
    }

    fun shown() {
        seen = true
        expect()
    }

    /** The service noticed trouble and is already repairing it. The next look says whether it worked. */
    fun suspect(reason: LockGuardPolicy.Reason) {
        if (suspected == null) suspected = reason
        app?.let { schedule(it, LOOK_MS) }
    }

    private fun schedule(c: Context, delay: Long) {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ look(c) }, delay)
    }

    private fun screenOff(c: Context) {
        handler.removeCallbacksAndMessages(null)
        SafeMode.refresh(c)
        suspected = null
        seen = false
        retried = false
        if (!on(c)) return
        expect()
        watch(c)
        // Nothing would open the lock screen at the next wake, so the repair starts now.
        if (!LockscreenAccessibilityService.recoveryConnected) AccessGuard.look(c)
    }

    private fun screenOn(c: Context) {
        awakeAt = SystemClock.elapsedRealtime()
        if (!on(c) || !expected) return
        watch(c)
        if (!LockscreenAccessibilityService.recoveryConnected) AccessGuard.look(c)
        schedule(c, LOOK_MS)
    }

    private fun unlocked(c: Context) {
        handler.removeCallbacksAndMessages(null)
        val missed = LockGuardPolicy.missed(on(c), expected, yielded(c), seen, awakeForMs())
        if (missed) record(c, suspected ?: reason(c), false)
        else suspected?.let { record(c, it, seen) }
        suspected = null
        done()
    }

    private fun reason(c: Context) = LockGuardPolicy.reason(BankShield.accessibilityEnabled(c),
        LockscreenAccessibilityService.recoveryConnected, NativeLockSession.layers != null, NativeLockSession.hasActivity(),
        NativeLockSession.consumed)

    private fun look(c: Context) {
        val shown = LockscreenAccessibilityService.overlayShown() || NativeLockSession.isInFront()
        when (LockGuardPolicy.look(on(c), awake(c), locked(c), expected, yielded(c), shown)) {
            LockGuardPolicy.Look.NOT_NEEDED -> suspected = null
            LockGuardPolicy.Look.SHOWN -> {
                suspected?.let { record(c, it, true) }
                suspected = null
            }
            LockGuardPolicy.Look.LOST -> {
                val why = suspected ?: reason(c)
                if (retried) {
                    record(c, why, false)
                    suspected = null
                    return
                }
                retried = true
                suspected = why
                LockDiary.note("guard: lock screen is missing, $why, trying again")
                if (!LockscreenAccessibilityService.reopen()) AccessGuard.look(c)
                schedule(c, AGAIN_MS)
            }
        }
    }

    private fun record(c: Context, reason: LockGuardPolicy.Reason, fixed: Boolean) {
        LockDiary.note("guard: $reason, " + if (fixed) "recovered" else "NOT recovered")
        val p = prefs(c)
        p.edit().putString("incidents", LockGuardPolicy.write(LockGuardPolicy.read(p.getString("incidents", "")) +
            LockGuardPolicy.Incident(System.currentTimeMillis(), reason, fixed))).apply()
    }

    private fun incidents(c: Context) = LockGuardPolicy.read(prefs(c).getString("incidents", "")).reversed()

    fun report(c: Context) = incidents(c).joinToString("\n") {
        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date(it.at)) + "  ${it.reason}, " +
            if (it.fixed) "recovered" else "not recovered"
    }.ifEmpty { "none" }

    fun status(c: Context): String {
        val all = incidents(c)
        fun t(ms: String, en: String) = IntelligentStudio.t(c, ms, en)
        return if (all.isEmpty()) t("Tiada masalah dikesan", "No problems found")
        else t("${all.count { it.fixed }} dipulihkan, ${all.count { !it.fixed }} tidak", "${all.count { it.fixed }} recovered, ${all.count { !it.fixed }} not")
    }

    fun show(a: Activity) {
        fun t(ms: String, en: String) = IntelligentStudio.t(a, ms, en)
        fun words(reason: LockGuardPolicy.Reason) = when (reason) {
            LockGuardPolicy.Reason.SERVICE_OFF -> t("Accessibility termati", "Accessibility was off")
            LockGuardPolicy.Reason.SERVICE_STOPPED -> t("Accessibility hidup tapi tidak berjalan", "Accessibility was on but not running")
            LockGuardPolicy.Reason.APP_STOPPED -> t("LockStudio terhenti semasa skrin dikunci", "LockStudio stopped while the phone was locked")
            LockGuardPolicy.Reason.NO_PICTURE -> t("Wallpaper tidak sempat dimuatkan", "The wallpaper was not loaded in time")
            LockGuardPolicy.Reason.STUCK -> t("Lockscreen dibuka tapi tidak naik ke depan", "The lock screen opened but did not come to the front")
            LockGuardPolicy.Reason.CLOSED -> t("Lockscreen tertutup sendiri", "The lock screen closed by itself")
            LockGuardPolicy.Reason.NOT_OPENED -> t("Android tidak membuka lockscreen", "Android did not open the lock screen")
        }
        val format = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        val list = incidents(a).joinToString("\n\n") {
            format.format(java.util.Date(it.at)) + "\n" + words(it.reason) + " · " + if (it.fixed) t("dipulihkan", "recovered") else t("tidak dipulihkan", "not recovered")
        }.ifEmpty { t("Belum ada masalah dikesan.", "No problems found so far.") }
        AlertDialog.Builder(a).setTitle(t("Penjaga lockscreen", "Lock screen guard"))
            .setMessage(t("Setiap kali skrin dihidupkan, LockStudio semak yang lockscreen betul-betul keluar. Kalau tidak, ia cuba buka semula dan simpan sebabnya di sini.",
                "Each time the screen turns on, LockStudio checks that the lock screen really appeared. If not, it tries to open it again and keeps the reason here.") + "\n\n" + list)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(t("Laporan masalah", "Problem report")) { _, _ -> LockDiary.show(a) }.show()
    }
}
