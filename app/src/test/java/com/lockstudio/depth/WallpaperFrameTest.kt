package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class WallpaperFrameTest {
    @Test fun withoutChangesThePictureStaysCentred() {
        // A 4:3 photo on a tall screen, as every wallpaper was shown before.
        val scale = Framing.CENTRED.scale(1600, 1200, 1080f, 2400f)
        assertEquals(2f, scale, 0f)
        assertEquals((1080f - 3200f) / 2f, Framing.start(1080f, 3200f, 0f), 0f)
    }
    @Test fun theEndsOfTheRangeShowTheEdgesOfThePicture() {
        assertEquals(0f, Framing.start(1080f, 3200f, 1f), 0f)
        assertEquals(1080f - 3200f, Framing.start(1080f, 3200f, -1f), 0f)
    }
    @Test fun theScreenStaysCoveredWhateverTheFrame() {
        for (size in listOf(1080f, 1081f, 2000f, 9000f)) for (margin in listOf(0f, 27f)) for (step in -10..10) {
            val whole = size + margin * 2f
            val start = Framing.start(1080f, whole, step / 10f, margin)
            assertTrue(start <= -margin + .01f)
            assertTrue(start + whole >= 1080f + margin - .01f)
        }
    }
    @Test fun panUndoesStart() {
        for (step in -10..10) assertEquals(step / 10f, Framing.pan(1080f, 3200f, Framing.start(1080f, 3200f, step / 10f)), .001f)
        assertEquals(1f, Framing.pan(1080f, 3200f, 500f), 0f)
        assertEquals(0f, Framing.pan(1080f, 1080f, 40f), 0f)
    }
    @Test fun profilesCarryTheFrameAndTheEditorLeavesItAlone() {
        for (key in WallpaperFrame.keys) {
            assertEquals(3, WallpaperProfiles.type(key))
            assertFalse(EditorSettings.tracked(key))
            assertTrue(BackupFormat.setting(key))
        }
    }
}
