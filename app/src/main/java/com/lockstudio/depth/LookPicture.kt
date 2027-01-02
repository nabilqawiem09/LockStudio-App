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
import org.json.JSONObject

/** [BARU] The picture of a look that the launcher shows. It only looks: every setting of the lock screen is changed in LockStudio alone. */
internal object LookPicture {
    private fun exists(c: Context, id: String) = id.isEmpty() || FocusModes.list(c).any { it.id == id }
    private fun settings(c: Context, id: String): JSONObject? = FocusModes.kept(c, id)?.let { JSONObject(it.readText()).getJSONObject("settings") }

    /** Draws a look as the lock screen would, without changing anything. Off the main thread. */
    fun picture(c: Context, id: String, into: File): File? {
        if (!exists(c, id) || !DepthStore.hasArtwork(c)) return null
        val mode = FocusModes.list(c).firstOrNull { it.id == id }
        val dir = FocusModes.directory(c, mode)?.takeIf { File(it, "background.png").isFile } ?: DepthStore.activeDirectory(c) ?: return null
        val kept = settings(c, id); val p = DepthStore.prefs(c)
        val values = HashMap<String, Any?>(p.all)
        if (kept != null) { values.keys.removeAll { WallpaperProfiles.type(it) > 0 }; for (k in kept.keys()) values[k] = kept.get(k) }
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
            // [BARU] The whole screen with its widgets and buttons, in the phone's own shape, as in LockStudio's own preview.
            val screen = studioScreenSize(c); val high = (WIDE * screen.y / screen.x.toFloat()).roundToInt().coerceIn(WIDE / 2, WIDE * 3)
            Bitmap.createBitmap(WIDE, high, Bitmap.Config.ARGB_8888).also { val to = Canvas(it); to.scale(WIDE / screen.x.toFloat(), high / screen.y.toFloat()); StudioScreenPreview(shown) { layers }.apply { shownCards = 0 }.picture(to, layers, screen.x.toFloat(), screen.y.toFloat()) }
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
