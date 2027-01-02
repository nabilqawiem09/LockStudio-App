package com.lockstudio.depth

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** What a device is, for its icon in the list. */
internal enum class BatteryKind { PHONE, BUDS, HEADPHONES, WATCH, SPEAKER, CAR, KEYBOARD, MOUSE, GAMEPAD, COMPUTER, BLUETOOTH }

/** Rules of the named battery widget, free of Android APIs for JVM tests. */
internal object NamedBatteryPolicy {
    const val ID = "battery_named"
    const val PHONE = "phone"
    const val MAX_NAME = 24
    const val MAX_ROWS = 3
    const val RINGS = "rings"
    const val LIST = "list"

    /** The ring and bar widgets this one replaced. */
    fun old(id: String) = id == "battery" || id == "battery_bar"

    /** An old battery widget becomes this one, in the same slot; two of them become one. */
    fun replaceOld(ids: List<String>) = ids.map { if (old(it)) ID else it }.distinct()

    fun nameKey(device: String) = "battery_name_" + device.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
    fun style(saved: String?) = if (saved == LIST) LIST else RINGS

    /** One line, without the stray spaces a keyboard leaves behind. */
    fun clean(text: String?) = text.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_NAME).trim()

    /** The user's own name, unless personal widget content is hidden. */
    fun shown(custom: String?, device: String?, generic: String, hidden: Boolean): String =
        if (hidden) generic else clean(custom).ifBlank { clean(device).ifBlank { generic } }

    private val overEar = Regex("headphone|over-?ear|\\bwh-|airpods max")
    private val buds = Regex("buds|\\bbud\\b|\\bpods\\b|airpods|airdots|earphone|\\bear\\b|\\btws\\b|\\bwf-")
    private val watch = Regex("watch|\\bband\\b|\\bgalaxy fit")

    /**
     * The kind from the device's own name first, then from its Bluetooth class, a number the maker chose.
     * Earbuds and large headphones share their classes, so without a telling name they count as earbuds.
     */
    fun kind(deviceClass: Int, name: String): BatteryKind {
        val n = name.lowercase()
        return when {
            overEar.containsMatchIn(n) -> BatteryKind.HEADPHONES
            buds.containsMatchIn(n) -> BatteryKind.BUDS
            watch.containsMatchIn(n) -> BatteryKind.WATCH
            deviceClass == 0x404 || deviceClass == 0x408 || deviceClass == 0x418 -> BatteryKind.BUDS
            deviceClass == 0x414 || deviceClass == 0x41c || deviceClass == 0x428 -> BatteryKind.SPEAKER
            deviceClass == 0x420 -> BatteryKind.CAR
            deviceClass == 0x504 || deviceClass == 0x508 -> BatteryKind.GAMEPAD
            deviceClass and 0x1fc0 == 0x540 || deviceClass and 0x1fc0 == 0x5c0 -> BatteryKind.KEYBOARD
            deviceClass and 0x1fc0 == 0x580 -> BatteryKind.MOUSE
            deviceClass and 0x1f00 == 0x100 -> BatteryKind.COMPUTER
            deviceClass and 0x1f00 == 0x200 -> BatteryKind.PHONE
            deviceClass == 0x704 -> BatteryKind.WATCH
            else -> BatteryKind.BLUETOOTH
        }
    }

    /** Android reports a negative level when the device is off or does not share one. */
    fun usable(connected: Boolean, level: Int) = connected && level in 0..100
}

/** The phone and its connected Bluetooth devices, with names the user can change. */
internal object NamedBattery {
    const val STYLE = "battery_named_style"
    const val BLUETOOTH = "battery_named_bluetooth"
    const val REQUEST = 1432
    private const val REFRESH_MS = 15000L

    data class Item(val key: String, val name: String, val percent: Int, val charging: Boolean, val kind: BatteryKind)
    private data class Found(val key: String, val name: String, val percent: Int, val kind: BatteryKind)

    @Volatile private var found = emptyList<Found>()
    @Volatile private var readAt = -1L
    @Volatile private var reading = false
    private var phoneAt = -1L
    private var phone = -1 to false

    fun list(c: Context) = NamedBatteryPolicy.style(DepthStore.prefs(c).getString(STYLE, null)) == NamedBatteryPolicy.LIST

    fun allowed(c: Context) = Build.VERSION.SDK_INT < 31 ||
        c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
    fun bluetooth(c: Context) = DepthStore.prefs(c).getBoolean(BLUETOOTH, false) && allowed(c)

    /** Fixed by settings, not by what is connected, so the clock never jumps when earbuds connect. */
    fun wide(c: Context) = list(c) || bluetooth(c)

    fun items(c: Context): List<Item> {
        val p = DepthStore.prefs(c)
        val hidden = StudioV16.hidePersonalWidgets(c)
        val ms = StudioLocale.ms(c)
        fun name(key: String, device: String, generic: String) =
            NamedBatteryPolicy.shown(p.getString(NamedBatteryPolicy.nameKey(key), null), device, generic, hidden)
        val now = SystemClock.elapsedRealtime()
        // Drawn many times a second; the system's reading changes far less often.
        if (NowBarPolicy.shouldRefresh(phoneAt, now, 1000L)) { phone = StudioAppearance.battery(c); phoneAt = now }
        val (level, charging) = phone
        val self = Item(NamedBatteryPolicy.PHONE, name(NamedBatteryPolicy.PHONE, Build.MODEL, if (ms) "Telefon" else "Phone"), level, charging, BatteryKind.PHONE)
        val others = if (bluetooth(c)) { refresh(c); found } else emptyList()
        return (listOf(self) + others.map { Item(it.key, name(it.key, it.name, "Bluetooth"), it.percent, false, it.kind) })
            .take(NamedBatteryPolicy.MAX_ROWS)
    }

    private fun refresh(c: Context) {
        val now = SystemClock.elapsedRealtime()
        if (reading || !NowBarPolicy.shouldRefresh(readAt, now, REFRESH_MS)) return
        reading = true
        readAt = now
        val app = c.applicationContext
        Thread {
            try {
                found = read(app)
            } finally {
                reading = false
            }
        }.start()
    }

    // BLUETOOTH_CONNECT is checked by bluetooth(); a grant withdrawn meanwhile throws and gives no devices.
    @android.annotation.SuppressLint("MissingPermission")
    private fun read(c: Context): List<Found> = runCatching {
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        adapter.bondedDevices.orEmpty().mapNotNull { device ->
            val level = call(device, "getBatteryLevel") as? Int ?: -1
            val connected = call(device, "isConnected") as? Boolean ?: false
            if (!NamedBatteryPolicy.usable(connected, level)) null
            else Found(device.address, (if (Build.VERSION.SDK_INT >= 30) device.alias else null) ?: device.name.orEmpty(), level,
                NamedBatteryPolicy.kind(device.bluetoothClass?.deviceClass ?: 0, device.name.orEmpty()))
        }.sortedBy { it.key }
    }.getOrDefault(emptyList())

    // Both are outside the public SDK, so a phone without them only shows its own battery.
    private fun call(device: BluetoothDevice, method: String): Any? =
        runCatching { BluetoothDevice::class.java.getMethod(method).invoke(device) }.getOrNull()

    private fun rename(c: Context, key: String, text: String) {
        val value = NamedBatteryPolicy.clean(text)
        val edit = DepthStore.prefs(c).edit()
        if (value.isEmpty()) edit.remove(NamedBatteryPolicy.nameKey(key)) else edit.putString(NamedBatteryPolicy.nameKey(key), value)
        edit.apply()
    }

    fun configure(a: Activity, changed: () -> Unit) {
        val p = DepthStore.prefs(a)
        fun t(ms: String, en: String) = if (StudioLocale.ms(a)) ms else en
        fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
        val root = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(18)) }

        val names = StudioSettingsUi.section(root, t("Nama", "Names"))
        val fields = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        names.addView(fields)
        var shownKeys = emptyList<String>()
        fun fill() {
            val items = items(a)
            if (items.map { it.key } == shownKeys) return
            shownKeys = items.map { it.key }
            fields.removeAllViews()
            for (item in items) {
                val device = if (item.key == NamedBatteryPolicy.PHONE) Build.MODEL else found.firstOrNull { it.key == item.key }?.name.orEmpty()
                fields.addView(EditText(a).apply {
                    hint = device
                    setText(p.getString(NamedBatteryPolicy.nameKey(item.key), ""))
                    contentDescription = t("Nama untuk ", "Name for ") + device
                    filters = arrayOf(InputFilter.LengthFilter(NamedBatteryPolicy.MAX_NAME))
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                    imeOptions = EditorInfo.IME_ACTION_DONE
                    setSingleLine(true)
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                        override fun afterTextChanged(s: Editable?) { rename(a, item.key, s?.toString().orEmpty()); changed() }
                    })
                }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6); bottomMargin = dp(6) })
            }
        }

        val look = StudioSettingsUi.section(root, t("Gaya", "Style"))
        val labels = arrayOf(t("Bulatan", "Rings"), t("Senarai", "List"))
        lateinit var styleRow: TextView
        fun showStyle() = FlowUi.row(styleRow, t("Gaya widget", "Widget style"), labels[if (list(a)) 1 else 0])
        styleRow = StudioSettingsUi.row(look, t("Gaya widget", "Widget style")) {
            AlertDialog.Builder(a).setTitle(t("Gaya widget", "Widget style"))
                .setSingleChoiceItems(labels, if (list(a)) 1 else 0) { dialog, i ->
                    p.edit().putString(STYLE, if (i == 1) NamedBatteryPolicy.LIST else NamedBatteryPolicy.RINGS).apply()
                    showStyle(); changed(); dialog.dismiss()
                }.setNegativeButton(android.R.string.cancel, null).show()
        }
        showStyle()

        val more = StudioSettingsUi.section(root, "Bluetooth")
        val state = TextView(a).apply { textSize = 12f; setPadding(dp(5), dp(8), dp(5), dp(10)) }
        val toggle = Switch(a).apply {
            text = t("Bateri earbuds dan jam", "Earbuds and watch battery"); minHeight = dp(52); showText = false
        }
        var syncing = false
        fun sync() {
            syncing = true
            toggle.isChecked = bluetooth(a)
            syncing = false
            fill()
            state.text = when {
                p.getBoolean(BLUETOOTH, false) && !allowed(a) -> t("Android belum benarkan akses peranti berdekatan. Hidupkan suis ini semula untuk meminta lagi.", "Android has not allowed access to nearby devices. Turn this on again to ask once more.")
                !bluetooth(a) -> t("Hidupkan untuk paparkan bateri peranti Bluetooth yang bersambung.", "Turn on to show the battery of connected Bluetooth devices.")
                shownKeys.size > 1 -> t("Peranti yang bersambung boleh dinamakan di atas.", "Connected devices can be named above.")
                else -> t("Tiada peranti bersambung yang berkongsi bateri. Peranti akan muncul sendiri apabila bersambung.", "No connected device is sharing its battery. Devices appear by themselves once connected.")
            }
        }
        toggle.setOnCheckedChangeListener { _, on ->
            if (syncing) return@setOnCheckedChangeListener
            p.edit().putBoolean(BLUETOOTH, on).apply()
            readAt = -1L
            if (on && !allowed(a)) {
                // After two refusals Android no longer asks, so only its settings page can grant it.
                if (p.getBoolean(ASKED, false) && !a.shouldShowRequestPermissionRationale(Manifest.permission.BLUETOOTH_CONNECT))
                    runCatching { a.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", a.packageName, null))) }
                else a.requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQUEST)
                p.edit().putBoolean(ASKED, true).apply()
            }
            sync(); changed()
        }
        more.addView(toggle)
        more.addView(state)
        sync()

        val dialog = AlertDialog.Builder(a).setTitle(t("Bateri dengan nama", "Named battery"))
            .setView(ScrollView(a).apply { addView(root) })
            .setPositiveButton(a.getString(R.string.studio_text_146), null).create()
        // Picks up the permission answer and devices that connect while the dialog is open.
        val poll = object : Runnable {
            override fun run() {
                if (!dialog.isShowing || a.isDestroyed) return
                sync()
                root.postDelayed(this, 1500L)
            }
        }
        dialog.show()
        root.postDelayed(poll, 600L)
        dialog.setOnDismissListener { root.removeCallbacks(poll); changed() }
    }
    private const val ASKED = "battery_named_asked"
}
