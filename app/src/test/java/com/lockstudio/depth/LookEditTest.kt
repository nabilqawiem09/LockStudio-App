package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [BARU] What the launcher sets must be seen on the lock screen, and what it does not set must stay. */
class LookEditTest {
    private val tall = mapOf<String, Any?>("depth_mode" to "ADAPTIVE_TALL", "clock_stretch" to 450, "position" to 12, "clock_style" to "IOS_10", "smart_widget_order" to "weather,battery_named", "widget_battery" to false)
    private fun whole(vararg set: Pair<String, Any?>) = LookEdit.whole(mapOf(*set)) { tall[it] }

    @Test fun `a size set by hand ends Auto Fit of the mode that is on`() {
        assertEquals(mapOf("clock_stretch" to 500, "adaptive_auto_height" to false), whole("clock_stretch" to 500))
        assertEquals(mapOf("size" to 80, "depth_mode" to "STANDARD", "clock_autofit" to false), whole("size" to 80, "depth_mode" to "STANDARD"))
        assertEquals(mapOf("size" to 80, "adaptive_auto_height" to true), whole("size" to 80, LookEdit.FIT to true))
    }
    @Test fun `what stays the same changes nothing else`() {
        assertEquals(mapOf("clock_stretch" to 450, "size" to 100, "color" to -1), whole("clock_stretch" to 450, "size" to 100, "color" to -1))
        assertEquals(emptyMap<String, Any?>(), whole("widget_battery" to true))
        assertEquals(emptyMap<String, Any?>(), whole())
    }
    @Test fun `a colour ends the automatic one`() = assertEquals(mapOf("color" to -256, "master_auto_color" to false, "clock_theme" to "auto"), whole("color" to -256))
    @Test fun `a widget joins and leaves the list`() {
        assertTrue(LookEdit.told("widget_battery") { tall[it] } as Boolean); assertFalse(LookEdit.told("widget_date") { tall[it] } as Boolean)
        assertEquals("weather,battery_named,date", whole("widget_date" to true)["smart_widget_order"])
        assertEquals("weather", whole("widget_battery" to false)["smart_widget_order"])
    }
    @Test fun `glass numerals give way to a style that was chosen`() =
        assertEquals("style", LookEdit.whole(mapOf("clock_style" to "SAM_02")) { if (it == GlassNumerals.KEY) "clear" else tall[it] }[GlassNumerals.KEY])

    @Test fun `the picture for the launcher hides personal words, and only there`() {
        val picture = KeptPrefs(mapOf("picture_for_launcher" to true))
        for (id in listOf("calendar", "reminder", "stack")) { assertTrue(id, LookEdit.hides(picture, id)); assertFalse(id, LookEdit.hides(KeptPrefs(emptyMap()), id)) }
        for (id in listOf("battery", "date", "alarm", "photo")) assertFalse(id, LookEdit.hides(picture, id))
    }
}
