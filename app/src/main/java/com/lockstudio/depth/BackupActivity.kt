package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// [BARU] One-file backup, and the permissions to grant again after a reinstall.
class BackupActivity : Activity() {
    private fun t(ms: String, en: String) = if (StudioLocale.ms(this)) ms else en
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = StudioSettingsUi.dp(this@BackupActivity, 18)
            setPadding(pad, pad, pad, pad)
        }
        val scroll = ScrollView(this).apply { fitsSystemWindows = true; addView(root) }
        root.addView(TextView(this).apply {
            textSize = 14f
            text = t("Satu fail simpan semua yang kau buat dalam LockStudio: wallpaper, profil, jam, widget, bunyi dan senarai app bank. Fail ini ada gambar dan nota widget kau, jadi simpan di tempat peribadi.",
                "One file keeps everything you made in LockStudio: wallpaper, profiles, clocks, widgets, sounds and the bank app list. It contains your pictures and widget notes, so keep it somewhere private.")
        })
        val backup = StudioSettingsUi.section(root, t("Backup", "Backup"))
        StudioSettingsUi.row(backup, t("Simpan semua ke satu fail", "Save everything to one file")) {
            val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
            pick(Intent(Intent.ACTION_CREATE_DOCUMENT).putExtra(Intent.EXTRA_TITLE, "LockStudio-backup-$day.zip"), SAVE)
        }
        StudioSettingsUi.row(backup, t("Pulihkan dari fail", "Restore from a file")) {
            pick(Intent(Intent.ACTION_OPEN_DOCUMENT), RESTORE) // The file is checked first, then the user chooses the parts.
        }
        val access = StudioSettingsUi.section(root, t("Kebenaran selepas pasang semula", "Permissions after a reinstall"))
        StudioSettingsUi.row(access, "1. Accessibility") { open(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
        StudioSettingsUi.row(access, "2. " + t("Akses notifikasi", "Notification access")) { open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
        StudioSettingsUi.row(access, "3. Usage access") { open(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
        StudioSettingsUi.row(access, "4. " + t("Kebenaran perisai bank (LADB)", "Bank shield permission (LADB)")) {
            startActivity(Intent(this, BankShieldActivity::class.java))
        }
        setContentView(scroll)
    }

    private fun open(action: String) {
        runCatching { startActivity(Intent(action)) }
    }

    private fun pick(intent: Intent, request: Int) {
        if (busy) return
        runCatching { startActivityForResult(intent.addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip"), request) }
            .onFailure { say(t("Pemilih fail tidak tersedia.", "No file picker is available.")) }
    }

    @Deprecated("Platform result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode == RESULT_OK && !busy && (requestCode == SAVE || requestCode == RESTORE)) run(uri, requestCode)
    }

    private fun <T> work(name: String, task: () -> T, done: (Result<T>) -> Unit) {
        busy = true
        val progress = AlertDialog.Builder(this).setCancelable(false).setMessage(t("Sekejap…", "One moment…")).show()
        Thread {
            val result = runCatching(task).onFailure {
                Log.w("LockStudioBackup", "Backup task failed", it)
                LockDiary.note(name + " failed: " + it.javaClass.simpleName)
            }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                progress.dismiss()
                done(result)
            }
        }.start()
    }

    private fun run(uri: Uri, request: Int) {
        if (request == SAVE) work("backup", { requireNotNull(contentResolver.openOutputStream(uri, "wt")).use { FullBackup.write(applicationContext, it) } }) {
            say(if (it.isSuccess) t("Backup siap disimpan.", "Backup saved.") else t("Backup tidak berjaya. Fail itu jangan digunakan.", "Backup failed. Do not use that file."))
        } else work("reading the backup", { requireNotNull(contentResolver.openInputStream(uri)).use { FullBackup.open(applicationContext, it) } }) {
            it.onSuccess(::askParts).onFailure {
                say(t("Fail ini rosak atau bukan backup LockStudio yang lengkap. Tiada apa yang berubah.",
                    "This file is damaged or is not a complete LockStudio backup. Nothing was changed."))
            }
        }
    }

    // [BARU] The whole file is checked by now; nothing changes before the last button.
    private fun askParts(backup: FullBackup.Opened) {
        val ms = StudioLocale.ms(this)
        val parts = BackupPart.entries.filter { it in backup.parts }
        val chosen = BooleanArray(parts.size) { true }
        val made = if (backup.created > 0) java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(backup.created)) + " · " + backup.version else ""
        var used = false
        AlertDialog.Builder(this).setTitle(t("Pulihkan bahagian mana?", "Which parts to restore?") + if (made.isEmpty()) "" else "\n" + made)
            .setMultiChoiceItems(parts.map { it.label(ms) }.toTypedArray(), chosen) { _, i, on -> chosen[i] = on }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(t("Ganti yang dipilih", "Replace the chosen parts")) { _, _ ->
                val wanted = parts.filterIndexed { i, _ -> chosen[i] }.toSet()
                if (wanted.isEmpty()) return@setPositiveButton
                used = true
                work("restore", { try { FullBackup.apply(applicationContext, backup, wanted) } finally { backup.close() } }) { result ->
                    if (result.isSuccess) restored() else say(t("Tidak berjaya. Semua dikembalikan seperti sebelum ini.", "It did not work. Everything was put back as it was."))
                }
            }
            .setOnDismissListener { if (!used) backup.close() }.show()
    }

    private fun restored() {
        BankShield.start(this)
        AlertDialog.Builder(this).setCancelable(false)
            .setMessage(t("Semua dah dipulihkan. Kalau ini pemasangan baru, bagi semula kebenaran di skrin ini.",
                "Everything is restored. On a new installation, grant the permissions on this screen again."))
            .setPositiveButton(android.R.string.ok) { _, _ ->
                startActivities(arrayOf(Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    Intent(this, BackupActivity::class.java)))
            }.show()
    }

    private fun say(text: String) {
        AlertDialog.Builder(this).setMessage(text).setPositiveButton(android.R.string.ok, null).show()
    }

    private companion object {
        const val SAVE = 651
        const val RESTORE = 652
    }
}
