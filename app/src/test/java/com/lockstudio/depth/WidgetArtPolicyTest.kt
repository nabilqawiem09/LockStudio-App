package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetArtPolicyTest {
    @Test fun unknownOrMissingLookIsClassic() {
        assertEquals(WidgetLook.CLASSIC, WidgetLook.parse(null))
        assertEquals(WidgetLook.CLASSIC, WidgetLook.parse("gone"))
        for (look in WidgetLook.entries) assertEquals(look, WidgetLook.parse(look.id))
    }
    @Test fun transparentWidgetsLoseTheirCardButNotTheirDrawing() {
        assertEquals(WidgetLook.LINE, WidgetArtPolicy.shown(WidgetLook.COLOUR, true))
        assertEquals(WidgetLook.CLASSIC, WidgetArtPolicy.shown(WidgetLook.CLASSIC, true))
        assertEquals(WidgetLook.ART, WidgetArtPolicy.shown(WidgetLook.ART, false))
    }
    @Test fun classicKeepsItsRowsAndDrawnRowsFitTheirBudget() {
        assertEquals(60f, WidgetArtPolicy.rowDp(WidgetLook.CLASSIC), 0f)
        val row = WidgetArtPolicy.rowDp(WidgetLook.ART)
        assertTrue(row <= CompactWidgetPolicy.rowBudgetDp(1, true))
        assertTrue(2 * row + 6f <= CompactWidgetPolicy.rowBudgetDp(4, true))
        assertEquals(136f, CompactWidgetPolicy.rowBudgetDp(4), 0f)
        assertEquals(2 * WidgetArtPolicy.UNIT + 6f, WidgetArtPolicy.WIDE, 0f)
    }
    @Test fun lowRowsShowTextInstead() {
        assertTrue(WidgetArtPolicy.drawable(76f))
        assertFalse(WidgetArtPolicy.drawable(50f))
        assertFalse(WidgetArtPolicy.drawable(Float.NaN))
    }
    @Test fun readsNumbersFromReadings() {
        assertEquals(12f, WidgetArtPolicy.number("12 km/h")!!, 0f)
        assertEquals(7.2f, WidgetArtPolicy.number("7,2")!!, 0f)
        assertEquals(-4f, WidgetArtPolicy.number("-4°")!!, 0f)
        assertNull(WidgetArtPolicy.number("—"))
        assertEquals(24 to 33, WidgetArtPolicy.range("24°–33°"))
        assertEquals(-4 to 2, WidgetArtPolicy.range("-4°–2°"))
        assertNull(WidgetArtPolicy.range("—"))
    }
    @Test fun temperatureMarkStaysOnItsBar() {
        assertEquals(0f, WidgetArtPolicy.between(20, 24, 33), 0f)
        assertEquals(1f, WidgetArtPolicy.between(40, 24, 33), 0f)
        assertEquals(.5f, WidgetArtPolicy.between(24, 24, 24), 0f)
    }
    @Test fun uvAndAirBands() {
        assertEquals(listOf(0, 1, 2, 3, 4), listOf(2.9f, 3f, 6f, 8f, 11f).map(WidgetArtPolicy::uvBand))
        assertEquals(listOf(0, 1, 2, 3, 4, 5), listOf(50, 51, 101, 151, 201, 301).map(WidgetArtPolicy::aqiBand))
        assertEquals("Sederhana", WidgetArtPolicy.aqiWord(62, true))
        assertEquals("High", WidgetArtPolicy.uvWord(7.2f, false))
    }
    @Test fun clockTimesSplitFromTheirHalfOfTheDay() {
        assertEquals("1:19" to "PM", WidgetArtPolicy.time("1:19 PM"))
        assertEquals("1:19" to "PM", WidgetArtPolicy.time("1:19\u202fPM"))
        assertEquals("13:19" to "", WidgetArtPolicy.time("13:19"))
    }
    @Test fun countdownMarks() {
        assertEquals(0f, WidgetArtPolicy.hourPart(-5L), 0f)
        assertEquals(.5f, WidgetArtPolicy.hourPart(1_800_000L), 0f)
        assertEquals(1f, WidgetArtPolicy.hourPart(7_200_000L), 0f)
    }
}
