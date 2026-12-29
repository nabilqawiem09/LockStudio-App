package com.lockstudio.depth

import android.app.Activity
import android.app.ActivityManager
import android.app.AlertDialog
import android.app.ApplicationExitInfo
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.Choreographer
import android.widget.LinearLayout
import java.io.File
import java.util.Locale

/** [BARU] One place for the health, speed and repair of LockStudio. Every number comes from this phone. */
class DiagnosticsActivity : StudioPage() {
    private class Check(val ok: Boolean, val title: String, val detail: String, val fix: (() -> Unit)? = null)
    private var checks: List<Check>? = null
    private var checking = false
    private var speed: String? = null
    private var measuring = false
    private var numbers: List<Pair<String, String>>? = null

    override fun onResume() {
        checks = null; numbers = null // Permissions may have changed in Android's settings.
        super.onResume()
        look()
    }

    override fun build() {
        val ms = StudioLocale.ms(this)
        title(t("Pusat diagnostik", "Diagnostics center"), t("Semua bacaan diambil terus daripada telefon ini.", "Every reading is taken from this phone."))

        section(t("Pemeriksaan sistem", "System check")).let { box ->
            val found = checks
            if (found == null) note(t("Sedang memeriksa…", "Checking…"), box) else {
                val bad = found.filter { !it.ok }
                row(box, if (bad.isEmpty()) t("Semua baik", "All good") else t("${bad.size} perkara perlu dilihat", "${bad.size} things need a look"),
                    t("${found.size} perkara diperiksa. Tekan untuk senarai penuh.", "${found.size} things checked. Tap for the full list.")) { showChecks(found) }
                bad.forEach { item -> row(box, item.title, item.detail) { item.fix?.invoke() ?: showChecks(found) } }
            }
            row(box, t("Periksa sekarang", "Run system check")) { checks = null; numbers = null; refresh(); look() }
        }

        section(t("Prestasi", "Performance")).let { box ->
            val profile = PerformanceProfile.current(prefs)
            row(box, t("Profil prestasi", "Performance profile"), profile.label(ms) + "\n" + profile.about(ms)) { chooseProfile(this) { refresh() } }
            row(box, t("Ukur kelancaran", "Measure smoothness"), speed ?: t("Lukis lockscreen kau tanpa henti selama 3 saat dan kira bingkainya.", "Draws your lock screen without a break for 3 seconds and counts the frames.")) { measure() }
            numbers?.let { note(it.joinToString("\n") { (name, value) -> "$name: $value" }, box) }
        }

        section(t("Kestabilan", "Stability")).let { box ->
            row(box, t("Penjaga lockscreen", "Lock screen guard"), LockGuard.status(this)) { LockGuard.show(this) }
            row(box, t("Mod selamat", "Safe mode"), SafeMode.status(this)) { SafeMode.show(this) { refresh() } }
            row(box, t("Berhenti terakhir", "Last stop"), lastExit()) { LockDiary.show(this) }
            row(box, t("Servis Android", "Android services"), t("Sambungan dan pemulihan selepas restart", "Connections and recovery after a restart")) { BootRecovery.show(this) }
            row(box, t("Hidupkan semula Accessibility automatik", "Switch accessibility back on automatically")) { AccessGuard.show(this) }
            row(box, t("Kongsi laporan masalah", "Share a problem report"), t("Tanpa isi notifikasi, nama app atau gambar", "Without notification text, app names or pictures")) { LockDiary.show(this) }
        }

        section(t("Pembaikan", "Repair")).let { box ->
            row(box, t("Kosongkan cache sementara", "Clear temporary cache"), t("Wallpaper dan tetapan tidak disentuh.", "The wallpaper and settings are not touched.")) { clearCache() }
            row(box, t("Baiki tetapan rosak", "Repair damaged settings"), t("Hanya tetapan yang tidak sah kembali kepada asal.", "Only settings that are not valid return to their defaults.")) {
                work({ ConfigCheck.repair(applicationContext) }) { result ->
                    say(result.fold({ if (it == 0) t("Tiada tetapan rosak.", "No damaged settings.") else t("$it tetapan dibaiki.", "$it settings repaired.") }, { t("Tidak berjaya.", "It did not work.") }))
                    checks = null; refresh(); look()
                }
            }
            row(box, t("Mulakan semula enjin visual", "Restart the visual engine"), t("LockStudio ditutup dan Android memulakannya semula.", "LockStudio closes and Android starts it again.")) {
                confirm(t("Mulakan semula LockStudio?", "Restart LockStudio?"), t("Lockscreen LockStudio mungkin tiada untuk beberapa saat. Skrin kunci Android kekal aktif.",
                    "The LockStudio lock screen may be missing for a few seconds. Android's lock screen stays active."), t("Mulakan semula", "Restart")) { restart() }
            }
            row(box, t("Kembali ke tetapan asal", "Restore default settings"), t("Wallpaper, profil, mod fokus, rutin, app bank dan kebenaran kekal.", "The wallpaper, profiles, focus modes, routines, bank apps and permissions stay.")) {
                confirm(t("Reset semua tetapan lain?", "Reset all other settings?"), t("Jam, widget, notifikasi, bunyi dan nota widget kembali kepada asal. Satu salinan disimpan dahulu supaya kau boleh patah balik di sini.",
                    "Clock, widgets, notifications, sounds and widget notes return to their defaults. A copy is saved first, so that you can go back here."), "Reset") {
                    act { SettingsSnapshot.reset(applicationContext) }
                }
            }
            val saved = SettingsSnapshot.at(this)
            if (saved > 0) row(box, t("Patah balik sebelum reset atau pembaikan", "Go back to before the reset or repair"), stamp(saved)) {
                confirm(t("Guna salinan ini?", "Use this copy?"), t("Jam, widget, notifikasi dan sistem kembali seperti pada ", "Clock, widgets, notifications and system return to how they were on ") + stamp(saved) + ".", t("Patah balik", "Go back")) {
                    act { SettingsSnapshot.restore(applicationContext) }
                }
            }
        }

        section(t("Salinan rupa jam", "Clock look copy")).let { box ->
            val at = IntelligentStudio.checkpointAt(this)
            row(box, t("Simpan tetapan jam", "Save clock settings"), if (at == 0L) t("Tiada salinan lagi", "No copy yet") else stamp(at)) {
                say(if (IntelligentStudio.checkpoint(this)) t("Disimpan.", "Saved.") else t("Tidak berjaya.", "It did not work.")); refresh()
            }
            if (at > 0L) row(box, t("Pulihkan tetapan jam", "Restore clock settings")) {
                confirm(t("Pulihkan tetapan jam sahaja?", "Restore clock settings only?"), t("Gambar, akses dan PIN Android tidak berubah.", "Photos, access and the Android PIN stay unchanged."), t("Pulihkan", "Restore")) {
                    say(if (IntelligentStudio.restore(this)) t("Dipulihkan.", "Restored.") else t("Tidak berjaya.", "It did not work."))
                }
            }
            row(box, t("Backup semua dalam satu fail", "Back up everything in one file")) { startActivity(Intent(this, BackupActivity::class.java)) }
        }

        section(t("Hentikan", "Stop")).let { box ->
            row(box, t("Matikan LockStudio", "Turn LockStudio off")) {
                confirm(t("Matikan LockStudio?", "Turn LockStudio off?"), t("Sehingga kau hidupkan semula dalam System. Skrin kunci Android kekal aktif.", "Until you turn it on again in System. Android's lock screen stays active."), t("Matikan", "Turn off")) {
                    prefs.edit().putBoolean("overlay_enabled", false).apply(); checks = null; refresh(); look()
                }
            }
        }
    }

    private fun stamp(at: Long) = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(at))
    private fun size(bytes: Long) = String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    private fun time(ms: Double) = String.format(Locale.US, "%.1f ms", ms)

    private fun look() {
        if (checking) return
        checking = true
        work({ check() to read() }) { result ->
            checking = false
            result.onSuccess { checks = it.first; numbers = it.second }.onFailure { checks = emptyList() }
            refresh()
        }
    }

    /** Off the main thread. */
    private fun check(): List<Check> {
        val c = applicationContext
        val p = DepthStore.prefs(c)
        fun settings(action: String): () -> Unit = { runCatching { startActivity(Intent(action)) } }
        val access = BankShield.accessibilityEnabled(c)
        val paused = p.getBoolean(BankShield.PREF_PAUSED_BY_US, false)
        val listener = getSystemService(android.app.NotificationManager::class.java)
            .isNotificationListenerAccessGranted(android.content.ComponentName(c, LockNotificationService::class.java))
        val damaged = ConfigCheck.damaged(p.all)
        val free = filesDir.usableSpace
        val files = DepthStore.withActiveLayers(c) { dir ->
            dir == null && DepthStore.hasArtwork(c) || dir != null && listOf("background.png", "foreground.png").all { name ->
                val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                android.graphics.BitmapFactory.decodeFile(File(dir, name).path, o); o.outWidth > 0
            }
        }
        return listOf(
            Check(p.getBoolean("overlay_enabled", false), "LockStudio", if (p.getBoolean("overlay_enabled", false)) t("Dihidupkan", "Turned on") else t("Dimatikan. Hidupkan di System.", "Turned off. Turn it on in System.")),
            Check(access || paused, "Accessibility", when {
                paused -> t("Berehat sementara app bank dibuka", "Resting while a bank app is open")
                !access -> t("Belum dibenarkan. Tekan untuk buka tetapan.", "Not allowed yet. Tap to open the settings.")
                LockscreenAccessibilityService.recoveryConnected -> t("Bersambung", "Connected")
                else -> t("Dibenarkan, menunggu sambungan", "Allowed, waiting for the connection")
            }, settings(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
            Check(listener && LockNotificationService.connected, t("Akses notifikasi", "Notification access"), when {
                !listener -> t("Belum dibenarkan. Tekan untuk buka tetapan.", "Not allowed yet. Tap to open the settings.")
                LockNotificationService.connected -> t("Bersambung", "Connected")
                else -> t("Dibenarkan, menunggu sambungan", "Allowed, waiting for the connection")
            }, settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
            Check(files, "Wallpaper", if (files) t("Fail boleh dibaca", "The files can be read") else t("Tiada wallpaper atau fail rosak. Pilih semula gambar.", "No wallpaper, or its files are damaged. Choose the picture again.")),
            Check(damaged.isEmpty(), t("Tetapan", "Settings"), if (damaged.isEmpty()) t("Semua sah", "All valid") else t("${damaged.size} rosak. Guna \"Baiki tetapan rosak\" di bawah.", "${damaged.size} damaged. Use \"Repair damaged settings\" below.")),
            Check(!SafeMode.reduced, t("Mod selamat", "Safe mode"), SafeMode.status(c)) { SafeMode.show(this) { refresh() } },
            Check(free > 300L * 1048576, t("Ruang kosong", "Free space"), size(free)),
            Check(getSystemService(PowerManager::class.java).currentThermal() < 3, t("Suhu telefon", "Phone heat"), heat(getSystemService(PowerManager::class.java).currentThermal())),
        )
    }
    private fun PowerManager.currentThermal() = if (Build.VERSION.SDK_INT >= 29) currentThermalStatus else 0
    private fun heat(status: Int) = if (Build.VERSION.SDK_INT < 29) t("Android ini tidak memberi bacaan", "This Android gives no reading") else when (status) {
        0 -> t("Biasa", "Normal"); 1 -> t("Sedikit panas", "Slightly warm"); 2 -> t("Panas sederhana", "Moderately warm"); else -> t("Terlalu panas", "Too hot")
    }

    private fun showChecks(list: List<Check>) {
        AlertDialog.Builder(this).setTitle(t("Pemeriksaan sistem", "System check"))
            .setMessage(list.joinToString("\n\n") { (if (it.ok) "✓  " else "✕  ") + it.title + "\n" + it.detail })
            .setPositiveButton(android.R.string.ok, null).show()
    }

    private fun read(): List<Pair<String, String>> {
        val c = applicationContext
        val none = t("belum diukur", "not measured yet")
        val memory = android.os.Debug.MemoryInfo().also { android.os.Debug.getMemoryInfo(it) }
        val lock = FrameStats.lock.summary()
        val pm = getSystemService(PowerManager::class.java)
        return listOf(
            t("Bingkai lockscreen", "Lock screen frames") to (lock?.let { time(it.average) + t(" purata, ", " average, ") + time(it.slow95) + t(" untuk 95%, ", " for 95%, ") +
                String.format(Locale.US, "%.1f%%", it.latePercent) + t(" lewat (${it.frames} bingkai)", " late (${it.frames} frames)") } ?: none),
            t("Masa lukis (CPU)", "Drawing time (CPU)") to (LockPerformance.drawTime()?.let(::time) ?: none),
            t("Lockscreen pertama selepas mula", "First lock screen after a start") to (Measured.coldStart(c).takeIf { it >= 0 }?.let { "$it ms, " + stamp(Measured.coldStartAt(c)) } ?: none),
            t("Buka fail wallpaper", "Opening the wallpaper") to (Measured.decode(c).takeIf { it >= 0 }?.let { "$it ms" } ?: none),
            t("Memori app", "App memory") to size(memory.totalPss * 1024L),
            t("Cache kaca dalam memori", "Glass cache in memory") to size(OpticalTextureCache.bytes().toLong()),
            t("Fail sementara", "Temporary files") to size(cacheDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }),
            t("Penjimat bateri Android", "Android battery saver") to if (pm.isPowerSaveMode) t("hidup", "on") else t("mati", "off"),
            t("Suhu", "Heat") to heat(pm.currentThermal()),
        )
    }

    private fun lastExit(): String {
        if (Build.VERSION.SDK_INT < 30) return t("Android ini tidak menyimpan sebabnya", "This Android does not keep the reason")
        val exit = runCatching { getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() }.getOrNull()
            ?: return t("Tiada rekod", "No record")
        val why = when (exit.reason) {
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> t("Ralat dalam app", "An error in the app")
            ApplicationExitInfo.REASON_ANR -> t("App tidak menjawab", "The app did not respond")
            ApplicationExitInfo.REASON_LOW_MEMORY -> t("Memori telefon tidak cukup", "The phone was short of memory")
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_USER_STOPPED -> t("Dihentikan oleh pengguna atau kemas kini", "Stopped by the user or an update")
            ApplicationExitInfo.REASON_EXIT_SELF -> t("App menutup dirinya", "The app closed itself")
            else -> t("Dihentikan oleh Android", "Stopped by Android")
        }
        return why + ", " + stamp(exit.timestamp)
    }

    /** Draws the user's own lock screen on this screen, at full size, and times it. */
    private fun measure() {
        if (measuring) return
        measuring = true
        val app = applicationContext
        work({ DepthStore.load(app) }) { result ->
            val layers = result.getOrNull()
            val view = object : MultiStyleDepthClockView(this@DiagnosticsActivity) {}.apply { layerProvider = { layers }; animateClock = true }
            val frame = StudioScreenFrame(this).apply { addView(view) }
            val dialog = AlertDialog.Builder(this).setTitle(t("Mengukur…", "Measuring…")).setView(LinearLayout(this).apply {
                setPadding(dp(16), dp(8), dp(16), dp(16)); addView(frame, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * .6f).toInt()))
            }).setCancelable(false).create()
            dialog.show()
            val host = dialog.window
            val window = FrameWindow(720)
            @Suppress("DEPRECATION") val hz = windowManager.defaultDisplay.refreshRate.takeIf { it > 0 } ?: 60f
            val listener = android.view.Window.OnFrameMetricsAvailableListener { _, m, _ -> window.add(m.getMetric(android.view.FrameMetrics.TOTAL_DURATION) / 1e6, 1000.0 / hz) }
            var start = 0L
            var last = 0L
            var frames = 0
            Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                override fun doFrame(now: Long) {
                    if (start == 0L) start = now
                    val elapsed = (now - start) / 1e6
                    // The first moments build the drawing programs and say nothing about smoothness.
                    if (elapsed >= WARM_MS && last == 0L) { last = now; runCatching { host?.addOnFrameMetricsAvailableListener(listener, android.os.Handler(mainLooper)) } }
                    else if (last != 0L) frames++
                    if (elapsed < WARM_MS + RUN_MS && !isDestroyed && dialog.isShowing) { view.invalidate(); Choreographer.getInstance().postFrameCallback(this); return }
                    runCatching { host?.removeOnFrameMetricsAvailableListener(listener) }
                    measuring = false
                    if (isDestroyed) return
                    val seconds = (now - last) / 1e9
                    val s = window.summary()
                    speed = if (last == 0L || seconds <= 0) null else String.format(Locale.US, "%.0f FPS", frames / seconds) + t(" daripada ", " of ") + String.format(Locale.US, "%.0f", hz) +
                        (s?.let { "\n" + time(it.average) + t(" purata, ", " average, ") + time(it.slow95) + t(" untuk 95%, ", " for 95%, ") + String.format(Locale.US, "%.1f%%", it.latePercent) + t(" lewat", " late") } ?: "")
                    dialog.dismiss()
                    refresh()
                }
            })
        }
    }

    private fun clearCache() = work({
        var freed = OpticalTextureCache.bytes().toLong()
        OpticalTextureCache.clear()
        // A download or restore that is running now keeps its files.
        val old = System.currentTimeMillis() - 10 * 60_000L
        cacheDir.walkBottomUp().filter { it != cacheDir && it.lastModified() < old }.forEach { val n = if (it.isFile) it.length() else 0L; if (it.delete()) freed += n }
        freed
    }) { result ->
        say(result.fold({ t("${size(it)} dikosongkan.", "${size(it)} cleared.") }, { t("Tidak berjaya.", "It did not work.") }))
        numbers = null; refresh(); look()
    }

    private fun act(task: () -> Unit) = work(task) { result ->
        if (result.isFailure) say(t("Tidak berjaya. Tiada apa berubah.", "It did not work. Nothing changed.")) else {
            LockscreenAccessibilityService.reloadPicture()
            startActivities(arrayOf(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK), Intent(this, DiagnosticsActivity::class.java)))
        }
    }

    private fun restart() {
        val app = applicationContext
        LockDiary.note("visual engine restarted by the user")
        BootRecovery.returnSoon(app)
        // Leaves the diary and the settings a moment to reach the storage.
        window.decorView.postDelayed({ finishAndRemoveTask(); android.os.Process.killProcess(android.os.Process.myPid()) }, 600L)
    }

    companion object {
        private const val WARM_MS = 700.0
        private const val RUN_MS = 3000.0
        internal fun chooseProfile(a: Activity, changed: () -> Unit = {}) {
            val ms = StudioLocale.ms(a)
            val p = DepthStore.prefs(a)
            val all = PerformanceProfile.entries
            AlertDialog.Builder(a).setTitle(if (ms) "Profil prestasi" else "Performance profile")
                .setSingleChoiceItems(all.map { it.label(ms) + "\n" + it.about(ms) }.toTypedArray(), all.indexOf(PerformanceProfile.current(p))) { dialog, i ->
                    dialog.dismiss(); PerformanceProfile.save(p, all[i]); changed()
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
    }
}
