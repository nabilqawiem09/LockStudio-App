package com.lockstudio.depth

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PatternMatcher
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import studio.connect.Door
import studio.connect.Host
import studio.connect.Link
import studio.connect.Peer
import studio.connect.Side

/** [BARU] The way in for the launcher; see [Door]. */
class StudioDoor : Door() { override fun link() = StudioLink.get(context!!) }

/** [BARU] LockStudio's half of Studio Connect. Without the launcher it does nothing, and nothing here is needed for the lock screen to work. */
internal object StudioLink {
    @Volatile private var made: Link? = null
    fun get(c: Context): Link = made ?: synchronized(this) { made ?: Link(c.applicationContext, LockHost(c.applicationContext)).also { made = it; val app = c.applicationContext; it.listeners += { StudioWall.follow(app, it) } } }
    /** Null until something has asked for the link. */
    val known: Link? get() = made

    /** The first lock screen of a new process goes first. */
    fun start(c: Context) { val app = c.applicationContext; runCatching { watch(app) }; Handler(Looper.getMainLooper()).postDelayed({ runCatching { get(app).touch() } }, 6_000) }

    /** [BARU] The launcher was installed, updated or removed. This process lives for days, and would otherwise keep the picture of a launcher that is gone. */
    internal val packages = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { runCatching { get(c).check() } } }
    private fun watch(app: Context) {
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED); addAction(Intent.ACTION_PACKAGE_REPLACED); addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED); addDataScheme("package")
            for (n in listOf(Peer.HOME.name, Peer.HOME.name + ".debug")) addDataSchemeSpecificPart(n, PatternMatcher.PATTERN_LITERAL)
        }
        if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(packages, f, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") app.registerReceiver(packages, f)
    }
    fun moved(c: Context, self: Boolean) = get(c).moved(self)

    /** A change of look that came while one of LockStudio's own screens was open, where it would have mixed two looks. */
    @Volatile internal var waiting: String? = null
    fun resume() {
        val id = waiting ?: return; waiting = null; val link = made ?: return
        Thread { runCatching { if (!LockDiary.screensOpen()) FocusModes.switch(link.host.let { (it as LockHost).c }, id.ifEmpty { null }) else waiting = id } }.start()
    }
}

private class LockHost(val c: Context) : Host {
    override val side = Side.LOCK
    override fun active() = FocusModes.active(c)?.id.orEmpty()

    override fun enter(id: String) {
        if (id.isNotEmpty() && FocusModes.list(c).none { it.id == id }) return
        if (LockDiary.screensOpen()) { StudioLink.waiting = id; return }
        StudioLink.waiting = null
        FocusModes.switch(c, id.ifEmpty { null })
    }

    override fun facts(): JSONObject = JSONObject().put("version", version()).put("lock", DepthStore.prefs(c).getBoolean("overlay_enabled", false)).put("picture", DepthStore.hasArtwork(c))
    private fun version() = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull().orEmpty()

    private fun shot(id: String) = File(File(c.cacheDir, "connect"), "look-${id.ifEmpty { "normal" }}.jpg")

    override fun answer(method: String, arg: JSONObject): JSONObject? {
        val id = arg.optString("id"); if (id.isNotEmpty() && !FocusModePolicy.validId(id)) return null
        return when (method) {
            "looks" -> JSONObject().put("active", active()).put("most", FocusModePolicy.LIMIT).put("looks", JSONArray().apply { FocusModes.list(c).forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } })
            "styles" -> JSONObject().put("styles", JSONArray().apply { LookEdit.styles.forEach { put(JSONObject().put("id", it.name).put("name", "${it.title} · ${it.collection.name.lowercase().replaceFirstChar(Char::uppercase)}")) } })
                .put("depths", JSONArray().apply { LookEdit.depths.forEach { put(JSONObject().put("id", it.name).put("name", it.title)) } }).put("materials", JSONArray(SmartWidgets.materials))
            "look" -> LookEdit.read(c, id)
            "copy" -> try { JSONObject().put("id", FocusModes.copy(c, id.ifEmpty { null }, arg.optString("name")).id) } catch (e: FocusModes.NoWallpaper) { JSONObject().put("error", "picture") } catch (e: FocusModes.Busy) { JSONObject().put("error", "busy") } catch (e: IllegalArgumentException) { android.util.Log.w("StudioLink", "The look was not copied", e); JSONObject().put("error", if (FocusModes.list(c).size >= FocusModePolicy.LIMIT) "full" else "other") }
            "rename" -> if (id.isEmpty() || FocusModePolicy.name(arg.optString("name")).isEmpty()) null else { FocusModes.rename(c, id, arg.optString("name")); JSONObject() }
            // Deleting a look also deletes its picture, so the launcher can only untie it. That stays with the user, in LockStudio.
            "edit" -> { val set = LookEdit.check(arg.optJSONObject("set") ?: JSONObject()) ?: return null
                if (!StudioLink.get(c).doc.on(studio.connect.Share.NOTIFICATIONS) && set.keys.any { "notif" in it }) return null
                LookEdit.write(c, id, set); LookEdit.read(c, id) }
            "draw" -> { val set = LookEdit.check(arg.optJSONObject("set") ?: JSONObject()) ?: return null
                LookEdit.picture(c, id, set, shot(id), arg.optInt("cards", 0).coerceIn(0, 3))?.let { JSONObject().put("file", "look/${id.ifEmpty { "normal" }}") } }
            else -> null
        }
    }

    override fun file(path: List<String>): File? = when {
        path.size == 2 && path[0] == "look" && (path[1] == "normal" || FocusModePolicy.validId(path[1])) -> shot(path[1].replace("normal", "")).takeIf { it.isFile }
        else -> null
    }
}
