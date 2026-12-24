package com.lockstudio.depth

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

// [BARU] Settings screen for Bank Shield. Lets the user turn the feature on,
// pick which apps count as banking apps, see the one-time permission status,
// and read the exact steps to grant WRITE_SECURE_SETTINGS once.
class BankShieldActivity : Activity() {

    private val prefs by lazy { DepthStore.prefs(this) }
    private fun ms() = StudioLocale.ms(this)
    private fun t(msStr: String, en: String) = if (ms()) msStr else en
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private lateinit var statusView: TextView
    private val selected = linkedSetOf<String>()

    // [BARU] Inside LADB's shell the command starts at "pm grant"; a PC adb needs
    // "adb shell" in front (noted in the PC step below).
    private val adbCommand =
        "pm grant com.lockstudio.depth android.permission.WRITE_SECURE_SETTINGS"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        selected.addAll(BankShield.bankPackages(this))

        val scroll = ScrollView(this).apply { setBackgroundColor(0xff12151b.toInt()) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(28))
        }
        scroll.addView(root)

        root.addView(title(t("Perisai bank", "Bank shield")))
        root.addView(body(t(
            "Bila kau buka app bank, LockStudio matikan accessibility dia sendiri betul-betul, pastu hidupkan balik bila kau keluar. Tiada apa ditipu atau disorok dari bank.",
            "When you open a banking app, LockStudio genuinely turns its own accessibility service off, then back on when you leave. Nothing is faked or hidden from the bank.")))

        // Master toggle
        val master = Switch(this).apply {
            text = t("Hidupkan perisai bank", "Enable bank shield")
            textSize = 15f
            setTextColor(Color.WHITE)
            setPadding(0, dp(10), 0, dp(10))
            isChecked = BankShield.isEnabled(this@BankShieldActivity)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(BankShield.PREF_ENABLED, checked).apply()
                if (checked) onEnabled() else onDisabled()
                refresh()
            }
        }
        root.addView(master)

        // Status
        statusView = body("")
        root.addView(card(statusView))

        // Usage access button
        root.addView(actionButton(t("Buka tetapan Usage access", "Open Usage access settings")) {
            runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                .onFailure { runCatching { startActivity(Intent(Settings.ACTION_SETTINGS)) } }
        })

        // Setup instructions
        root.addView(subTitle(t("Setup sekali: kebenaran WRITE_SECURE_SETTINGS", "One-time setup: WRITE_SECURE_SETTINGS")))
        root.addView(body(t(
            "Perisai perlu kebenaran ini SEKALI untuk matikan & hidupkan accessibility secara automatik. Tanpa ia, perisai tak boleh jalan. Android tak benarkan app bagi kebenaran ini sendiri.",
            "The shield needs this permission ONCE to turn accessibility off and on automatically. Without it the shield cannot run. Android does not let an app grant this to itself.")))
        root.addView(body(t(
            "Nota Android 17: pastikan 'Advanced Protection' (Perlindungan Lanjutan) DIMATIKAN — kalau ia on, Android 17 halang semua accessibility app pihak ketiga, termasuk lock screen LockStudio.",
            "Android 17 note: keep 'Advanced Protection' OFF — when it is on, Android 17 blocks all third-party accessibility apps, including LockStudio's lock screen.")))
        root.addView(body(t("Cara TANPA PC (Android 11 ke atas):", "No-PC way (Android 11 and up):")))
        root.addView(body("1. " + t("Settings > About phone > ketuk 'Build number' 7 kali untuk buka Developer options.",
            "Settings > About phone > tap 'Build number' 7 times to unlock Developer options.")))
        root.addView(body("2. " + t("Developer options: hidupkan 'Wireless debugging'.",
            "Developer options: turn on 'Wireless debugging'.")))
        root.addView(body("3. " + t("Pasang app 'LADB' dari Play Store / F-Droid. (Di Android 17, guna LADB — Shizuku ada bug kenal pasti app pada Android 17.)",
            "Install the 'LADB' app from Play Store / F-Droid. (On Android 17 use LADB — Shizuku has an app-detection bug on Android 17.)")))
        root.addView(body("4. " + t("Buka LADB. Dalam Wireless debugging, ketuk 'Pair device with pairing code', masukkan kod & port ke LADB bila diminta.",
            "Open LADB. In Wireless debugging, tap 'Pair device with pairing code' and enter the code & port into LADB when asked.")))
        root.addView(body("5. " + t("Bila LADB dah sambung (shell terbuka), jalankan arahan ni:",
            "Once LADB is connected (shell open), run this command:")))
        root.addView(code(adbCommand))
        root.addView(actionButton(t("Salin arahan", "Copy command")) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("adb", adbCommand))
            Toast.makeText(this, t("Disalin", "Copied"), Toast.LENGTH_SHORT).show()
        })
        root.addView(body("6. " + t("Siap. Kebenaran kekal selamanya — Wireless debugging & Developer options boleh dimatikan balik.",
            "Done. The grant is permanent — you can turn Wireless debugging & Developer options back off.")))
        root.addView(body(t(
            "Ada PC/laptop? Hidupkan 'USB debugging', sambung ke PC, dan jalankan arahan di atas dengan 'adb shell' di depan: adb shell pm grant com.lockstudio.depth android.permission.WRITE_SECURE_SETTINGS",
            "Have a PC/laptop? Turn on 'USB debugging', connect to the PC, and run the command above with 'adb shell' in front: adb shell pm grant com.lockstudio.depth android.permission.WRITE_SECURE_SETTINGS")))
        root.addView(body(t(
            "Nota: cara tanpa PC perlu Android 11 ke atas (Wireless debugging). Kalau Android kau lebih lama, kena pinjam PC sekali.",
            "Note: the no-PC way needs Android 11+ (Wireless debugging). On older Android you'd need to borrow a PC once.")))

        // Bank app picker
        root.addView(subTitle(t("App bank (pilih yang kena block)", "Banking apps (pick the ones that block)")))
        root.addView(body(t(
            "Tick app yang bank/e-wallet kau. Hanya app yang di-tick akan cetus perisai.",
            "Tick your bank / e-wallet apps. Only ticked apps trigger the shield.")))
        root.addView(appPicker())

        setContentView(scroll)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        // [BARU] Start the watcher if the one-time permission was granted AFTER the
        // toggle was turned on — otherwise the status shows OK but nothing runs.
        if (BankShield.isEnabled(this) && BankShield.canWriteSecureSettings(this)) BankShield.start(this)
        refresh()
    }

    private fun onEnabled() {
        if (!BankShield.hasUsageAccess(this)) {
            Toast.makeText(this, t("Bagi 'Usage access' dulu", "Grant 'Usage access' first"), Toast.LENGTH_LONG).show()
            runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        }
        BankShield.start(this)
    }

    private fun onDisabled() {
        BankShield.stop(this)
        // [BARU] Make sure we never leave accessibility paused when turning off.
        if (prefs.getBoolean(BankShield.PREF_PAUSED_BY_US, false) &&
            BankShield.canWriteSecureSettings(this) && !BankShield.accessibilityEnabled(this)) {
            BankShield.enableAccessibility(this)
        }
        prefs.edit().putBoolean(BankShield.PREF_PAUSED_BY_US, false).apply()
    }

    private fun refresh() {
        val secure = BankShield.canWriteSecureSettings(this)
        val usage = BankShield.hasUsageAccess(this)
        val access = BankShield.accessibilityEnabled(this)
        fun mark(ok: Boolean) = if (ok) "✓" else "✗"
        statusView.text = buildString {
            append(t("Status:", "Status:")).append('\n')
            append(mark(secure)).append(' ')
                .append(t("Kebenaran hidupkan-balik (WRITE_SECURE_SETTINGS)", "Re-enable permission (WRITE_SECURE_SETTINGS)")).append('\n')
            append(mark(usage)).append(' ')
                .append(t("Usage access (kesan app bank)", "Usage access (detect banking apps)")).append('\n')
            append(if (access) "●" else "○").append(' ')
                .append(t("Accessibility LockStudio sekarang: ", "LockStudio accessibility now: "))
                .append(if (access) t("hidup", "on") else t("mati", "off"))
            if (!secure) {
                append("\n\n").append(t(
                    "Perisai belum aktif — ia perlu kebenaran di atas dulu. Ikut langkah setup di bawah.",
                    "Shield not active yet — it needs the permission above first. Follow the setup steps below."))
            }
        }
        statusView.setTextColor(if (secure && usage) 0xffbfe3c0.toInt() else 0xffe3c9a0.toInt())
    }

    private fun appPicker(): View {
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = runCatching {
            pm.queryIntentActivities(intent, 0)
                .map { it.activityInfo.packageName }
                .distinct()
                .filter { it != packageName }
                .map { pkg ->
                    pkg to runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
                        .getOrDefault(pkg)
                }
                .sortedBy { it.second.lowercase() }
        }.getOrDefault(emptyList())
        for ((pkg, label) in apps) {
            val cb = CheckBox(this).apply {
                text = "$label  ·  $pkg"
                textSize = 13f
                setTextColor(0xffd9dde4.toInt())
                isChecked = selected.contains(pkg)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(pkg) else selected.remove(pkg)
                    BankShield.setBankPackages(this@BankShieldActivity, selected)
                }
            }
            container.addView(cb)
        }
        if (apps.isEmpty()) container.addView(body(t("Tiada app dijumpai", "No apps found")))
        return container
    }

    // ---- small view helpers ----
    private fun title(s: String) = TextView(this).apply {
        text = s; textSize = 22f; setTextColor(Color.WHITE)
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        setPadding(0, 0, 0, dp(6))
    }
    private fun subTitle(s: String) = TextView(this).apply {
        text = s; textSize = 15f; setTextColor(0xffdfc393.toInt())
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        setPadding(0, dp(18), 0, dp(6))
    }
    private fun body(s: String) = TextView(this).apply {
        text = s; textSize = 13f; setTextColor(0xffc5cad2.toInt()); setPadding(0, dp(3), 0, dp(3))
    }
    private fun code(s: String) = TextView(this).apply {
        text = s; textSize = 12.5f; setTextColor(0xffbfe3c0.toInt())
        typeface = android.graphics.Typeface.MONOSPACE
        setTextIsSelectable(true)
        setBackgroundColor(0xff1d222b.toInt())
        setPadding(dp(10), dp(8), dp(10), dp(8))
    }
    private fun card(v: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(0xff1a1f28.toInt())
        setPadding(dp(12), dp(10), dp(12), dp(10))
        addView(v)
    }
    private fun actionButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 14f
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(0xfff1efe9.toInt())
        setBackgroundColor(0xff26303c.toInt())
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { action() }
        val lp = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(2) }
        layoutParams = lp
    }
}
