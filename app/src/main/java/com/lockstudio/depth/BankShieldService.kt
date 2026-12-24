package com.lockstudio.depth

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log

// [BARU] Foreground watcher for Bank Shield. It observes which app is in the
// foreground (Android usage access) and keeps LockStudio's accessibility service
// genuinely OFF while a banking app is in use, then genuinely ON again once the
// user leaves it. All toggling goes through Settings.Secure (WRITE_SECURE_SETTINGS);
// nothing about the bank or the setting is faked or hidden.
class BankShieldService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { DepthStore.prefs(this) }
    private var lastForeground: String? = null
    private var screenOn = true
    private var screenReceiver: BroadcastReceiver? = null

    private var unlockedAt = 0L
    private var shownText: String? = null
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }

    private val poll = object : Runnable {
        override fun run() {
            tick()
            if (screenOn) handler.postDelayed(this, BankShieldPolicy.nextCheck(
                prefs.getBoolean(BankShield.PREF_PAUSED_BY_US, false), SystemClock.elapsedRealtime() - unlockedAt))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundSafely(notification(activeText()))
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> { screenOn = true; schedule() }
                    Intent.ACTION_SCREEN_OFF -> { screenOn = false; onScreenOff() }
                    Intent.ACTION_USER_PRESENT -> { unlockedAt = SystemClock.elapsedRealtime(); schedule() }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else
            @Suppress("UnspecifiedRegisterReceiverFlag") registerReceiver(receiver, filter)
        screenReceiver = receiver
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // [BARU] If the feature was turned off, or the one-time permission is gone,
        // stand down cleanly after restoring accessibility.
        if (!BankShield.isEnabled(this)) { restoreIfPaused(); stopSelf(); return START_NOT_STICKY }
        if (!BankShield.canWriteSecureSettings(this)) {
            notifyNeedsPermission()
            stopSelf(); return START_NOT_STICKY
        }
        schedule()
        return START_STICKY
    }

    private fun schedule() {
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    private fun tick() {
        if (!BankShield.isEnabled(this)) { restoreIfPaused(); stopSelf(); return }
        if (!BankShield.canWriteSecureSettings(this)) { notifyNeedsPermission(); stopSelf(); return }

        apply(BankShieldPolicy.act(bankInFront(), keyguard.isKeyguardLocked,
            BankShield.accessibilityEnabled(this), prefs.getBoolean(BankShield.PREF_PAUSED_BY_US, false),
            BankShield.pausedForMs()))
    }

    // Null when Android gives no answer, so that a pause is not ended on a guess.
    private fun bankInFront(): Boolean? {
        val fg = foregroundPackage() ?: lastForeground
        if (fg != null) lastForeground = fg
        if (fg == null && !BankShield.hasUsageAccess(this)) return null
        return BankShield.isBankPackage(this, fg)
    }

    private fun apply(act: BankShieldPolicy.Act) {
        when (act) {
            BankShieldPolicy.Act.PAUSE -> {
                // [BARU] A bank is open: turn our accessibility service genuinely off.
                BankShield.markPaused(this, true)
                if (BankShield.disableAccessibility(this)) {
                    LockDiary.note("bank shield: paused")
                } else BankShield.markPaused(this, false)
            }
            // [BARU] Only ever reverse our OWN pause; never force accessibility on
            // if the user turned it off themselves for another reason.
            BankShieldPolicy.Act.RESUME -> if (BankShield.enableAccessibility(this)) {
                BankShield.markPaused(this, false)
                LockDiary.note("bank shield: resumed")
            }
            BankShieldPolicy.Act.CLEAR -> BankShield.markPaused(this, false)
            BankShieldPolicy.Act.NONE -> {}
        }
        updateNotification(if (prefs.getBoolean(BankShield.PREF_PAUSED_BY_US, false))
            pausedText(lastForeground) else activeText())
    }

    // [BARU] Checks stop with the display. A pause always ends here, even with a bank
    // app still open, because the next wake must show the lock screen. After the
    // unlock the bank app is noticed again and the pause starts over.
    private fun onScreenOff() {
        handler.removeCallbacks(poll)
        if (!BankShield.canWriteSecureSettings(this)) return
        apply(BankShieldPolicy.act(null, true, BankShield.accessibilityEnabled(this),
            prefs.getBoolean(BankShield.PREF_PAUSED_BY_US, false), BankShield.pausedForMs()))
    }

    private fun restoreIfPaused() {
        if (prefs.getBoolean(BankShield.PREF_PAUSED_BY_US, false) &&
            BankShield.canWriteSecureSettings(this) && !BankShield.accessibilityEnabled(this)) {
            BankShield.enableAccessibility(this)
        }
        prefs.edit().putBoolean(BankShield.PREF_PAUSED_BY_US, false).apply()
    }

    private fun foregroundPackage(): String? = runCatching {
        val usm = getSystemService(UsageStatsManager::class.java) ?: return null
        val end = System.currentTimeMillis()
        val events = usm.queryEvents(end - if (lastForeground == null) 3_600_000L else 15_000L, end)
        val event = UsageEvents.Event()
        var pkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND ||
                event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                if (!BankShieldPolicy.isAbove(event.packageName, event.className)) pkg = event.packageName
            }
        }
        pkg
    }.getOrNull()

    // ---- Notification ------------------------------------------------------

    private fun ms() = StudioLocale.ms(this)
    private fun activeText() =
        if (ms()) "Perisai bank aktif — app bank boleh dibuka" else "Bank shield active — banking apps can open"
    private fun pausedText(pkg: String?): String {
        val label = pkg?.let { appLabel(it) } ?: (if (ms()) "app bank" else "the banking app")
        return if (ms()) "Dijeda untuk $label — accessibility dimatikan sementara"
        else "Paused for $label — accessibility off while you bank"
    }
    private fun appLabel(pkg: String): String? = runCatching {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL, "Bank Shield", NotificationManager.IMPORTANCE_LOW).apply {
            description = "LockStudio bank shield status"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, BankShieldActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(if (ms()) "LockStudio · Perisai bank" else "LockStudio · Bank shield")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun startForegroundSafely(n: Notification) = runCatching {
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(NOTE_ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else
            startForeground(NOTE_ID, n)
    }.onFailure { Log.w("BankShield", "startForeground failed", it) }

    private fun updateNotification(text: String) = runCatching {
        if (text == shownText) return@runCatching
        shownText = text
        getSystemService(NotificationManager::class.java)?.notify(NOTE_ID, notification(text))
    }

    private fun notifyNeedsPermission() = runCatching {
        val nm = getSystemService(NotificationManager::class.java) ?: return@runCatching
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, BankShieldActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(if (ms()) "Perisai bank perlu setup" else "Bank shield needs setup")
            .setContentText(if (ms()) "Ketuk untuk langkah bagi kebenaran sekali" else "Tap for the one-time permission steps")
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify(NOTE_ID + 1, note)
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        screenReceiver?.let { runCatching { unregisterReceiver(it) } }
        screenReceiver = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "bank_shield"
        private const val NOTE_ID = 4711
    }
}
