package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class LockGestureTest {
    private fun read(startX: Float = 500f, dx: Float = 0f, dy: Float = 0f, held: Long = 100, sinceTap: Long = 9999, distance: Float = 0f) =
        LockGesturePolicy.read(startX, dx, dy, held, sinceTap, distance, 1000f, 20f, 3f)

    @Test fun tapsAndHolds() {
        assertNull("One tap does nothing", read())
        assertEquals(LockGesture.DOUBLE_TAP, read(sinceTap = 200))
        assertNull(read(sinceTap = 200, distance = 400f))
        assertNull(read(sinceTap = 500))
        assertEquals(LockGesture.HOLD, read(held = 700))
    }
    @Test fun sideSwipesNeedDistanceAndStraightness() {
        assertEquals(LockGesture.LEFT, read(dx = -300f))
        assertEquals(LockGesture.RIGHT, read(dx = 300f, dy = 40f))
        assertNull(read(dx = 100f))
        assertNull("A slanted swipe may be an unlock", read(dx = 300f, dy = -200f))
        assertNull("The edge belongs to Android", read(startX = 30f, dx = 300f))
        assertNull(read(startX = 980f, dx = -300f))
    }
    @Test fun unknownActionsFallBack() {
        assertEquals("editor", LockGesturePolicy.normalize(null, LockGesture.HOLD))
        assertEquals("none", LockGesturePolicy.normalize("rm -rf", LockGesture.LEFT))
        assertEquals("app:com.example.app", LockGesturePolicy.normalize("app:com.example.app", LockGesture.LEFT))
        assertTrue(LockGesture.entries.all { it.default in LockGesturePolicy.actions })
    }
    @Test fun aStuckSensorIsNotTrusted() {
        assertTrue(PocketPolicy.trusts(listOf(1000, 2000), 3000))
        assertFalse(PocketPolicy.trusts(listOf(1000, 2000, 3000), 3000))
        assertTrue(PocketPolicy.trusts(listOf(1000, 2000, 90_000), 90_000))
    }
}
