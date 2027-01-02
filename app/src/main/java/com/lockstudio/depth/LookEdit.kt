package com.lockstudio.depth

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

/** [BARU] What the launcher may read and change in a look. Only what stands here, and only within these bounds; LockStudio's own screens stay the place for everything else. */
internal object LookEdit {
    /** [own] belongs to one mode alone and is kept by [LookOwn]; the rest is part of the look itself. */
    class Field(val usual: Any, val own: Boolean = false, val fits: (Any) -> Boolean)
    private fun number(usual: Int, range: IntRange) = Field(usual) { it is Int && it in range }
    private fun flag(usual: Boolean, own: Boolean = false) = Field(usual, own) { it is Boolean }
    private fun one(usual: String, all: Collection<String>, own: Boolean = false) = Field(usual, own) { it in all }
    private val app = Regex("[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+")
    private fun apps() = Field(JSONArray(), true) { v -> v is JSONArray && v.length() <= 300 && (0 until v.length()).all { i -> (v.opt(i) as? String)?.let { it.length <= 255 && app.matches(it) } == true } }
    private fun button(left: Boolean) = Field(LockShortcutPolicy.default(left), true) { it is String && LockShortcutPolicy.normalize(it, left) == it }

    val styles = MultiStyleDepthClockView.ClockStyle.entries
    val depths = MultiStyleDepthClockView.DepthMode.entries
    val fields: Map<String, Field> = linkedMapOf(
        "clock_style" to one("SAM_02", styles.map { it.name }), "position" to number(27, 12..80), "position_x" to number(50, 10..90), "size" to number(100, 50..150),
        "clock_stretch" to number(125, 60..600), "clock_opacity" to number(100, 20..100), "color" to Field(-1) { it is Int },
        "master_auto_color" to flag(true), FIT to flag(true),
        "depth" to flag(true), "depth_mode" to one("STANDARD", depths.map { it.name }),
        "smart_global_material" to one("Frost", SmartWidgets.materials), "widget_battery" to flag(false), "widget_date" to flag(false), "widget_alarm" to flag(false),
        NotificationStyle.KEY to one("classic", NotificationStyle.entries.map { it.id }, true), NotificationRules.MODE_KEY to one(NotificationRules.ALL, listOf(NotificationRules.ALL, NotificationRules.FIRST, NotificationRules.ONLY), true),
        "notification_dot_mode" to flag(false, true), "glass_notifications" to flag(true, true), "lock_notification_previews" to flag(LockPreviewPrivacy.DEFAULT_OPT_IN, true),
        "hidden_notification_apps" to apps(), NotificationRules.APPS_KEY to apps(), NotificationRules.PRIVATE_KEY to apps(),
        LockShortcutPolicy.key(true) to button(true), LockShortcutPolicy.key(false) to button(false), PerformanceProfile.KEY to one("adaptive", PerformanceProfile.entries.map { it.id }, true))

    /** Null when anything in [set] is unknown or out of bounds: then nothing at all is changed. A null value gives an own setting back to the usual one. */
    fun check(set: JSONObject): Map<String, Any?>? {
        val out = LinkedHashMap<String, Any?>()
        for (k in set.keys()) { val f = fields[k] ?: return null; val v = set.get(k)
            if (v == JSONObject.NULL) { if (!f.own) return null; out[k] = null } else if (f.fits(v)) out[k] = v else return null }
        return out
    }

    /** One name for the Auto Fit switch of whichever depth mode is on. It is never stored under this name. */
    const val FIT = "auto_fit"
    private val geometry = setOf("size", "clock_stretch", "position", "position_x")
    private val widgets = linkedMapOf("widget_battery" to NamedBatteryPolicy.ID, "widget_date" to "date", "widget_alarm" to "alarm")
    private fun fit(value: (String) -> Any?) = ClockFitPolicy.key(depths.firstOrNull { it.name == value("depth_mode") } ?: MultiStyleDepthClockView.DepthMode.STANDARD)
    /** The widgets that are on. Their own switches count only until the first list was kept. */
    private fun shown(value: (String) -> Any?): List<String> = CompactWidgetPolicy.cap(NamedBatteryPolicy.replaceOld(
        (value("smart_widget_order") as? String)?.split(",")?.filter { it.isNotEmpty() } ?: listOf("battery", "date", "alarm").filter { value("widget_$it") == true }))

    /** What the launcher is told about [k], where the stored setting alone does not say what the lock screen does. */
    internal fun told(k: String, value: (String) -> Any?): Any? = when (k) { FIT -> value(fit(value)) ?: true; in widgets -> widgets[k] in shown(value); else -> value(k) }

    /**
     * [BARU] [set] with everything that LockStudio's own screens change along with it, or the choice would be kept and never be seen: a size set
     * by hand ends Auto Fit, a colour ends the automatic one, and a widget joins or leaves the list. Only what really changes counts, so nothing
     * the user did not touch is ever altered.
     */
    internal fun whole(set: Map<String, Any?>, value: (String) -> Any?): Map<String, Any?> {
        val out = LinkedHashMap<String, Any?>()
        for ((k, v) in set) if (k != FIT && k !in widgets) out[k] = v
        val then = { k: String -> if (k in out) out[k] else value(k) }
        fun moved(k: String) = k in set && set[k] != (value(k) ?: fields.getValue(k).usual)
        if (FIT in set) out[fit(then)] = set[FIT] else if (geometry.any(::moved)) out[fit(then)] = false
        if (moved("color") && set["master_auto_color"] != true) { out["master_auto_color"] = false; out["clock_theme"] = "auto" }
        // Glass numerals take the place of every clock style.
        if (moved("clock_style") && value(GlassNumerals.KEY) in listOf("clear", "frost")) out[GlassNumerals.KEY] = "style"
        if (widgets.keys.any { it in set && set[it] != told(it, value) }) {
            var ids = shown(value)
            for (on in listOf(false, true)) for ((k, id) in widgets) if (set[k] == on) ids = CompactWidgetPolicy.change(ids, id, on)
            out["smart_widget_order"] = ids.joinToString(","); for ((k, id) in widgets) out[k] = id in ids
        }
        return out
    }

    private fun exists(c: Context, id: String) = id.isEmpty() || FocusModes.list(c).any { it.id == id }
    private fun settings(c: Context, id: String): JSONObject? = FocusModes.kept(c, id)?.let { JSONObject(it.readText()).getJSONObject("settings") }

    fun read(c: Context, id: String): JSONObject? {
        if (!exists(c, id)) return null
        val kept = settings(c, id); val p = DepthStore.prefs(c)
        val value = { k: String -> if (kept != null) kept.opt(k) else LookOwn.value(p, k) }
        return JSONObject().put("palette", LockEffects.on(c, LockEffects.PALETTE)).put("full", shown(value).size >= CompactWidgetPolicy.MAX_WIDGETS).put("values", JSONObject().apply { for ((k, f) in fields) put(k, (if (f.own) LookOwn.seen(DepthStore.prefs(c), id, k) else told(k, value)) ?: f.usual) })
            .put("own", JSONArray(LookOwn.of(DepthStore.prefs(c), id).keys().asSequence().toList()))
    }

    fun write(c: Context, id: String, set: Map<String, Any?>) {
        require(exists(c, id))
        val (own, asked) = set.entries.partition { fields.getValue(it.key).own }
        if (asked.isNotEmpty()) synchronized(FocusModes) {
            val file = FocusModes.kept(c, id)
            val kept = settings(c, id); val p = DepthStore.prefs(c)
            val look = whole(asked.associate { it.key to it.value }) { k -> if (kept != null) kept.opt(k) else LookOwn.value(p, k) }
            if (file == null) DepthStore.prefs(c).edit().also { e -> look.forEach { LookOwn.put(e, it.key, it.value) } }.apply()
            else {
                val o = JSONObject(file.readText()); val s = o.getJSONObject("settings"); look.forEach { s.put(it.key, it.value) }
                val part = File(file.path + ".part"); part.writeText(o.toString()); check(part.renameTo(file))
            }
        }
        if (own.isNotEmpty()) LookOwn.set(DepthStore.prefs(c), id, own.associate { it.key to it.value })
    }

    /** Draws a look as the lock screen would, with [set] laid over it, without changing anything. Off the main thread. */
    fun picture(c: Context, id: String, set: Map<String, Any?>, into: File, cards: Int = 0): File? {
        if (!exists(c, id) || !DepthStore.hasArtwork(c)) return null
        val mode = FocusModes.list(c).firstOrNull { it.id == id }
        val dir = FocusModes.directory(c, mode)?.takeIf { File(it, "background.png").isFile } ?: DepthStore.activeDirectory(c) ?: return null
        val kept = settings(c, id); val p = DepthStore.prefs(c)
        val values = HashMap<String, Any?>(p.all)
        if (kept != null) { values.keys.removeAll { WallpaperProfiles.type(it) > 0 }; for (k in kept.keys()) values[k] = kept.get(k) }
        val own = set.filterKeys { fields.getValue(it).own }
        for ((k, v) in own + whole(set - own.keys) { values[it] }) if (v != null) values[k] = if (v is JSONArray) (0 until v.length()).map { v.getString(it) }.toSet() else v
        // [BARU] The words in a calendar, a reminder or a song are nobody else's business, not even the launcher's.
        values[HIDE] = true; values["v16_private_media"] = true
        fun load(n: String): Bitmap? { val f = File(dir, n); if (!f.isFile) return null
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o)
            return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = if (o.outHeight >= 1900) 2 else 1 }) }
        val back = load("background.png") ?: return null; val front = load("foreground.png") ?: return null
        val layers = (if (FocusModes.activeId(p) == id) StudioWall.layers(c) else null) ?: DepthStore.Layers(back, front, load("scene.png")?.takeIf { it.width == back.width }, load("portrait.png")?.takeIf { it.width == back.width })
        val shown = Shown(c, KeptPrefs(values))
        val task = FutureTask {
            if (!StudioWall.linked(layers)) WallpaperFrame.set(layers, WallpaperFrame.read(DepthStore.prefs(shown)))
            // [BARU] The whole screen with its widgets, sample notifications and buttons, in the phone's own shape, as in LockStudio's own preview.
            val screen = studioScreenSize(c); val high = (WIDE * screen.y / screen.x.toFloat()).roundToInt().coerceIn(WIDE / 2, WIDE * 3)
            Bitmap.createBitmap(WIDE, high, Bitmap.Config.ARGB_8888).also { val to = Canvas(it); to.scale(WIDE / screen.x.toFloat(), high / screen.y.toFloat()); StudioScreenPreview(shown) { layers }.apply { shownCards = cards }.picture(to, layers, screen.x.toFloat(), screen.y.toFloat()) }
        }
        // The parts it is drawn with belong to the main thread.
        Handler(Looper.getMainLooper()).post(task)
        val b = task.get(6, TimeUnit.SECONDS)
        into.parentFile!!.mkdirs(); val part = File(into.path + ".part")
        part.outputStream().use { check(b.compress(Bitmap.CompressFormat.JPEG, 88, it)) }; b.recycle(); check(part.renameTo(into))
        return into
    }
    private const val WIDE = 540
    private const val HIDE = "picture_for_launcher"
    private val words = setOf("calendar", "reminder", "stack")
    internal fun hides(p: SharedPreferences, id: String) = id in words && p.getBoolean(HIDE, false)

    private class Shown(c: Context, val p: SharedPreferences) : ContextWrapper(c.applicationContext) {
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = if (name == "depth_settings") p else super.getSharedPreferences(name, mode)
        override fun getApplicationContext(): Context = this
    }
}

/** [BARU] Settings that exist only for one drawing. What is written to them is forgotten. */
internal class KeptPrefs(private val values: Map<String, Any?>) : SharedPreferences {
    override fun getAll(): Map<String, *> = values
    override fun getString(k: String?, d: String?) = values[k] as? String ?: d
    @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String?, d: Set<String>?) = values[k] as? Set<String> ?: d
    override fun getInt(k: String?, d: Int) = values[k] as? Int ?: d
    override fun getLong(k: String?, d: Long) = values[k] as? Long ?: d
    override fun getFloat(k: String?, d: Float) = values[k] as? Float ?: d
    override fun getBoolean(k: String?, d: Boolean) = values[k] as? Boolean ?: d
    override fun contains(k: String?) = values[k] != null
    override fun edit() = object : SharedPreferences.Editor {
        override fun putString(k: String?, v: String?) = this
        override fun putStringSet(k: String?, v: Set<String>?) = this
        override fun putInt(k: String?, v: Int) = this
        override fun putLong(k: String?, v: Long) = this
        override fun putFloat(k: String?, v: Float) = this
        override fun putBoolean(k: String?, v: Boolean) = this
        override fun remove(k: String?) = this
        override fun clear() = this
        override fun commit() = true
        override fun apply() = Unit
    }
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
}
