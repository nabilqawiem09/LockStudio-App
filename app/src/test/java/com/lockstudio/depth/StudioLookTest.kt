package com.lockstudio.depth

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** [BARU] The launcher's look stands in front of the own one and goes away without a trace. */
class StudioLookTest {
    private fun p(vararg v: Pair<String, Any?>) = KeptPrefs(mapOf(*v))

    @Test fun `without the launcher each widget keeps its own material`() {
        assertEquals("Frost", StudioLook.material(p(), null, "Frost")); assertEquals("Pearl", StudioLook.material(p(), "Pearl", "Frost")); assertNull(StudioLook.light(p()))
        assertEquals("Deep", StudioLook.material(p("studio_look" to ""), "Deep", "Frost")); assertNull(StudioLook.light(p("studio_look" to "")))
    }

    @Test fun `with it the common material follows and a special one stays`() {
        val p = p("studio_look" to "Smoked|light"); assertEquals("Smoked", StudioLook.material(p, null, "Frost")); assertEquals("Chosen for all at once", "Smoked", StudioLook.material(p, "Frost", "Frost")); assertEquals("Pearl", StudioLook.material(p, "Pearl", "Frost"))
        assertEquals(true, StudioLook.light(p)); assertEquals(false, StudioLook.light(p("studio_look" to "Deep|dark")))
    }

    @Test fun `a file from the other app cannot fill the storage`() {
        var n = 0; StudioWall.bounded(ByteArrayInputStream(ByteArray(100_000)), 100_000) { _, k -> n += k }; assertEquals(100_000, n)
        assertThrows(IOException::class.java) { StudioWall.bounded(ByteArrayInputStream(ByteArray(100_001)), 100_000) { _, _ -> } }
    }
}
