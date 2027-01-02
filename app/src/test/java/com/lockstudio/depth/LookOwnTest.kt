package com.lockstudio.depth

import android.content.SharedPreferences
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** [BARU] Settings a mode changes for as long as it is on. */
class LookOwnTest {
    private class Memory(val m: MutableMap<String, Any?> = LinkedHashMap()) : SharedPreferences by KeptPrefs(m) {
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val todo = mutableListOf<() -> Unit>()
            private fun put(k: String?, v: Any?): SharedPreferences.Editor { todo += { if (v == null) m.remove(k) else m[k!!] = v }; return this }
            override fun putString(k: String?, v: String?) = put(k, v)
            override fun putStringSet(k: String?, v: Set<String>?) = put(k, v)
            override fun putInt(k: String?, v: Int) = put(k, v)
            override fun putLong(k: String?, v: Long) = put(k, v)
            override fun putFloat(k: String?, v: Float) = put(k, v)
            override fun putBoolean(k: String?, v: Boolean) = put(k, v)
            override fun remove(k: String?) = put(k, null)
            override fun clear(): SharedPreferences.Editor { todo += { m.clear() }; return this }
            override fun commit(): Boolean { todo.forEach { it() }; return true }
            override fun apply() { commit() }
        }
    }
    private val a = "11111111-1111-4111-8111-111111111111"; private val b = "22222222-2222-4222-8222-222222222222"
    private val dots = "notification_dot_mode"; private val hidden = "hidden_notification_apps"

    @Test fun `what a mode changed is undone when it ends`() {
        val p = Memory(mutableMapOf(dots to false, hidden to setOf("x.y")))
        LookOwn.set(p, a, mapOf(dots to true, hidden to JSONArray(listOf("a.b", "c.d")), "left_shortcut" to "camera")); assertEquals("Not on yet", false, p.m[dots])
        LookOwn.enter(p, a); assertEquals(true, p.m[dots]); assertEquals(setOf("a.b", "c.d"), p.m[hidden]); assertEquals("camera", p.m["left_shortcut"])
        LookOwn.leave(p, a); assertEquals(false, p.m[dots]); assertEquals(setOf("x.y"), p.m[hidden]); assertFalse("It had none before", p.m.containsKey("left_shortcut"))
        val before = LinkedHashMap(p.m); LookOwn.leave(p, a); assertEquals("Leaving twice changes nothing", before, p.m)
    }

    @Test fun `a mode without own settings leaves all as it is`() { val p = Memory(mutableMapOf(dots to true)); LookOwn.enter(p, b); assertEquals(mapOf<String, Any?>(dots to true), p.m); LookOwn.leave(p, b); assertEquals(true, p.m[dots]) }

    @Test fun `what is changed in LockStudio while the mode is on stays with the mode`() {
        val p = Memory(mutableMapOf(dots to false)); LookOwn.set(p, a, mapOf(dots to true)); LookOwn.enter(p, a); p.m[dots] = false; LookOwn.leave(p, a)
        assertEquals(false, LookOwn.of(p, a).get(dots)); assertEquals(false, p.m[dots])
    }

    @Test fun `the usual value can be changed behind a mode`() {
        val p = Memory(mutableMapOf(dots to false)); LookOwn.set(p, a, mapOf(dots to true)); LookOwn.enter(p, a)
        LookOwn.set(p, "", mapOf(dots to true)); LookOwn.set(p, "", mapOf(dots to false)); assertEquals(true, p.m[dots]);
        LookOwn.leave(p, a); assertEquals(false, p.m[dots])
        LookOwn.set(p, a, mapOf(dots to null)); assertEquals(0, LookOwn.of(p, a).length()); LookOwn.set(p, a, mapOf(dots to true)); LookOwn.copy(p, a, b); assertEquals(true, LookOwn.of(p, b).get(dots)); LookOwn.forget(p, a); assertEquals(0, LookOwn.of(p, a).length())
    }
}
