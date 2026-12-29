package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/** [BARU] Finds saved settings that no longer make sense. A repair only removes those, so each returns to its default. */
internal object ConfigCheck {
    private val texts = mapOf<String, (String) -> Boolean>(
        "clock_style" to { v -> MultiStyleDepthClockView.ClockStyle.entries.any { it.name == v } },
        "depth_mode" to { v -> MultiStyleDepthClockView.DepthMode.entries.any { it.name == v } },
        FreeClockLayers.KEY to { v -> runCatching { FreeClockLayers.decode(v) }.isSuccess },
        DigitLooks.KEY to { v -> runCatching { DigitLooks.parse(v) }.isSuccess },
        "focus_modes" to { v -> runCatching { JSONArray(v) }.isSuccess },
        "routines" to { v -> runCatching { JSONArray(v) }.isSuccess },
        PerformanceProfile.KEY to { v -> PerformanceProfile.entries.any { it.id == v } },
    )
    private val percent = mapOf("clock_opacity" to 20..100, "size" to 50..150, "position" to 12..80, "position_x" to 10..90, "clock_stretch" to 60..600,
        "master_width" to 50..150, "clock_curve" to -20..20, AquaticPolicy.LINE to 15..80, AquaticPolicy.TRANSPARENCY to 0..80)

    /** The names of the damaged settings. */
    fun damaged(all: Map<String, *>): List<String> = all.filter { (key, value) ->
        val type = WallpaperProfiles.type(key)
        when {
            type == 1 && value !is String || type == 2 && value !is Boolean || type == 3 && value !is Int -> true
            key in texts -> value !is String || !texts.getValue(key)(value)
            key in percent -> value !is Int || value !in percent.getValue(key)
            else -> false
        }
    }.keys.sorted()

    fun repair(c: Context): Int {
        val p = DepthStore.prefs(c)
        val keys = damaged(p.all)
        if (keys.isEmpty()) return 0
        SettingsSnapshot.save(c, "repair")
        val edit = p.edit()
        keys.forEach { edit.remove(it) }
        check(edit.commit())
        LockDiary.note("settings repaired: ${keys.size}")
        return keys.size
    }
}

/** [BARU] One copy of all settings, made before a reset or repair, so that the user can go back. */
internal object SettingsSnapshot {
    /** Kept by a reset: what the phone needs to lock, and what belongs to pictures and modes that stay. */
    private val kept = Regex("overlay_enabled|native_engine|bank_shield_.*|access_guard_.*|boot_recovery_.*|allow_screenshots|dashboard_tab|flow_.*|app_.*|settings_.*")
    fun resets(key: String) = BackupFormat.setting(key) && !kept.matches(key) &&
        BackupPart.of(key) !in setOf(BackupPart.WALLPAPER, BackupPart.AUTOMATION)

    private fun file(c: Context) = AtomicFile(File(c.filesDir, "settings_snapshot.json"))
    fun at(c: Context): Long = runCatching { JSONObject(String(file(c).readFully())).getLong("at") }.getOrDefault(0L)

    fun save(c: Context, why: String) {
        val json = JSONObject().put("at", System.currentTimeMillis()).put("why", why).put("settings", BackupFormat.encode(DepthStore.prefs(c).all))
        val atomic = file(c)
        val out = atomic.startWrite()
        try { out.write(json.toString().toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
        catch (error: Throwable) { atomic.failWrite(out); throw error }
    }

    fun reset(c: Context) {
        save(c, "reset")
        val p = DepthStore.prefs(c)
        val edit = p.edit()
        p.all.keys.filter(::resets).forEach { edit.remove(it) }
        check(edit.commit())
        LockDiary.note("settings reset by the user")
    }

    /** Pictures and modes may have changed since, so only what a reset touches comes back. */
    fun restore(c: Context) {
        val saved = BackupFormat.decode(JSONObject(String(file(c).readFully())).getJSONArray("settings"))
        val p = DepthStore.prefs(c)
        val edit = p.edit()
        p.all.keys.filter(::resets).forEach { edit.remove(it) }
        saved.filterKeys(::resets).forEach { (key, value) -> edit.put(key, value) }
        check(edit.commit())
        LockDiary.note("settings snapshot restored")
    }
}

internal fun SharedPreferences.Editor.put(key: String, value: Any) {
    when (value) {
        is String -> putString(key, value)
        is Boolean -> putBoolean(key, value)
        is Int -> putInt(key, value)
        is Long -> putLong(key, value)
        is Float -> putFloat(key, value)
        is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
    }
}

/** [BARU] The parts of a backup that can be restored on their own. */
internal enum class BackupPart(private val ms: String, private val en: String) {
    WALLPAPER("Wallpaper, depth dan profil", "Wallpaper, depth and profiles"),
    CLOCK("Jam dan susunan", "Clock and layout"),
    WIDGETS("Widget, Now Bar dan data widget", "Widgets, Now Bar and widget data"),
    NOTIFICATIONS("Notifikasi", "Notifications"),
    AUTOMATION("Mod fokus dan rutin", "Focus modes and routines"),
    SYSTEM("Sistem, bunyi dan selebihnya", "System, sounds and the rest");

    fun label(malay: Boolean) = if (malay) ms else en

    companion object {
        private val automation = Regex("focus_mode.*|routines.*")
        private val wallpaper = Regex("revision|.*_revision|(wallpaper|portrait|scen|depth_mask|cinematic|depth_editor|photo).*|active_wallpaper_profile|hyper_depth_policy|smart_depth_protection|effect_alive_unlock|depth_readable_fallback")
        private val notifications = Regex("(notification|notify_|smart_notification).*|hidden_notification_apps|glass_notifications|lock_notification_previews|v16_private_notifications|effect_fold_notifications")
        private val widgets = Regex("(smart_|widget|ios_|weather|prayer_|hijri_|battery_name|now_bar|now_activity|media_|glass_music|v16_private_(widgets|media)|calendar_).*|transparent_widget_text")
        private val clock = Regex("(clock_|master_|magazine_|custom_|xmorph_|gif_).*")
        fun of(key: String) = when {
            automation.matches(key) -> AUTOMATION
            wallpaper.matches(key) -> WALLPAPER
            notifications.matches(key) -> NOTIFICATIONS
            key in ClockPresets.keys -> CLOCK
            widgets.matches(key) -> WIDGETS
            clock.matches(key) -> CLOCK
            else -> SYSTEM
        }
        fun ofFile(name: String) = when {
            name.startsWith(FocusModes.FOLDER + "/") -> AUTOMATION
            name == "master_clock.gif" || name == "clock_layer_image.png" -> CLOCK
            name.startsWith("widget_image_") || name == "smart_widget_photo.png" -> WIDGETS
            else -> WALLPAPER
        }
    }
}
