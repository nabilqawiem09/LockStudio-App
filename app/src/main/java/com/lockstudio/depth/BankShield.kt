package com.lockstudio.depth

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.provider.Settings
import android.util.Log

// [BARU] Bank Shield: when a banking app is in the foreground, LockStudio turns
// its OWN accessibility service genuinely OFF (so banks that refuse to run beside
// any accessibility service can open), and turns it back ON once the user leaves
// the bank. Nothing is hidden or faked from the bank: the Android accessibility
// setting is really changed, visible to the system and to the bank. Turning the
// service back on needs WRITE_SECURE_SETTINGS, granted once by the user from a
// computer (adb) or on-device wireless debugging. Without that grant LockStudio
// can still turn itself off automatically, but the user re-enables it by hand.
internal object BankShield {

    const val PREF_ENABLED = "bank_shield_enabled"
    const val PREF_PACKAGES = "bank_shield_packages"     // user-selected bank packages
    const val PREF_SEEDED = "bank_shield_seeded"         // first-run seeding done
    const val PREF_PAUSED_BY_US = "bank_shield_paused_by_us" // we disabled accessibility

    // [BARU] The accessibility service component we toggle.
    val COMPONENT: ComponentName =
        ComponentName("com.lockstudio.depth", "com.lockstudio.depth.LockscreenAccessibilityService")

    // [BARU] Best-effort seed of well-known Malaysian bank / e-wallet packages.
    // This is only a convenience default: the user confirms and edits the real
    // list in the Bank Shield screen (an app picker), so an incomplete or renamed
    // package here never prevents the feature from working for their own apps.
    val KNOWN_BANK_PACKAGES: Set<String> = setOf(
        "com.maybank2u.life",              // MAE by Maybank2u
        "com.maybank2u.m2umobilemy",       // Maybank2u MY
        "my.com.cimb.octo",                // CIMB OCTO MY
        "com.cimbmalaysia",                // CIMB Clicks (legacy)
        "my.com.publicbank.pbengage",      // PB engage MY
        "com.rhbgroup.rhbmobilebanking",   // RHB Mobile Banking
        "com.hongleongconnect.mobile",     // HLB Connect
        "my.com.hlb.connectapp",           // HLB Connect (alt)
        "my.com.bankislam.bankislamapp",   // Bank Islam GO
        "my.com.ambankgroup.ambankonline", // AmOnline
        "com.bsn.mybsn",                   // myBSN
        "my.com.bankrakyat.irakyat",       // iRakyat
        "my.com.tngdigital.ewallet",       // Touch 'n Go eWallet
        "my.com.gxbank.app",               // GXBank
        "com.setel.mobile",                // Setel
        "my.com.myboost",                  // Boost
        "com.bigpay.app"                   // BigPay
    )

    fun isEnabled(context: Context): Boolean =
        DepthStore.prefs(context).getBoolean(PREF_ENABLED, false)

    // [BARU] The effective set of apps to shield against: the user's own selection.
    // On first open we seed it from any installed app that matches KNOWN_BANK_PACKAGES.
    fun bankPackages(context: Context): Set<String> {
        val prefs = DepthStore.prefs(context)
        if (!prefs.getBoolean(PREF_SEEDED, false)) {
            val installed = installedPackages(context)
            val seed = KNOWN_BANK_PACKAGES.intersect(installed)
            prefs.edit().putStringSet(PREF_PACKAGES, seed).putBoolean(PREF_SEEDED, true).apply()
            return seed
        }
        return prefs.getStringSet(PREF_PACKAGES, emptySet()) ?: emptySet()
    }

    fun setBankPackages(context: Context, packages: Set<String>) {
        DepthStore.prefs(context).edit()
            .putStringSet(PREF_PACKAGES, packages)
            .putBoolean(PREF_SEEDED, true)
            .apply()
    }

    fun isBankPackage(context: Context, pkg: String?): Boolean =
        pkg != null && pkg != context.packageName && bankPackages(context).contains(pkg)

    private fun installedPackages(context: Context): Set<String> = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        context.packageManager.queryIntentActivities(intent, 0)
            .map { it.activityInfo.packageName }.toSet()
    }.getOrDefault(emptySet())

    // ---- Permission checks -------------------------------------------------

    fun canWriteSecureSettings(context: Context): Boolean = runCatching {
        context.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun hasUsageAccess(context: Context): Boolean = runCatching {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29)
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        else
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    // ---- Genuine accessibility on/off via Settings.Secure ------------------

    fun accessibilityEnabled(context: Context): Boolean {
        val value = Settings.Secure.getString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val flat = COMPONENT.flattenToString()
        val flatShort = COMPONENT.flattenToShortString()
        return value.split(':').any { it.equals(flat, true) || it.equals(flatShort, true) }
    }

    /** Remove our service from the enabled list. Returns true on success. Needs WRITE_SECURE_SETTINGS. */
    fun disableAccessibility(context: Context): Boolean = runCatching {
        val cr = context.contentResolver
        val current = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val flat = COMPONENT.flattenToString()
        val flatShort = COMPONENT.flattenToShortString()
        val remaining = current.split(':')
            .filter { it.isNotBlank() && !it.equals(flat, true) && !it.equals(flatShort, true) }
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, remaining.joinToString(":"))
        if (remaining.isEmpty()) Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, "0")
        true
    }.onFailure { Log.w("BankShield", "disableAccessibility failed", it) }.getOrDefault(false)

    /** Add our service back to the enabled list. Returns true on success. Needs WRITE_SECURE_SETTINGS. */
    fun enableAccessibility(context: Context): Boolean = runCatching {
        val cr = context.contentResolver
        val current = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        val flat = COMPONENT.flattenToString()
        val entries = current.split(':').filter { it.isNotBlank() }.toMutableList()
        if (entries.none { it.equals(flat, true) }) entries.add(flat)
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, entries.joinToString(":"))
        Settings.Secure.putString(cr, Settings.Secure.ACCESSIBILITY_ENABLED, "1")
        true
    }.onFailure { Log.w("BankShield", "enableAccessibility failed", it) }.getOrDefault(false)

    // ---- Service lifecycle helpers ----------------------------------------

    fun start(context: Context): Boolean {
        if (!isEnabled(context) || !canWriteSecureSettings(context)) return false
        return runCatching {
            context.startForegroundService(Intent(context, BankShieldService::class.java)) != null
        }.onFailure { Log.w("BankShield", "start failed", it) }.getOrDefault(false)
    }

    // [BARU] Set before switching off, so that a pause is never mistaken for the user's choice.
    @Volatile private var pausedAt = 0L
    fun pausedForMs(): Long = android.os.SystemClock.elapsedRealtime() - pausedAt
    fun markPaused(context: Context, paused: Boolean) {
        if (paused) pausedAt = android.os.SystemClock.elapsedRealtime()
        DepthStore.prefs(context).edit().putBoolean(PREF_PAUSED_BY_US, paused).commit()
    }

    /** Never leave a pause without something that ends it. */
    fun recoverPause(context: Context) {
        if (start(context) || !canWriteSecureSettings(context)) return
        if (accessibilityEnabled(context) || enableAccessibility(context)) markPaused(context, false)
    }

    fun stop(context: Context) {
        runCatching { context.stopService(Intent(context, BankShieldService::class.java)) }
    }

    /** Called from boot / package-replaced recovery. */
    fun onBoot(context: Context) {
        // [BARU] If a previous session left accessibility paused, restore it so the
        // lock screen is never silently dead after a reboot.
        val prefs = DepthStore.prefs(context)
        if (prefs.getBoolean(PREF_PAUSED_BY_US, false) && canWriteSecureSettings(context)) {
            if (!accessibilityEnabled(context)) enableAccessibility(context)
            prefs.edit().putBoolean(PREF_PAUSED_BY_US, false).apply()
        }
        start(context)
    }
}
