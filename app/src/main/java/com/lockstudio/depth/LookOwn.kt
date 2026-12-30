package com.lockstudio.depth

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * [BARU] Settings that one focus mode changes and the rest of the app does not: which notifications show, how they look, the two buttons
 * and how much effects may cost. While the mode is on they take the place of the usual ones, which are kept and come back after it.
 * A mode without any of these leaves everything as the user set it.
 */
internal object LookOwn {
    private const val OWN = "focus_own"
    private const val USUAL = "focus_own_usual"

    private fun json(p: SharedPreferences, key: String) = runCatching { JSONObject(p.getString(key, "{}")!!) }.getOrDefault(JSONObject())
    fun of(p: SharedPreferences, id: String): JSONObject = json(p, OWN).optJSONObject(id) ?: JSONObject()

    fun value(p: SharedPreferences, key: String): Any? = when (val v = p.all[key]) { is Set<*> -> JSONArray(v.filterIsInstance<String>().sorted()); else -> v }
    fun put(e: SharedPreferences.Editor, key: String, v: Any?) { when (v) {
        null, JSONObject.NULL -> e.remove(key); is String -> e.putString(key, v); is Boolean -> e.putBoolean(key, v); is Int -> e.putInt(key, v)
        is JSONArray -> e.putStringSet(key, (0 until v.length()).map { v.getString(it) }.toSet())
    } }
    private fun same(a: Any?, b: Any?) = (a ?: JSONObject.NULL).toString() == (b ?: JSONObject.NULL).toString()

    /** Puts the own settings of [id] in place of the usual ones. */
    fun enter(p: SharedPreferences, id: String) {
        val own = of(p, id); if (id.isEmpty() || own.length() == 0) return
        val usual = JSONObject(); val e = p.edit()
        for (k in own.keys()) { usual.put(k, value(p, k) ?: JSONObject.NULL); put(e, k, own.get(k)) }
        check(e.putString(USUAL, usual.toString()).commit())
    }

    /** Brings the usual ones back. What was changed meanwhile in LockStudio itself was meant for the mode that is on, so the mode keeps it. */
    fun leave(p: SharedPreferences, id: String) {
        val usual = json(p, USUAL); if (usual.length() == 0) return
        val all = json(p, OWN); val own = all.optJSONObject(id) ?: JSONObject(); val e = p.edit()
        for (k in usual.keys()) { val now = value(p, k); if (own.has(k) && now != null && !same(now, own.get(k))) own.put(k, now); put(e, k, usual.get(k)) }
        if (own.length() > 0 && id.isNotEmpty()) all.put(id, own)
        check(e.putString(OWN, all.toString()).remove(USUAL).commit())
    }

    /** Gives [id] its own [values]; null takes one away again. */
    fun set(p: SharedPreferences, id: String, values: Map<String, Any?>) {
        if (id.isEmpty()) { val e = p.edit(); val on = json(p, USUAL)
            // Another mode holds this setting now: the usual value waits behind it.
            for ((k, v) in values) if (on.has(k)) on.put(k, v ?: JSONObject.NULL) else put(e, k, v)
            if (on.length() > 0) e.putString(USUAL, on.toString()); check(e.commit()); return }
        val now = FocusModes.activeId(p) == id
        if (now) leave(p, id)
        val all = json(p, OWN); val own = all.optJSONObject(id) ?: JSONObject()
        for ((k, v) in values) if (v == null) own.remove(k) else own.put(k, v)
        if (own.length() == 0) all.remove(id) else all.put(id, own)
        check(p.edit().putString(OWN, all.toString()).commit())
        if (now) enter(p, id)
    }

    fun copy(p: SharedPreferences, from: String, to: String) { val own = of(p, from); if (own.length() > 0) set(p, to, own.keys().asSequence().associateWith { own.get(it) }) }
    fun forget(p: SharedPreferences, id: String) { val all = json(p, OWN); if (all.remove(id) != null) p.edit().putString(OWN, all.toString()).commit() }

    /** What [id] sees for [key]: its own value, or the usual one even while another mode holds it. */
    fun seen(p: SharedPreferences, id: String, key: String): Any? { of(p, id).opt(key)?.let { return it }
        val usual = json(p, USUAL); return if (usual.has(key)) usual.get(key).takeIf { it != JSONObject.NULL } else value(p, key) }
}
