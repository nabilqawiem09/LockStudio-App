package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class FingerprintLocationTest {
    @Test fun usesTheMakersOwnSensorPosition() {
        assertEquals(.74f, FingerprintLocation.resolve(intArrayOf(540, 1776, 105), 1080, 2400, true), .0001f)
    }

    @Test fun ignoresMissingOrImpossiblePositions() {
        for (props in listOf(null, intArrayOf(), intArrayOf(672, 2261), intArrayOf(0, 0, 0), intArrayOf(672, 300, 115),
            intArrayOf(40, 2261, 115), intArrayOf(672, 2261, 0)))
            assertEquals(FingerprintLocation.PIXEL, FingerprintLocation.resolve(props, 1344, 2992, true), 0f)
        assertEquals(FingerprintLocation.PIXEL, FingerprintLocation.resolve(intArrayOf(672, 2261, 115), 0, 0, true), 0f)
        assertEquals(FingerprintLocation.OTHER, FingerprintLocation.resolve(null, 1080, 2400, false), 0f)
    }

    @Test fun pixelIconCoversTheSensorAndLeavesRoomForTheNowBar() {
        val h = 2992f; val d = 3f; val y = h * FingerprintLocation.PIXEL
        assertEquals(2261f, y, .5f)
        val (bar, height) = LockLayout.ORBIT.nowBarVertical(h, d, y)!!
        assertTrue(bar - height / 2f >= y + 49f * d - .01f)
        assertTrue(LockLayout.ORBIT.accessoryBottom(h, y, d, reserveNowBar = true) <= y - 38f * d)
    }
}
