package com.lockstudio.depth

import android.content.SharedPreferences

/** The settings the live editor can take back or return to their defaults. */
internal object EditorSettings {
    // Tied to the wallpaper's own files, which a setting alone cannot take back.
    private val picture = Regex("(wallpaper_filter|wallpaper_frame|portrait|scen(e|ic)|depth_mask).*")
    private val widgets = setOf("smart_widget_order", "widget_battery", "widget_date", "widget_alarm", "widgets_transparent",
        "smart_global_material", WidgetPlacement.GLOBAL, NamedBattery.STYLE, WidgetLook.KEY, "widget_color_mode", "widget_manual_color")
    private val widgetLook = Regex("smart_(shape|material|place|opacity|radius|accent)_[a-z_]+")
    private val shortcuts = setOf(LockShortcutPolicy.key(true), LockShortcutPolicy.key(false))
    // Text and time zones the user entered survive a reset.
    private val typed = setOf("magazine_title", "magazine_subtitle", "magazine_edition", "signature_text", "custom_title",
        "primary_zone", "secondary_zone", "format")

    fun tracked(key: String) = !picture.matches(key) && (key in ClockPresets.keys || WallpaperProfiles.type(key) > 0 ||
        key in widgets || key in shortcuts || key == "now_bar_always" || key == NowBarActivities.ORDER ||
        listOf("v16_", "now_activity_", "battery_name_").any(key::startsWith))

    fun clock(key: String) = key in ClockPresets.keys && key !in typed
    fun layout(key: String) = clock(key) || key == "chrome_theme" || key in widgets || widgetLook.matches(key) || key in shortcuts

    fun read(prefs: SharedPreferences): Map<String, Any> = buildMap {
        for ((key, value) in prefs.all) if (value != null && tracked(key)) put(key, value)
    }

    fun write(prefs: SharedPreferences, state: Map<String, Any>) {
        val now = read(prefs)
        val edit = prefs.edit()
        for (key in now.keys - state.keys) edit.remove(key)
        for ((key, value) in state) if (now[key] != value) when (value) {
            is String -> edit.putString(key, value)
            is Boolean -> edit.putBoolean(key, value)
            is Int -> edit.putInt(key, value)
        }
        edit.apply()
    }

    fun reset(prefs: SharedPreferences, clockOnly: Boolean) {
        val edit = prefs.edit()
        for (key in prefs.all.keys) if (if (clockOnly) clock(key) else layout(key)) edit.remove(key)
        edit.apply()
    }
}

/** Undo and redo steps of one visit to the live editor. */
internal class EditorHistory(private var current: Map<String, Any>, private val limit: Int = 40) {
    private val back = ArrayDeque<Map<String, Any>>()
    private val forward = ArrayDeque<Map<String, Any>>()
    private var lastKeys = emptySet<String>()
    private var lastAt = 0L
    val canUndo get() = back.isNotEmpty()

    /** With [merge], typing and slider ticks that follow each other quickly become one step. */
    fun record(next: Map<String, Any>, now: Long, merge: Boolean) {
        if (next == current) return
        val keys = (next.keys + current.keys).filterTo(mutableSetOf()) { next[it] != current[it] }
        val same = merge && canUndo && keys == lastKeys && now - lastAt < MERGE_MS
        if (!same) {
            back.addLast(current)
            if (back.size > limit) back.removeFirst()
        } else if (back.last() == next) back.removeLast()
        forward.clear()
        current = next
        lastKeys = keys
        lastAt = now
    }

    fun undo() = move(back, forward)
    fun redo() = move(forward, back)
    private fun move(from: ArrayDeque<Map<String, Any>>, to: ArrayDeque<Map<String, Any>>): Map<String, Any>? {
        val state = from.removeLastOrNull() ?: return null
        to.addLast(current)
        current = state
        lastKeys = emptySet()
        return state
    }

    private companion object { const val MERGE_MS = 1000L }
}
