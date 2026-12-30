package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Make focus modes, give each its own wallpaper, and switch between them. */
class FocusModesActivity : Activity() {
    private lateinit var root: LinearLayout
    private var busy = false
    private fun t(ms: String, en: String) = if (StudioLocale.ms(this)) ms else en
    private fun dp(n: Int) = FlowUi.dp(this, n)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FlowUi.apply(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(28)) }
        val scroll = ScrollView(this).apply { fitsSystemWindows = true; addView(root) }
        FlowUi.page(this, scroll)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    private fun show() {
        root.removeAllViews()
        val modes = FocusModes.list(this)
        val active = FocusModes.active(this)
        root.addView(TextView(this).apply {
            text = t("Mod fokus", "Focus modes"); textSize = 28f; typeface = FlowUi.medium
            setTextColor(FlowUi.ink(context)); setPadding(dp(6), dp(8), dp(6), dp(4))
        })
        root.addView(TextView(this).apply {
            text = t("Setiap mod simpan wallpaper, jam dan widget lockscreen sendiri. Apa yang diubah semasa mod itu hidup kekal dalam mod itu.",
                "Every mode keeps its own lock screen wallpaper, clock and widgets. What you change while a mode is on stays in that mode.")
            textSize = 14f; setTextColor(FlowUi.muted(context)); setPadding(dp(6), 0, dp(6), 0)
        })
        val list = StudioSettingsUi.section(root, t("Pilih mod", "Choose a mode"))
        list.setPadding(0, 0, 0, 0)
        row(list, null, active == null)
        for (mode in modes) row(list, mode, mode.id == active?.id)
        root.addView(Button(this).apply {
            text = t("Mod baru", "New mode"); textSize = 16f; typeface = FlowUi.medium
            setTextColor(FlowUi.onAccent(context)); background = getDrawable(R.drawable.flow_button_accent)
            setOnClickListener {
                if (modes.size >= FocusModePolicy.LIMIT) say(t("Paling banyak ${FocusModePolicy.LIMIT} mod.", "At most ${FocusModePolicy.LIMIT} modes."))
                else askName(t("Mod baru", "New mode"), "") { name -> work({ FocusModes.create(applicationContext, name) }) { offerWallpaper(name) } }
            }
        }, LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(16) })

        // [BARU] Modes that turn on by themselves.
        val auto = StudioSettingsUi.section(root, t("Automatik", "Automatic"))
        val routines = RoutineEngine.list(this)
        FlowUi.row(StudioSettingsUi.row(auto, "") { startActivity(Intent(this, RoutinesActivity::class.java)) },
            t("Rutin automatik", "Routines"), when {
                routines.isEmpty() -> t("Hidupkan mod ikut masa, cas, Bluetooth dan lain-lain", "Turn modes on by time, charging, Bluetooth and more")
                !RoutineEngine.on(this) -> t("Dijeda", "Paused")
                else -> t("${routines.count { it.enabled }} hidup", "${routines.count { it.enabled }} on")
            })
        // [BARU] The launcher's modes, when it is on this phone.
        FlowUi.row(StudioSettingsUi.row(auto, "") { startActivity(Intent(this, StudioConnectActivity::class.java)) },
            "Studio Connect", StudioConnectActivity.status(this, StudioLink.get(this).status))
        val fast = StudioSettingsUi.section(root, t("Tukar dengan cepat", "Switch quickly"))
        val side = listOf(true, false).firstOrNull { LockShortcutPolicy.read(this, it) == "focus" }
        val button = StudioSettingsUi.row(fast, "") { chooseButton(side) }
        FlowUi.row(button, t("Butang pada lockscreen", "Lock screen button"), when (side) {
            true -> t("Kiri", "Left"); false -> t("Kanan", "Right"); null -> t("Tiada", "None")
        })
        if (Build.VERSION.SDK_INT >= 33) StudioSettingsUi.row(fast, t("Tambah ke Quick Settings", "Add to Quick Settings")) {
            getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(this, FocusTile::class.java),
                getString(R.string.focus_tile), Icon.createWithResource(this, R.drawable.flow_ic_focus), mainExecutor) {
                if (it == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) say(t("Sudah ada dalam Quick Settings.", "Already in Quick Settings."))
            }
        }
    }

    private fun row(list: LinearLayout, mode: FocusMode?, on: Boolean) {
        val title = mode?.name ?: t("Biasa", "Normal")
        val view = FlowUi.start(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), dp(10), dp(6), dp(10)); minimumHeight = dp(92)
            background = FlowUi.touch(context); isClickable = true; isFocusable = true
            contentDescription = title + if (on) t(", sedang digunakan", ", in use") else ""
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                if (!on) work({ FocusModes.switch(applicationContext, mode?.id) }) {}
            }
        })
        val picture = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true
            background = FlowUi.shape(context, FlowUi.raised(context), 10)
        }
        view.addView(picture, LinearLayout.LayoutParams(dp(40), dp(72)))
        thumbnail(picture, mode)
        view.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(8), 0)
            addView(TextView(context).apply {
                text = title; textSize = 16f; setTextColor(FlowUi.ink(context)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            })
            if (on) addView(TextView(context).apply { text = t("Sedang digunakan", "In use"); textSize = 13f; setTextColor(FlowUi.accent(context)) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        view.addView(RadioButton(this).apply {
            isChecked = on; isClickable = false; isFocusable = false; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        view.addView(TextView(this).apply {
            text = "⋮"; textSize = 22f; gravity = Gravity.CENTER; setTextColor(FlowUi.muted(context))
            contentDescription = t("Pilihan untuk ", "Options for ") + title
            background = FlowUi.touch(context); isClickable = true; isFocusable = true
            setOnClickListener { options(mode, title) }
        }, LinearLayout.LayoutParams(dp(48), dp(56)))
        list.addView(view, LinearLayout.LayoutParams(-1, -2))
    }

    private fun options(mode: FocusMode?, title: String) {
        val choices = listOfNotNull(
            t("Tukar wallpaper", "Change wallpaper") to {
                work({ FocusModes.switch(applicationContext, mode?.id) }) { pickWallpaper() }
            },
            mode?.let { t("Tukar nama", "Rename") to { askName(t("Tukar nama", "Rename"), it.name) { name -> work({ FocusModes.rename(applicationContext, it.id, name) }) {} } } },
            mode?.let { t("Padam", "Delete") to { confirmDelete(it) } })
        AlertDialog.Builder(this).setTitle(title)
            .setItems(choices.map { it.first }.toTypedArray()) { _, i -> choices[i].second() }.show()
    }

    private fun confirmDelete(mode: FocusMode) {
        AlertDialog.Builder(this).setTitle(t("Padam ${mode.name}?", "Delete ${mode.name}?"))
            .setMessage(t("Wallpaper dan rupa lockscreen dalam mod ini akan hilang. Gambar dalam Photos tidak disentuh.",
                "The lock screen wallpaper and look of this mode will be gone. The picture in Photos stays."))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(t("Padam", "Delete")) { _, _ -> work({ FocusModes.delete(applicationContext, mode.id) }) {} }
            .show()
    }

    private fun askName(title: String, current: String, done: (String) -> Unit) {
        val input = EditText(this).apply {
            hint = t("Contoh: Kerja, Tidur, Gym", "For example: Work, Sleep, Gym")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(FocusModePolicy.NAME_LENGTH))
            setText(current); setSelection(text.length)
        }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(FlowUi.padded(input))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val name = FocusModePolicy.name(input.text.toString())
                if (name.isEmpty()) say(t("Mod perlukan nama.", "The mode needs a name.")) else done(name)
            }.create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    private fun offerWallpaper(name: String) {
        AlertDialog.Builder(this).setTitle(t("Wallpaper untuk $name", "Wallpaper for $name"))
            .setMessage(t("Mod ini sudah hidup dan bermula dengan rupa sekarang. Pilih wallpaper untuknya?",
                "This mode is on and starts with the current look. Choose a wallpaper for it?"))
            .setNegativeButton(t("Kekalkan", "Keep this one"), null)
            .setPositiveButton(t("Pilih gambar", "Choose a picture")) { _, _ -> pickWallpaper() }.show()
    }

    /** The main screen finds the subject and saves the picture for the mode that is on. */
    private fun pickWallpaper() {
        startActivity(Intent(this, MainActivity::class.java).putExtra(FocusModes.PICK, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }

    private fun chooseButton(side: Boolean?) {
        val sides = listOf(true, false, null)
        AlertDialog.Builder(this).setTitle(t("Butang pada lockscreen", "Lock screen button"))
            .setSingleChoiceItems(arrayOf(t("Kiri", "Left"), t("Kanan", "Right"), t("Tiada", "None")), sides.indexOf(side)) { dialog, i ->
                dialog.dismiss()
                val edit = DepthStore.prefs(this).edit()
                if (side != null && sides[i] != side) edit.remove(LockShortcutPolicy.key(side))
                sides[i]?.let { edit.putString(LockShortcutPolicy.key(it), "focus") }
                edit.apply()
                show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun thumbnail(view: ImageView, mode: FocusMode?) {
        val app = applicationContext
        Thread {
            val picture = runCatching {
                val file = File(requireNotNull(FocusModes.directory(app, mode)), "background.png")
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.path, options)
                options.inSampleSize = (options.outHeight / dp(72)).coerceAtLeast(1)
                options.inJustDecodeBounds = false
                options.inPreferredConfig = Bitmap.Config.RGB_565
                BitmapFactory.decodeFile(file.path, options)
            }.getOrNull()
            runOnUiThread { if (!isDestroyed && picture != null) view.setImageBitmap(picture) }
        }.start()
    }

    private fun work(task: () -> Unit, done: () -> Unit) {
        if (busy) return
        busy = true
        val progress = AlertDialog.Builder(this).setCancelable(false).setMessage(t("Sekejap…", "One moment…")).show()
        Thread {
            val result = runCatching(task)
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                progress.dismiss()
                show()
                result.onSuccess { done() }.onFailure { say(FocusModes.reason(it, StudioLocale.ms(this))) }
            }
        }.start()
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
