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

    @Test fun frostStaysReadable() = levels.forEach { level ->
        for (look in FrostPolicy.Look.entries) {
            val (scale, lift) = FrostPolicy.even(look, level, level)
            for (seen in listOf(look.of(level), level * scale + lift)) {
                // A row on an open card adds a little white under white text.
                val contrast = if (look.darkText) LiquidGlassPolicy.contrast(.09f, seen) else LiquidGlassPolicy.contrast(1f, mix(seen, 1f, 0x12 / 255f))
                assertTrue("$look, wallpaper $level: $contrast", contrast >= 4.5f)
            }
        }
    }

    @Test fun frostIsClearNotMilky() {
        // Wallpaper that already suits the text keeps its own level.
        for (level in listOf(.1f, .2f, .25f)) assertEquals(level, FrostPolicy.Look.LIGHT.of(level), .06f)
        for (level in listOf(.75f, .85f, .95f)) assertEquals(level, FrostPolicy.Look.LIGHT_DARK_TEXT.of(level), .02f)
        levels.forEach { assertTrue("$it", FrostPolicy.Look.LIGHT.of(it) > FrostPolicy.Look.DARK.of(it)) }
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
