package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LockEffectsTest {
    private fun picture(top: Int, bottom: Int) = IntArray(24 * 52) { if (it < 24 * 30) top else bottom }

    @Test fun everyEffectHasItsOwnSwitch() = assertEquals(5, LockEffects.keys.distinct().size)

    @Test fun cardsFoldOnlyWhenSeveralCoverAFace() {
        assertTrue(NotificationFoldPolicy.folds(3, 900f, 1200f))
        assertFalse(NotificationFoldPolicy.folds(3, 1300f, 1200f))
        assertFalse(NotificationFoldPolicy.folds(1, 900f, 1200f))
        assertFalse(NotificationFoldPolicy.folds(3, 900f, 0f))
    }

    @Test fun faceZoneIsTheTopOfTheVisibleSubject() {
        assertEquals(500f + 1000f * NotificationFoldPolicy.HEAD, NotificationFoldPolicy.headBottom(500f, 1500f, 2000f), .1f)
        assertEquals(1000f * NotificationFoldPolicy.HEAD, NotificationFoldPolicy.headBottom(-400f, 1000f, 2000f), .1f)
        assertEquals(0f, NotificationFoldPolicy.headBottom(1950f, 2600f, 2000f), 0f)
    }

    @Test fun openListStartsBelowTheFacesButStaysReadable() {
        assertEquals(900f, NotificationFoldPolicy.readerTop(900f, 0f, 2100f, 3f), 0f)
        assertEquals(1200f, NotificationFoldPolicy.readerTop(900f, 1200f, 2100f, 3f), 0f)
        assertEquals(2100f - 3f * NotificationFoldPolicy.READER_DP, NotificationFoldPolicy.readerTop(900f, 1900f, 2100f, 3f), 0f)
        assertEquals(1300f, NotificationFoldPolicy.readerTop(1300f, 1200f, 2100f, 3f), 0f)
    }

    @Test fun widgetsMoveOnlyForFacesInTheirBand() {
        assertTrue(FaceClearance.widgetsCover(1000f, 1700f, 3000f))
        assertFalse(FaceClearance.widgetsCover(2000f, 2500f, 3000f))
        assertFalse(FaceClearance.widgetsCover(100f, 700f, 3000f))
        assertFalse(FaceClearance.widgetsCover(0f, 0f, 3000f))
    }

    @Test fun dateStaysReadableOnEveryGrey() {
        for (step in 0..20) for (colour in listOf(0xff575b65.toInt(), 0xffc8cbd5.toInt())) {
            val level = step * 255 / 20
            val ground = 0xff000000.toInt() or (level shl 16) or (level shl 8) or level
            assertTrue(PaletteColours.contrast(CaptionInk.on(colour, step / 20f), ground) >= 3f)
        }
        assertEquals(0xffc8cbd5.toInt(), CaptionInk.on(0xffc8cbd5.toInt(), .1f))
    }

    @Test fun sceneryNeverFoldsUnlessAPersonIsFound() {
        assertFalse(NotificationFoldPolicy.faces("landscape", false))
        assertTrue(NotificationFoldPolicy.faces("landscape", true))
        assertTrue(NotificationFoldPolicy.faces("unknown", false))
    }

    @Test fun strayPixelsAreNotASubject() {
        val alpha = IntArray(50 * 10)
        alpha[3] = 255
        assertNull(NotificationFoldPolicy.rows(alpha, 50))
        for (y in 4..7) for (x in 10..20) alpha[y * 50 + x] = 255
        assertEquals(4 to 7, NotificationFoldPolicy.rows(alpha, 50))
    }

    @Test fun paletteStaysReadableOnEveryPicture() {
        val samples = listOf(0xffffffff, 0xff000000, 0xfff0d9c2, 0xff1d2b4a, 0xff808080, 0xffff0000, 0xffffff00, 0xff00c060)
        for (top in samples) for (bottom in samples) {
            val palette = PaletteColours.of(picture(top.toInt(), bottom.toInt()), 24)!!
            for (light in listOf(true, false)) {
                assertTrue(PaletteColours.contrast(palette.ink(light), palette.card(light)) >= 7f)
                assertTrue(PaletteColours.contrast(palette.quiet(light), palette.card(light)) >= 4.5f)
                assertTrue(PaletteColours.contrast(palette.accent(light), palette.card(light)) >= 3f)
            }
            assertTrue(PaletteColours.contrast(palette.clock, top.toInt()) >= 3.8f)
            assertTrue(PaletteColours.contrast(palette.clockAccent, top.toInt()) >= 2.8f)
        }
    }

    @Test fun oldWeatherShowsNothing() {
        assertEquals(ScenePolicy.Sky.RAIN, ScenePolicy.sky(63, 60_000L))
        assertEquals(ScenePolicy.Sky.STORM, ScenePolicy.sky(95, 0L))
        assertEquals(ScenePolicy.Sky.NONE, ScenePolicy.sky(0, 0L))
        assertEquals(ScenePolicy.Sky.NONE, ScenePolicy.sky(63, 4 * 3600_000L))
        assertEquals(ScenePolicy.Sky.NONE, ScenePolicy.sky(63, -1L))
    }

    @Test fun chargingLightRisesWithTheBatteryAndStaysLow() {
        assertEquals(0f, ScenePolicy.glow(80, 0L), 0f)
        assertTrue(ScenePolicy.glow(20, 5000L) < ScenePolicy.glow(80, 5000L))
        assertTrue(ScenePolicy.glow(100, 5000L) <= .63f)
        assertEquals(0f, ScenePolicy.calm(20_000L, ScenePolicy.CHARGE_REST), 0f)
    }

    @Test fun wakeEndsWithEverythingInPlace() {
        for (stage in WakeSequence.Stage.entries) assertEquals(1f, WakeSequence.progress(stage, WakeSequence.total), 0f)
        assertEquals(0f, WakeSequence.progress(WakeSequence.Stage.CARDS, 100L), 0f)
        assertEquals(1f, WakeSequence.progress(WakeSequence.Stage.CARDS, -1L), 0f)
        assertFalse(WakeSequence.running(WakeSequence.total))
    }
}
