package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassPolicyTest {
    private val levels = (0..20).map { it / 20f }
    private val darkCard = .10f
    private val lightCard = .96f

    private fun mix(back: Float, tint: Float, alpha: Float) = back * (1f - alpha) + tint * alpha

    @Test fun whiteTextStaysReadableOverAnyWallpaper() = levels.forEach {
        val behind = mix(it, darkCard, LiquidGlassPolicy.tintAlpha(it, it, darkCard, false))
        assertTrue("wallpaper $it", LiquidGlassPolicy.contrast(1f, behind) >= 4.5f)
    }

    @Test fun calmedWallpaperNeedsLessTintAndStaysReadable() = levels.forEach {
        val calm = LiquidGlassPolicy.soften(it)
        val alpha = LiquidGlassPolicy.tintAlpha(calm, calm, darkCard, false)
        assertTrue("wallpaper $it", LiquidGlassPolicy.contrast(1f, mix(calm, darkCard, alpha)) >= 4.5f)
        assertTrue(alpha <= LiquidGlassPolicy.tintAlpha(it, it, darkCard, false))
    }

    @Test fun darkTextStaysReadableOverAnyWallpaper() = levels.forEach {
        val behind = mix(it, lightCard, LiquidGlassPolicy.tintAlpha(it, it, lightCard, true))
        assertTrue("wallpaper $it", LiquidGlassPolicy.contrast(.09f, behind) >= 4.5f)
    }

    @Test fun frostIsMilkyAndReadable() = levels.forEach {
        for ((light, card, ink) in listOf(Triple(true, lightCard, .09f), Triple(false, darkCard, 1f))) {
            val alpha = NotificationFrost.tintAlpha(LiquidGlassPolicy.tintAlpha(it, it, card, light), light)
            assertTrue("wallpaper $it", LiquidGlassPolicy.contrast(ink, mix(it, card, alpha)) >= 4.5f)
            assertTrue(alpha >= .5f)
        }
    }

    @Test fun mixedWallpaperIsJudgedByItsWorstPart() {
        assertEquals(LiquidGlassPolicy.tintAlpha(1f, 1f, darkCard, false), LiquidGlassPolicy.tintAlpha(0f, 1f, darkCard, false), 0f)
        assertEquals(LiquidGlassPolicy.tintAlpha(0f, 0f, lightCard, true), LiquidGlassPolicy.tintAlpha(0f, 1f, lightCard, true), 0f)
    }

    @Test fun glassIsAlwaysClearerThanTheOldCard() = levels.forEach {
        assertTrue(LiquidGlassPolicy.tintAlpha(it, it, darkCard, false) < .80f)
    }

    @Test fun bentEdgeStaysClearOfTheText() {
        assertEquals(19.6f, LiquidGlassPolicy.band(380f, 340f, 28f, 1f), .01f)
        assertTrue(LiquidGlassPolicy.band(380f, 48f, 24f, 1f) <= 48f * .3f)
        assertEquals(0f, LiquidGlassPolicy.band(380f, 48f, 0f, 1f), 0f)
    }
}
