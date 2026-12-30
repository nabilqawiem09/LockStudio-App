package com.lockstudio.depth

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import java.io.File
import java.util.concurrent.Executors

// [BARU] Every way Android starts this app passes here first.
class LockStudioApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LockDiary.install(this)
        SafeMode.install(this)
        runCatching { LockGuard.install(this) }
        runCatching { AccessGuard.watch(this) }
        runCatching { RoutineEngine.install(this) } // [BARU]
        runCatching { StudioLink.start(this) } // [BARU] Studio Connect: looks for the launcher once the first lock screen is drawn.
    }
}

internal object DiaryFormat {
    const val MAX_LINES = 400
    const val MAX_LINE = 300

    fun line(time: String, text: String) = "$time  " + text.replace('\n', ' ').replace('\r', ' ').take(MAX_LINE)

    fun trim(lines: List<String>): List<String> = if (lines.size <= MAX_LINES) lines else lines.takeLast(MAX_LINES * 3 / 4)

    // Android's record of a freeze lists every thread. The main one, and the one it waits for, say why.
    fun freeze(trace: Sequence<String>): List<String> {
        val threads = mutableListOf<MutableList<String>>()
        for (line in trace) {
            if (line.startsWith("\"")) threads.add(mutableListOf(line.substringBefore(" prio=")))
            else if (line.isBlank()) { if (threads.lastOrNull()?.isNotEmpty() == true) threads.add(mutableListOf()) }
            else line.trim().let { if (it.startsWith("at ") || it.startsWith("- ")) threads.lastOrNull()?.add("  $it") }
        }
        val main = threads.firstOrNull { it.firstOrNull() == "\"main\"" } ?: return emptyList()
        val others = threads.filter { it !== main && it.any { line -> "com.lockstudio" in line } }
        return listOf("FROZEN") + main.take(24) + others.take(3).flatMap { it.take(12) }
    }

    // Exception messages can quote user content, so only types and code positions are kept.
    fun crash(error: Throwable): List<String> {
        val out = mutableListOf<String>()
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 4) {
            out.add((if (depth == 0) "CRASH " else "caused by ") + current.javaClass.name)
            current.stackTrace.take(if (depth == 0) 14 else 8).forEach { out.add("  at $it") }
            current = current.cause?.takeIf { it !== current }
            depth++
        }
        return out
    }
}

// [BARU] A small history of the lock screen, kept on this phone only. It holds no
// notification, app name or picture. It leaves the phone only when the user shares it.
internal object LockDiary {
    private const val FILE = "lock_diary.txt"
    private val worker by lazy { Executors.newSingleThreadExecutor() }
    @Volatile private var app: Context? = null

    /** Which of the app's own screens are showing, apart from the lock screen. */
    private class Screens : Application.ActivityLifecycleCallbacks {
        private val started = java.util.concurrent.atomic.AtomicInteger()
        override fun onActivityStarted(a: Activity) { if (a !is NativeLockActivity) started.incrementAndGet() }
        override fun onActivityStopped(a: Activity) { if (a !is NativeLockActivity && started.decrementAndGet() == 0) { RoutineEngine.check(1500L); StudioLink.resume() } }
        override fun onActivityCreated(a: Activity, state: android.os.Bundle?) {
            // A screen that fails while it is being created has not started yet.
            if (a !is NativeLockActivity) opening = true
        }
        override fun onActivityResumed(a: Activity) { opening = false }
        override fun onActivityPaused(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, state: android.os.Bundle) {}
        override fun onActivityDestroyed(a: Activity) { opening = false }
        @Volatile private var opening = false
        fun busy() = started.get() > 0 || opening
    }
    private val screens = Screens()
    /** Whether one of the app's own screens is open, apart from the lock screen. */
    fun screensOpen() = screens.busy()

    fun install(context: Application) {
        app = context
        context.registerActivityLifecycleCallbacks(screens)
        val next = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { SafeMode.crashed(context) }
            runCatching { write(context, DiaryFormat.crash(error)) }
            // Android answers a second crash with a "keeps stopping" dialog and leaves the app hanging
            // behind it, without a lock screen, until someone taps it. Ending the process here lets
            // Android start the services again at once. With a settings screen open, Android decides.
            if (!screens.busy() && runCatching { DepthStore.prefs(context).getBoolean("overlay_enabled", false) }.getOrDefault(false)) {
                runCatching { BootRecovery.returnSoon(context) }
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
            next?.uncaughtException(thread, error)
        }
        note("app started, " + version(context))
    }

    fun note(text: String) {
        val c = app ?: return
        val at = now()
        runCatching { worker.execute { runCatching { append(c, listOf(DiaryFormat.line(at, text))) } } }
    }

    private fun now() = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT).format(java.util.Date())

    private fun write(c: Context, lines: List<String>) {
        val at = now()
        append(c, lines.map { DiaryFormat.line(at, it) })
    }

    @Synchronized private fun append(c: Context, lines: List<String>) {
        val file = File(c.filesDir, FILE)
        file.appendText(lines.joinToString("\n", postfix = "\n"))
        if (file.length() > 60_000L) {
            val kept = DiaryFormat.trim(file.readLines())
            val tmp = File(c.filesDir, "$FILE.tmp")
            tmp.writeText(kept.joinToString("\n", postfix = "\n"))
            if (!tmp.renameTo(file)) tmp.delete()
        }
    }

    @Synchronized private fun read(c: Context): List<String> =
        File(c.filesDir, FILE).takeIf { it.isFile }?.readLines().orEmpty()

    private fun version(c: Context): String = runCatching {
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        "" + info.versionName + " (" + info.longVersionCode + ")"
    }.getOrDefault("?")

    private fun exits(c: Context): List<String> {
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        return runCatching {
            val format = java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.ROOT)
            c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 12).map {
                format.format(java.util.Date(it.timestamp)) + "  " + reason(it.reason) + ", status " + it.status
            }
        }.getOrDefault(emptyList())
    }

    private fun reason(code: Int) = when (code) {
        ApplicationExitInfo.REASON_ANR -> "not responding"
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency died"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource use"
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited itself"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "failed to start"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission changed"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by signal"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "stopped by user or update"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user stopped"
        else -> "other ($code)"
    }

    fun report(c: Context): String {
        val p = DepthStore.prefs(c)
        fun yes(value: Boolean) = if (value) "yes" else "no"
        return buildString {
            append("LockStudio ").append(version(c)).append('\n')
            append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append(", Android ")
                .append(Build.VERSION.RELEASE).append(" (").append(Build.VERSION.SDK_INT).append(")\n")
            append("Lock screen on: ").append(yes(p.getBoolean("overlay_enabled", false)))
            append(", native engine: ").append(yes(p.getBoolean("native_engine", true))).append('\n')
            append("Accessibility enabled: ").append(yes(BankShield.accessibilityEnabled(c)))
            append(", connected: ").append(yes(LockscreenAccessibilityService.recoveryConnected)).append('\n')
            append("Notification access connected: ").append(yes(LockNotificationService.connected)).append('\n')
            append("Automatic switch-on: ").append(yes(AccessGuard.enabled(c)))
            append(", secure settings granted: ").append(yes(BankShield.canWriteSecureSettings(c))).append('\n')
            append("Bank shield: ").append(yes(BankShield.isEnabled(c)))
            append(", paused: ").append(yes(p.getBoolean(BankShield.PREF_PAUSED_BY_US, false)))
            append(", usage access: ").append(yes(BankShield.hasUsageAccess(c))).append('\n')
            append("Safe mode: ").append(if (SafeMode.plain) "plain clock" else if (SafeMode.reduced) "effects off" else "no").append('\n')
            append("Wallpaper files: ").append(yes(DepthStore.hasArtwork(c)))
            append("\n\nTimes the lock screen was missing:\n").append(LockGuard.report(c)).append("\n\nWhy Android stopped the app:\n")
            append(exits(c).ifEmpty { listOf("none recorded") }.joinToString("\n"))
            append("\n\nHistory:\n").append(read(c).takeLast(250).joinToString("\n"))
        }
    }

    fun show(a: Activity) {
        val ms = StudioLocale.ms(a)
        fun t(m: String, e: String) = if (ms) m else e
        worker.execute {
            val text = runCatching { report(a.applicationContext) }.getOrElse { "Report failed: " + it.javaClass.name }
            a.runOnUiThread {
                if (a.isFinishing || a.isDestroyed) return@runOnUiThread
                AlertDialog.Builder(a).setTitle(t("Laporan masalah", "Problem report"))
                    .setMessage(t("Tiada isi notifikasi, nama app atau gambar dalam laporan ini.\n\n",
                        "This report has no notification text, app names or pictures.\n\n") + text)
                    .setPositiveButton(t("Kongsi laporan", "Share report")) { _, _ ->
                        runCatching {
                            a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_SUBJECT, "LockStudio").putExtra(Intent.EXTRA_TEXT, text), null))
                        }.onFailure { Log.w("LockDiary", "Cannot share report", it) }
                    }
                    .setNeutralButton(t("Salin", "Copy")) { _, _ ->
                        a.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("LockStudio", text))
                    }
                    .setNegativeButton(android.R.string.cancel, null).show()
            }
        }
    }
}
