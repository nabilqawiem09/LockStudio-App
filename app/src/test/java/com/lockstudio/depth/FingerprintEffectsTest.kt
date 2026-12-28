package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class FingerprintEffectsTest {
    private fun visible(now: Long, released: Long = -1L) = FingerprintEffects.visibility(now, 1000L, released)

    @Test fun hiddenUntilTouched() {
        assertEquals(0f, FingerprintEffects.visibility(5000L, -1L, -1L), 0f)
        assertEquals(0f, visible(1000L), 0f)
        assertEquals(1f, visible(1200L), 0f)
    }

    @Test fun staysWhileTheFingerIsDown() {
        assertNull(FingerprintEffects.fadeAt(1000L, -1L))
        assertEquals(1f, visible(60_000L), 0f)
    }

    @Test fun aQuickTapStillShowsItLongEnoughToSee() {
        assertEquals(1f, visible(1950L, released = 1050L), 0f)
        assertEquals(0f, visible(2300L, released = 1050L), 0f)
    }

    @Test fun fadesAfterTheFingerLifts() {
        assertEquals(1f, visible(5500L, released = 5000L), 0f)
        assertTrue(visible(5700L, released = 5000L) in .1f..(.9f))
        assertEquals(0f, visible(6000L, released = 5000L), 0f)
    }
}
