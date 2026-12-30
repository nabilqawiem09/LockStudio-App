package com.lockstudio.depth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AliveUnlockTest {
    @Test fun glowsFromNothingToFull() {
        assertEquals(0f, AlivePolicy.glow(0L), 0f)
        assertEquals(1f, AlivePolicy.glow(AlivePolicy.DURATION), 0f)
        assertEquals(1f, AlivePolicy.glow(AlivePolicy.DURATION * 5), 0f)
        val steps = (0L..AlivePolicy.DURATION step 10L).map(AlivePolicy::glow)
        assertTrue(steps.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test fun sameShapeKeepsTheWholePicture() =
        assertArrayEquals(intArrayOf(0, 0, 1080, 2400), AlivePolicy.crop(1080, 2400, 540, 1200))

    @Test fun otherShapesAreCutEvenlyOnBothSides() {
        assertArrayEquals(intArrayOf(275, 0, 725, 1000), AlivePolicy.crop(1000, 1000, 450, 1000))
        assertArrayEquals(intArrayOf(0, 250, 1000, 750), AlivePolicy.crop(1000, 1000, 1000, 500))
    }

    @Test fun cropStaysInsideThePicture() {
        for ((w, h) in listOf(1 to 1, 1 to 4000, 4000 to 1, 1079 to 2399)) {
            val (left, top, right, bottom) = AlivePolicy.crop(w, h, 1080, 2400)
            assertTrue(left >= 0 && top >= 0 && right in left + 1..w && bottom in top + 1..h)
        }
    }

    @Test fun thePictureStaysUntilTheHomeWallpaperIsReady() {
        assertEquals(AlivePolicy.DURATION + 60L, AlivePolicy.fadeAt(0L))
        assertEquals(AlivePolicy.DURATION + 60L, AlivePolicy.fadeAt(300L))
        assertEquals(900L + AlivePolicy.SETTLE, AlivePolicy.fadeAt(900L))
    }

    @Test fun theSecondPictureBelongsToTheWallpaper() = assertTrue(AliveUnlock.FILE in WallpaperProfiles.fileNames)
}
