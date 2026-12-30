package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONArray
import org.json.JSONObject

internal data class FocusMode(val id: String, val name: String)

/** The list of modes, without any Android parts. */
internal object FocusModePolicy {
    const val LIMIT = 40 // [BARU] Was 8. Each mode keeps its pictures, so there is still an end.
    const val NAME_LENGTH = 30
    private val id = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}")

    fun validId(value: String) = id.matches(value)
    fun name(raw: String) = raw.trim().replace(Regex("\\s+"), " ").take(NAME_LENGTH).trim()

    fun decode(raw: String?): List<FocusMode> = runCatching {
        val items = JSONArray(raw ?: "[]")
        (0 until items.length()).mapNotNull { i ->
            val item = items.optJSONObject(i) ?: return@mapNotNull null
            FocusMode(item.optString("id"), name(item.optString("name"))).takeIf { validId(it.id) && it.name.isNotEmpty() }
        }.distinctBy { it.id }.take(LIMIT)
    }.getOrDefault(emptyList())

    fun encode(modes: List<FocusMode>): String =
        JSONArray().apply { modes.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } }.toString()

    /** The mode after [active], and the normal look (null) after the last one. */
    fun next(modes: List<FocusMode>, active: FocusMode?): FocusMode? =
        modes.getOrNull(modes.indexOfFirst { it.id == active?.id } + 1)
}

/**
 * Modes the user makes, each with its own wallpaper, clock and widgets.
 *
 * The look in use is always the app's own wallpaper and settings, so that every editor changes the
 * mode that is on. Only the looks not in use lie in folders: one for each other mode, and one for
 * the normal look while a mode is on.
 */
internal object FocusModes {
    const val FOLDER = "focus_modes"
    const val PICK = "pick_wallpaper"
    private const val LIST = "focus_modes"
    private const val ACTIVE = "focus_mode_active"
    private const val NORMAL = "00000000-0000-4000-8000-000000000000"
    private val switching = AtomicBoolean()

    class Busy : IllegalStateException("A picture is being processed")
    class NoWallpaper : IllegalStateException("No wallpaper yet")

    private fun prefs(c: Context) = DepthStore.prefs(c)
    private fun folder(c: Context, id: String) = File(File(c.filesDir, FOLDER), id)
    fun list(c: Context) = FocusModePolicy.decode(prefs(c).getString(LIST, null))
    fun activeId(p: SharedPreferences) = p.getString(ACTIVE, "").orEmpty()
    fun active(c: Context): FocusMode? {
        val id = activeId(prefs(c))
        return if (id.isEmpty()) null else list(c).firstOrNull { it.id == id }
    }
    fun directories(c: Context) = File(c.filesDir, FOLDER).listFiles()
        ?.filter { it.isDirectory && FocusModePolicy.validId(it.name) }.orEmpty()

    /** Where the picture of a mode is, or of the normal look for null. */
    fun directory(c: Context, mode: FocusMode?): File? =
        if (mode?.id == active(c)?.id) DepthStore.activeDirectory(c) else folder(c, mode?.id ?: NORMAL)

    /** Keeps the look in use in the folder of the mode it belongs to. */
    private fun store(c: Context) {
        if (WallpaperProfiles.editingPhoto) throw Busy()
        if (!DepthStore.hasArtwork(c)) throw NoWallpaper()
        val mode = active(c)
        val p = prefs(c)
        val target = folder(c, mode?.id ?: NORMAL)
        val part = folder(c, target.name + ".part")
        part.deleteRecursively()
        WallpaperProfiles.write(c, part, mode?.name ?: "Normal") {
            it.put("profile", p.getString("active_wallpaper_profile", "").orEmpty())
            if (p.getBoolean("cinematic_enabled", false)) it.put("video", p.getLong("cinematic_revision", 0L).toString())
        }
        target.deleteRecursively()
        check(part.renameTo(target)) { "Cannot keep the current look" }
    }

    /** Makes a mode that starts with the look in use, and turns it on. Off the main thread, like all below. */
    @Synchronized
    fun create(c: Context, name: String): FocusMode {
        val modes = list(c)
        require(modes.size < FocusModePolicy.LIMIT)
        val mode = FocusMode(UUID.randomUUID().toString(), requireNotNull(FocusModePolicy.name(name).ifEmpty { null }))
        store(c)
        LookOwn.leave(DepthStore.prefs(c), activeId(prefs(c))) // [BARU]
        check(prefs(c).edit().putString(LIST, FocusModePolicy.encode(modes + mode)).putString(ACTIVE, mode.id).commit())
        changed(c)
        return mode
    }

    /** [BARU] Makes a mode that starts as a copy of [from], or of the normal look for null, without turning it on. */
    @Synchronized
    fun copy(c: Context, from: String?, name: String): FocusMode {
        val modes = list(c)
        require(modes.size < FocusModePolicy.LIMIT)
        val mode = FocusMode(UUID.randomUUID().toString(), requireNotNull(FocusModePolicy.name(name).ifEmpty { null }))
        val source = folder(c, from ?: NORMAL); val target = folder(c, mode.id)
        if (activeId(prefs(c)) == from.orEmpty() || !source.isDirectory) {
            if (WallpaperProfiles.editingPhoto) throw Busy()
            if (!DepthStore.hasArtwork(c)) throw NoWallpaper()
            WallpaperProfiles.write(c, target, mode.name)
        } else try { check(source.copyRecursively(target)) } catch (e: Throwable) { target.deleteRecursively(); throw e }
        LookOwn.copy(DepthStore.prefs(c), from.orEmpty(), mode.id)
        check(prefs(c).edit().putString(LIST, FocusModePolicy.encode(modes + mode)).commit())
        changed(c)
        return mode
    }

    /** [BARU] Settings of a look that lies in its folder, for reading or changing. Null for the look in use, whose settings are the app's own. */
    internal fun kept(c: Context, id: String): File? = if (activeId(prefs(c)) == id) null else File(folder(c, id.ifEmpty { NORMAL }), "profile.json").takeIf { it.isFile }

    @Synchronized
    fun rename(c: Context, id: String, name: String) {
        val clean = requireNotNull(FocusModePolicy.name(name).ifEmpty { null })
        check(prefs(c).edit().putString(LIST, FocusModePolicy.encode(list(c).map { if (it.id == id) it.copy(name = clean) else it })).commit())
        changed(c)
    }

    @Synchronized
    fun delete(c: Context, id: String) {
        if (active(c)?.id == id) switch(c, null)
        check(prefs(c).edit().putString(LIST, FocusModePolicy.encode(list(c).filter { it.id != id })).commit())
        LookOwn.forget(DepthStore.prefs(c), id) // [BARU]
        tidy(c)
        changed(c)
    }

    /** Turns a mode on, or with null goes back to the normal look. */
    @Synchronized
    fun switch(c: Context, id: String?, self: Boolean = false) {
        if (active(c)?.id == id) return
        val from = activeId(prefs(c)) // [BARU]
        val source = folder(c, id ?: NORMAL)
        if (id == null && !source.isDirectory) { // Without the normal look there is nothing to go back to, but the mode can still end.
            LookOwn.leave(DepthStore.prefs(c), from) // [BARU]
            check(prefs(c).edit().putString(ACTIVE, "").commit())
            changed(c, self)
            return
        }
        val saved = JSONObject(File(source, "profile.json").readText())
        store(c)
        val p = prefs(c)
        WallpaperProfiles.apply(c, source, false) { edit ->
            edit.putString(ACTIVE, id.orEmpty()).putString("active_wallpaper_profile", saved.optString("profile"))
            // There is one depth video. It comes back only if it is still the one this look used.
            val video = saved.optString("video").toLongOrNull() ?: 0L
            if (video > 0L && video == p.getLong("cinematic_revision", 0L)) edit.putBoolean("cinematic_enabled", true)
        }
        source.deleteRecursively()
        LookOwn.leave(DepthStore.prefs(c), from); LookOwn.enter(DepthStore.prefs(c), id.orEmpty()) // [BARU] What this look alone changes.
        LockDiary.note(if (id == null) "focus mode off" else "focus mode on")
        changed(c, self)
    }

    /** Removes looks that no mode uses. */
    @Synchronized
    fun tidy(c: Context) {
        val on = active(c)
        val keep = list(c).map { it.id }.toSet() + if (on != null) setOf(NORMAL) else emptySet()
        File(c.filesDir, FOLDER).listFiles()?.forEach { if (it.name !in keep || it.name == on?.id) it.deleteRecursively() }
    }

    /** From the lock screen button: the next mode, and the normal look after the last. On the main thread. */
    fun next(c: Context) {
        val app = c.applicationContext
        val modes = list(app)
        if (modes.isEmpty()) {
            say(app, "Buat mod fokus dalam LockStudio dahulu.", "Create a focus mode in LockStudio first.")
            return
        }
        if (!switching.compareAndSet(false, true)) return
        val target = FocusModePolicy.next(modes, active(app))
        Thread {
            val result = runCatching { switch(app, target?.id) }
            Handler(Looper.getMainLooper()).post {
                switching.set(false)
                result.onSuccess { say(app, "Fokus: " + (target?.name ?: "Biasa"), "Focus: " + (target?.name ?: "Normal")) }
                    .onFailure { say(app, reason(it, true), reason(it, false)) }
            }
        }.start()
    }

    fun reason(error: Throwable, ms: Boolean): String {
        Log.w("LockStudioFocus", "Focus mode not changed", error)
        return when (error) {
            is Busy -> if (ms) "Wallpaper masih diproses. Cuba lagi sekejap." else "The wallpaper is still being processed. Try again in a moment."
            is NoWallpaper -> if (ms) "Pilih wallpaper untuk lockscreen dahulu." else "Choose a lock screen wallpaper first."
            else -> if (ms) "Mod fokus tidak dapat ditukar." else "The focus mode could not be changed."
        }
    }

    private fun say(c: Context, ms: String, en: String) =
        Toast.makeText(c, if (StudioLocale.ms(c)) ms else en, Toast.LENGTH_SHORT).show()

    private fun changed(c: Context, self: Boolean = false) {
        runCatching { StudioLink.moved(c, self) } // [BARU] Tells the launcher, when the user keeps the two in step.
        runCatching { TileService.requestListeningState(c, android.content.ComponentName(c, FocusTile::class.java)) }
    }
}
