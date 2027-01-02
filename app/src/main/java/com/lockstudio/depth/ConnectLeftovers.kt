package com.lockstudio.depth

import android.content.Context
import android.content.SharedPreferences
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * [BARU] The betas of 17.1.0 could be linked with a launcher. The link is gone; this removes what it left behind, once. LockStudio's own
 * wallpaper, modes and settings were never replaced by it and are not touched.
 */
internal object ConnectLeftovers {
    private const val OWN = "focus_own"
    private const val USUAL = "focus_own_usual"
    private val keys = listOf("studio_wall", "studio_look", "studio_icons", OWN, USUAL)

    fun clear(c: Context) {
        val p = DepthStore.prefs(c)
        if (keys.none(p::contains) && !File(c.filesDir, "studio_connect").exists()) return
        settle(p, FocusModes.activeId(p))
        for (n in listOf("studio_wall", "studio_icons", "studio_connect")) File(c.filesDir, n).deleteRecursively()
        File(c.cacheDir, "connect").deleteRecursively()
    }

    /**
     * A mode could hold notification settings, buttons and the power mode of its own. Where such a mode is on, the usual ones come back,
     * except what the user has changed in LockStudio since.
     */
    fun settle(p: SharedPreferences, active: String) {
        fun json(key: String) = runCatching { JSONObject(p.getString(key, "{}")!!) }.getOrDefault(JSONObject())
        val usual = json(USUAL); val own = json(OWN).optJSONObject(active) ?: JSONObject(); val e = p.edit()
        for (k in usual.keys()) if (same(p.all[k], own.opt(k))) put(e, k, usual.get(k))
        for (k in keys) e.remove(k)
        e.commit()
    }

    private fun same(now: Any?, set: Any?) = when (now) {
        is Set<*> -> set is JSONArray && now == (0 until set.length()).map(set::get).toSet()
        else -> now == set
    }
    private fun put(e: SharedPreferences.Editor, k: String, v: Any) { when (v) {
        is String -> e.putString(k, v); is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v)
        is JSONArray -> e.putStringSet(k, (0 until v.length()).map { v.getString(it) }.toSet()); else -> e.remove(k)
    } }
}
