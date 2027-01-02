package com.lockstudio.depth

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

/** [BARU] What the 17.1.0 betas left behind goes away, and nothing of the user's own with it. */
class ConnectLeftoversTest {
    private val a = "11111111-1111-4111-8111-111111111111"

    private fun prefs(m: MutableMap<String, Any?>): SharedPreferences {
        val todo = mutableListOf<() -> Unit>()
        lateinit var editor: SharedPreferences.Editor
        editor = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { _, f, x -> when (f.name) {
            "commit" -> { todo.forEach { it() }; true }
            "remove" -> { todo += { m.remove(x[0] as String) }; editor }
            else -> { todo += { m[x[0] as String] = x[1] }; editor }
        } } as SharedPreferences.Editor
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, f, x -> when (f.name) {
            "getAll" -> m; "getString" -> m[x[0]] ?: x[1]; "contains" -> x[0] in m; "edit" -> editor; else -> throw UnsupportedOperationException(f.name)
        } } as SharedPreferences
    }

    @Test fun `the usual settings come back from behind a mode, and a later choice stays`() {
        val m = mutableMapOf<String, Any?>("dots" to true, "hidden" to setOf("a.b"), "left" to "camera", "style" to "pills", "size" to 80, "studio_wall" to "p1", "studio_look" to "Deep|dark",
            "focus_own" to """{"$a":{"dots":true,"hidden":["a.b"],"left":"camera","style":"tint"}}""", "focus_own_usual" to """{"dots":false,"hidden":["x.y"],"left":null,"style":"classic"}""")
        ConnectLeftovers.settle(prefs(m), a)
        assertEquals(mapOf<String, Any?>("dots" to false, "hidden" to setOf("x.y"), "style" to "pills", "size" to 80), m)
    }

    @Test fun `without a mode that changed something only the leftovers go`() {
        val m = mutableMapOf<String, Any?>("dots" to true, "clock_style" to "IOS_10", "studio_icons" to "3|a.b", "focus_own" to """{"$a":{"dots":false}}""")
        ConnectLeftovers.settle(prefs(m), ""); assertEquals(mapOf<String, Any?>("dots" to true, "clock_style" to "IOS_10"), m)
    }
}
