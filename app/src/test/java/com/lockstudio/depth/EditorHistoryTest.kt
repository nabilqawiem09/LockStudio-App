package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class EditorHistoryTest {
    private fun state(vararg pairs: Pair<String, Any>) = mapOf(*pairs)

    @Test fun undoAndRedoWalkEveryStep() {
        val h = EditorHistory(state("size" to 100))
        h.record(state("size" to 110), 0, false)
        h.record(state("size" to 110, "color" to 5), 5000, false)
        assertEquals(state("size" to 110), h.undo())
        assertEquals(state("size" to 100), h.undo())
        assertNull(h.undo())
        assertEquals(state("size" to 110), h.redo())
        h.record(state("size" to 70), 9000, false)
        assertNull(h.redo())
        assertEquals(state("size" to 110), h.undo())
    }

    @Test fun quickTicksOfOneSettingAreOneStep() {
        val h = EditorHistory(state("size" to 100))
        for (i in 1..60) h.record(state("size" to 100 + i), i * 50L, true)
        h.record(state("size" to 160, "date" to false), 3050, true)
        assertEquals(state("size" to 160), h.undo())
        assertEquals(state("size" to 100), h.undo())
        assertFalse(h.canUndo)
    }

    @Test fun aSliderBroughtBackLeavesNoStep() {
        val h = EditorHistory(state("size" to 100))
        h.record(state("size" to 101), 0, true)
        h.record(state("size" to 100), 100, true)
        assertFalse(h.canUndo)
    }

    @Test fun historyStaysBounded() {
        val h = EditorHistory(state("size" to 0), 3)
        for (i in 1..9) h.record(state("size" to i), i * 5000L, false)
        repeat(3) { assertNotNull(h.undo()) }
        assertNull(h.undo())
    }

    private fun edited() = AquaticDepthTest.FakePrefs().apply {
        edit().putString("clock_style", "SAM_03").putInt("position_x", 90).putString("signature_text", "Mine")
            .putString("smart_widget_order", "date,battery_named").putBoolean("smart_widget_limit_migrated", true)
            .putString("smart_place_date", "bottom").putString("battery_name_phone", "Pocket")
            .putString("left_shortcut", "torch").putString("chrome_theme", "dark")
            .putString("portrait_mode", "on").putString("master_presets", "{}").putLong("revision", 7).commit()
    }

    @Test fun resetOfTheClockLeavesTheRest() {
        val p = edited()
        EditorSettings.reset(p, true)
        assertFalse(p.contains("clock_style"))
        assertFalse(p.contains("position_x"))
        assertEquals("date,battery_named", p.getString("smart_widget_order", null))
        assertEquals("torch", p.getString("left_shortcut", null))
        assertEquals("Mine", p.getString("signature_text", null))
    }

    @Test fun resetOfTheLayoutKeepsContentAndCanBeUndone() {
        val p = edited()
        val before = LinkedHashMap(p.map)
        val h = EditorHistory(EditorSettings.read(p))
        EditorSettings.reset(p, false)
        for (key in listOf("clock_style", "smart_widget_order", "smart_place_date", "left_shortcut", "chrome_theme")) assertFalse(key, p.contains(key))
        for (key in listOf("signature_text", "battery_name_phone", "portrait_mode", "master_presets", "revision")) assertTrue(key, p.contains(key))
        h.record(EditorSettings.read(p), 0, false)
        EditorSettings.write(p, h.undo()!!)
        assertEquals(before.toSortedMap(), p.map.toSortedMap())
    }

    @Test fun aClockCloseToTheMiddleStandsInTheMiddle() {
        val w = 1344f
        for (tall in listOf(false, true)) {
            val space = ClockSpace(w, 2992f, 2090f, tall, 1f, true)
            // A wide clock pushed to its last position still leaves only a small offset.
            val wide = space.width(1.4f)
            assertEquals(w / 2f, space.left(.9f, wide) + wide / 2f, .5f)
            // A narrow clock may still stand at the side.
            val narrow = space.width(.6f)
            assertTrue(space.left(.9f, narrow) + narrow / 2f > w * .6f)
            assertEquals(50, space.xAt((w - narrow) / 2f + w * .03f, narrow, 70))
        }
    }
}
