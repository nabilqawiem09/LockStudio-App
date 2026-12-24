package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyAccentTest {
    private val white = 0xffffffff.toInt()

    @Test fun unsetAndGreyColoursUseTheFallback() {
        for (color in listOf(0, 0xff000000.toInt(), 0xff808080.toInt(), white, 0xff111112.toInt()))
            assertEquals(ReplyAccent.FALLBACK, ReplyAccent.of(color))
    }

    @Test fun appColourIsKeptAndOpaque() {
        assertEquals(0xff25d366.toInt(), ReplyAccent.of(0x0025d366))
    }

    @Test fun darkAppColourIsLifted() {
        assertTrue(ReplyAccent.luminance(ReplyAccent.of(0xff00104a.toInt())) > ReplyAccent.luminance(0xff00104a.toInt()))
    }

    @Test fun arrowStaysReadableOnEveryAccent() {
        for (color in listOf(ReplyAccent.FALLBACK, 0xff25d366.toInt(), 0xfffffc00.toInt(), 0xff229ed9.toInt(), 0xffe1306c.toInt(), 0xff128c7e.toInt())) {
            val a = ReplyAccent.luminance(ReplyAccent.of(color))
            val b = ReplyAccent.luminance(ReplyAccent.on(ReplyAccent.of(color)))
            assertTrue("%08x".format(color), (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 3f)
        }
    }
}
