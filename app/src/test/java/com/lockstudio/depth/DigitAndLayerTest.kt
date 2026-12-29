package com.lockstudio.depth

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class DigitAndLayerTest {
    private val aquatic = "AQUATIC"

    @Test fun digitChangesSurviveSaving() {
        val looks = listOf(DigitLook(x = -40, color = 0xff102030.toInt()), DigitLook(), DigitLook(height = 140, material = "pearl"), DigitLook(turn = -12, bold = 30, opacity = 60))
        assertEquals(looks, DigitLooks.decode(DigitLooks.encode(mapOf(aquatic to looks)))[aquatic])
    }
    @Test fun unchangedDigitsAreNotSaved() {
        assertEquals("{}", DigitLooks.encode(mapOf(aquatic to List(4) { DigitLook() })))
        assertTrue(DigitLooks.decode(null).isEmpty())
    }
    @Test fun damagedDigitSettingsFallBackToTheClock() {
        assertTrue(DigitLooks.decode("not json").isEmpty())
        assertTrue(DigitLooks.decode("{\"NOPE\":[{},{},{},{}]}").isEmpty())
        assertTrue(DigitLooks.decode("{\"AQUATIC\":[{\"x\":5}]}").isEmpty())
        assertThrows(Throwable::class.java) { DigitLooks.parse("{\"AQUATIC\":[]}") }
    }
    @Test fun digitsStayInTheirLimits() {
        val d = DigitLook(9999, -9999, 1, 999, 400, 500, 0x00112233, 0, "glass").bounded()
        assertEquals(DigitLook(300, -500, 50, 180, 45, 100, 0xff112233.toInt(), 15, ""), d)
    }
    @Test fun oneDigitHoursTakeTheSecondPlace() {
        assertEquals(1, DigitLooks.place(false, 0, 1))
        assertEquals(0, DigitLooks.place(false, 0, 2))
        assertEquals(1, DigitLooks.place(false, 1, 2))
        assertEquals(1, DigitLooks.place(false, 1, 1))
        assertEquals(2, DigitLooks.place(true, 0, 1))
        assertEquals(3, DigitLooks.place(true, 1, 2))
    }
    @Test fun fullDigitSettingsFitTheLimit() {
        val all = DigitLook(-300, -500, 180, 180, -45, 100, 0xff000000.toInt(), 15, "titanium")
        assertTrue(DigitLooks.encode(MultiStyleDepthClockView.DepthMode.entries.associate { it.name to List(4) { all } }).length <= 6000)
    }
    @Test fun layersOfOlderVersionsKeepTheirLook() {
        val old = FreeClockLayers.decode("[{\"type\":\"Text\",\"x\":0.3,\"y\":0.4,\"size\":0.5,\"rotation\":10,\"text\":\"Hai\",\"color\":-1}]").single()
        assertEquals(100, old.opacity); assertFalse(old.hidden); assertFalse(old.locked); assertEquals(0, old.group)
    }
    @Test fun groupsMoveTogetherButLockedLayersStay() {
        val list = listOf(FreeClockLayers.Layer("Date", .3f, .3f, group = 1), FreeClockLayers.Layer("Text", .5f, .5f, group = 1),
            FreeClockLayers.Layer("Shape", .5f, .5f, group = 1, locked = true), FreeClockLayers.Layer("Battery", .5f, .5f))
        val next = FreeClockLayers.replace(list, 0, list[0].copy(x = .4f))
        assertEquals(.4f, next[0].x, .001f); assertEquals(.6f, next[1].x, .001f)
        assertEquals(list[2], next[2]); assertEquals(list[3], next[3])
    }
    @Test fun waveSpeedKeepsTheOldDefault() {
        assertEquals(6000L, AquaticPolicy.period(100))
        assertEquals(2000L, AquaticPolicy.period(300))
    }
    @Test fun colourCodes() {
        assertEquals(0xff8fc7ff.toInt(), StudioColours.parse("#8FC7FF"))
        assertNull(StudioColours.parse("#12345"))
    }
}
