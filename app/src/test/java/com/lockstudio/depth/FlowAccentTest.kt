package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Test

class FlowAccentTest {
    private fun fill(color: Long, n: Int = 100) = IntArray(n) { color.toInt() }

    @Test fun picksTheAccentClosestToTheWallpaper() {
        assertEquals("lavender", FlowAccent.nearest(fill(0xff3040d0)))
        assertEquals("cyan", FlowAccent.nearest(fill(0xff20a0c0)))
        assertEquals("mint", FlowAccent.nearest(fill(0xff20a050)))
        assertEquals("gold", FlowAccent.nearest(fill(0xffe0b030)))
        assertEquals("peach", FlowAccent.nearest(fill(0xffe07030)))
        assertEquals("pink", FlowAccent.nearest(fill(0xffe03070)))
    }
    @Test fun wrapsAroundRed() = assertEquals("pink", FlowAccent.nearest(fill(0xffe02030)))
    @Test fun colourlessPictureKeepsTheDefault() {
        assertEquals("lavender", FlowAccent.nearest(fill(0xff808080)))
        assertEquals("lavender", FlowAccent.nearest(fill(0xff000000)))
        // A single coloured speck does not decide the theme.
        assertEquals("lavender", FlowAccent.nearest(fill(0xff101010, 99) + fill(0xff20a050, 1)))
    }
    @Test fun strongestColourWins() =
        assertEquals("mint", FlowAccent.nearest(fill(0xff20a050, 60) + fill(0xffe07030, 40)))
}
