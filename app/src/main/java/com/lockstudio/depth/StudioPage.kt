package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.format.DateFormat
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

// [BARU] The frame of the V17 settings screens: one title, blocks of rows, and the usual dialogs.
abstract class StudioPage : Activity() {
    protected lateinit var root: LinearLayout
    private lateinit var scroll: ScrollView

    internal fun t(ms: String, en: String) = if (StudioLocale.ms(this)) ms else en
    internal fun dp(n: Int) = FlowUi.dp(this, n)
    internal val prefs get() = DepthStore.prefs(this)

    /** Adds the rows. Runs again each time the screen comes back or [refresh] is called. */
    protected abstract fun build()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FlowUi.apply(this)
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(28)) }
        scroll = ScrollView(this).apply { fitsSystemWindows = true; addView(root) }
        FlowUi.page(this, scroll)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    protected fun refresh() {
        if (isDestroyed) return
        val at = scroll.scrollY
        root.removeAllViews()
        build()
        scroll.post { scroll.scrollTo(0, at) }
    }
    protected fun top() = scroll.post { scroll.scrollTo(0, 0) }

    protected fun title(text: String, intro: String = "") {
        root.addView(TextView(this).apply {
            this.text = text; textSize = 28f; typeface = FlowUi.medium
            setTextColor(FlowUi.ink(context)); setPadding(dp(6), dp(8), dp(6), dp(4))
        })
        if (intro.isNotEmpty()) note(intro)
    }

    protected fun note(text: String, parent: LinearLayout = root) = TextView(this).also {
        it.text = text; it.textSize = 14f; it.setTextColor(FlowUi.muted(this)); it.setPadding(dp(6), dp(2), dp(6), dp(2))
        parent.addView(it)
    }

    protected fun section(title: String) = StudioSettingsUi.section(root, title)

    protected fun row(parent: LinearLayout, title: String, value: String = "", action: () -> Unit): Button =
        StudioSettingsUi.row(parent, title, action).also { FlowUi.row(it, title, value); it.contentDescription = it.text.toString() }

    protected fun toggle(parent: LinearLayout, title: String, on: Boolean, change: (Boolean) -> Unit) = Switch(this).also {
        it.text = title; it.textSize = 15f; it.setTextColor(FlowUi.ink(this)); it.showText = false
        it.minHeight = dp(58); it.minimumHeight = dp(58); it.setPadding(dp(2), dp(6), dp(2), dp(6))
        it.isChecked = on
        it.setOnCheckedChangeListener { _, value -> change(value) }
        parent.addView(it, LinearLayout.LayoutParams(-1, -2))
    }

    /** A switch for one setting. */
    protected fun toggle(parent: LinearLayout, title: String, key: String, default: Boolean, changed: () -> Unit = {}) =
        toggle(parent, title, prefs.getBoolean(key, default)) { prefs.edit().putBoolean(key, it).apply(); changed() }

    protected fun slider(parent: LinearLayout, title: String, min: Int, max: Int, value: Int, unit: String = "", change: (Int) -> Unit) {
        val label = TextView(this).apply { textSize = 15f; setTextColor(FlowUi.ink(context)) }
        fun show(v: Int) { label.text = "$title  $v$unit" }
        show(value)
        parent.addView(FlowUi.start(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(2), dp(12), dp(2), dp(8))
            addView(label)
            addView(SeekBar(context).apply {
                this.max = max - min; progress = value.coerceIn(min, max) - min; contentDescription = title
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, p: Int, user: Boolean) { show(min + p); if (user) change(min + p) }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            }, LinearLayout.LayoutParams(-1, dp(44)))
        }))
    }

    protected fun choose(title: String, labels: List<String>, current: Int, done: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), current) { dialog, i -> dialog.dismiss(); done(i) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    protected fun menu(title: String, vararg items: Pair<String, () -> Unit>?) {
        val shown = items.filterNotNull()
        AlertDialog.Builder(this).setTitle(title).setItems(shown.map { it.first }.toTypedArray()) { _, i -> shown[i].second() }.show()
    }

    protected fun confirm(title: String, message: String, action: String, done: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton(android.R.string.cancel, null).setPositiveButton(action) { _, _ -> done() }.show()
    }

    protected fun ask(title: String, current: String, hint: String, limit: Int, number: Boolean = false, done: (String) -> Unit) {
        val input = EditText(this).apply {
            this.hint = hint
            inputType = if (number) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(InputFilter.LengthFilter(limit))
            setText(current); setSelection(text.length)
        }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(FlowUi.padded(input))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> done(input.text.toString().trim()) }.create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        input.requestFocus()
    }

    protected fun time(minutes: Int, done: (Int) -> Unit) =
        TimePickerDialog(this, { _, h, m -> done(h * 60 + m) }, minutes / 60, minutes % 60, DateFormat.is24HourFormat(this)).show()
    protected fun clock(minutes: Int): String = StudioTime.clock(this, minutes)

    protected fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    /** Runs [task] off the main thread and hands its result back to a screen that still exists. */
    protected fun <T> work(task: () -> T, done: (Result<T>) -> Unit) {
        Thread {
            val result = runCatching(task)
            runOnUiThread { if (!isDestroyed) done(result) }
        }.start()
    }
}

internal object StudioTime {
    fun clock(c: android.content.Context, minutes: Int): String {
        val at = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, minutes / 60); set(java.util.Calendar.MINUTE, minutes % 60) }
        return DateFormat.getTimeFormat(c).format(at.time)
    }
}
