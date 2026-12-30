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
import org.json.JSONArray
import org.json.JSONObject

/** [BARU] What the launcher may read and change in a look. Only what stands here, and only within these bounds; LockStudio's own screens stay the place for everything else. */
internal object LookEdit {
    /** [own] belongs to one mode alone and is kept by [LookOwn]; the rest is part of the look itself. */
    class Field(val usual: Any, val own: Boolean = false, val fits: (Any) -> Boolean)
    private fun whole(usual: Int, range: IntRange) = Field(usual) { it is Int && it in range }
    private fun flag(usual: Boolean, own: Boolean = false) = Field(usual, own) { it is Boolean }
    private fun one(usual: String, all: Collection<String>, own: Boolean = false) = Field(usual, own) { it in all }
    private val app = Regex("[A-Za-z0-9_]+([.][A-Za-z0-9_]+)+")
    private fun apps() = Field(JSONArray(), true) { v -> v is JSONArray && v.length() <= 300 && (0 until v.length()).all { i -> (v.opt(i) as? String)?.let { it.length <= 255 && app.matches(it) } == true } }
    private fun button(left: Boolean) = Field(LockShortcutPolicy.default(left), true) { it is String && LockShortcutPolicy.normalize(it, left) == it }

    val styles = MultiStyleDepthClockView.ClockStyle.entries
    val depths = MultiStyleDepthClockView.DepthMode.entries
    val fields: Map<String, Field> = linkedMapOf(
        "clock_style" to one("SAM_02", styles.map { it.name }), "position" to whole(27, 12..80), "position_x" to whole(50, 10..90), "size" to whole(100, 50..150),
        "clock_stretch" to whole(125, 60..600), "clock_opacity" to whole(100, 20..100), "color" to Field(-1) { it is Int },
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

    private fun exists(c: Context, id: String) = id.isEmpty() || FocusModes.list(c).any { it.id == id }
    private fun settings(c: Context, id: String): JSONObject? = FocusModes.kept(c, id)?.let { JSONObject(it.readText()).getJSONObject("settings") }

    fun read(c: Context, id: String): JSONObject? {
        if (!exists(c, id)) return null
        val kept = settings(c, id); val p = DepthStore.prefs(c)
        return JSONObject().put("values", JSONObject().apply { for ((k, f) in fields) put(k, (if (f.own) LookOwn.seen(DepthStore.prefs(c), id, k) else if (kept != null) kept.opt(k) else LookOwn.value(p, k)) ?: f.usual) })
            .put("own", JSONArray(LookOwn.of(DepthStore.prefs(c), id).keys().asSequence().toList()))
    }

    fun write(c: Context, id: String, set: Map<String, Any?>) {
        require(exists(c, id))
        val (own, look) = set.entries.partition { fields.getValue(it.key).own }
        if (look.isNotEmpty()) synchronized(FocusModes) {
            val file = FocusModes.kept(c, id)
            if (file == null) DepthStore.prefs(c).edit().also { e -> look.forEach { LookOwn.put(e, it.key, it.value) } }.apply()
            else {
                val o = JSONObject(file.readText()); val s = o.getJSONObject("settings"); look.forEach { s.put(it.key, it.value) }
                val part = File(file.path + ".part"); part.writeText(o.toString()); check(part.renameTo(file))
            }
        }
        if (own.isNotEmpty()) LookOwn.set(DepthStore.prefs(c), id, own.associate { it.key to it.value })
    }

    /** Draws a look as the lock screen would, with [set] laid over it, without changing anything. Off the main thread. */
    fun picture(c: Context, id: String, set: Map<String, Any?>, into: File): File? {
        if (!exists(c, id) || !DepthStore.hasArtwork(c)) return null
        val mode = FocusModes.list(c).firstOrNull { it.id == id }
        val dir = FocusModes.directory(c, mode)?.takeIf { File(it, "background.png").isFile } ?: DepthStore.activeDirectory(c) ?: return null
        val kept = settings(c, id); val p = DepthStore.prefs(c)
        val values = HashMap<String, Any?>(p.all)
        if (kept != null) { values.keys.removeAll { WallpaperProfiles.type(it) > 0 }; for (k in kept.keys()) values[k] = kept.get(k) }
        for ((k, v) in set) if (v != null) values[k] = if (v is JSONArray) (0 until v.length()).map { v.getString(it) }.toSet() else v
        fun load(n: String): Bitmap? { val f = File(dir, n); if (!f.isFile) return null
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.path, o)
            return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = if (o.outHeight >= 1900) 2 else 1 }) }
        val back = load("background.png") ?: return null; val front = load("foreground.png") ?: return null
        val layers = (if (FocusModes.activeId(p) == id) StudioWall.layers(c) else null) ?: DepthStore.Layers(back, front, load("scene.png")?.takeIf { it.width == back.width }, load("portrait.png")?.takeIf { it.width == back.width })
        val shown = Shown(c, KeptPrefs(values))
        val task = FutureTask {
            if (!StudioWall.linked(layers)) WallpaperFrame.set(layers, WallpaperFrame.read(DepthStore.prefs(shown)))
            Bitmap.createBitmap(WIDE, HIGH, Bitmap.Config.ARGB_8888).also { DepthRenderer().render(Canvas(it), shown, layers, WIDE, HIGH, notificationCountOverride = 0, effects = false) }
        }
        // The parts it is drawn with belong to the main thread.
        Handler(Looper.getMainLooper()).post(task)
        val b = task.get(6, TimeUnit.SECONDS)
        into.parentFile!!.mkdirs(); val part = File(into.path + ".part")
        part.outputStream().use { check(b.compress(Bitmap.CompressFormat.JPEG, 88, it)) }; b.recycle(); check(part.renameTo(into))
        return into
    }
    private const val WIDE = 432; private const val HIGH = 960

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
