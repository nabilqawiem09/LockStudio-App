package com.lockstudio.depth

import com.lockstudio.depth.ColdStartPolicy.ALL
import com.lockstudio.depth.ColdStartPolicy.ALL_READ
import com.lockstudio.depth.ColdStartPolicy.BUTTONS
import com.lockstudio.depth.ColdStartPolicy.CARDS
import com.lockstudio.depth.ColdStartPolicy.CLOCK
import com.lockstudio.depth.ColdStartPolicy.CLOCK_READ
import com.lockstudio.depth.ColdStartPolicy.NOT_STARTED
import com.lockstudio.depth.ColdStartPolicy.PATIENCE_MS
import com.lockstudio.depth.ColdStartPolicy.PICTURE
import com.lockstudio.depth.ColdStartPolicy.READING
import com.lockstudio.depth.ColdStartPolicy.READING_MS
import com.lockstudio.depth.ColdStartPolicy.WIDGETS
import com.lockstudio.depth.ColdStartPolicy.next
import org.junit.Assert.assertEquals
import org.junit.Test

class ColdStartPolicyTest {
    @Test fun everyPartComesInItsOwnFrame() {
        val seen = generateSequence(PICTURE) { next(it, ALL_READ, 0L).takeIf { step -> step != it } }.toList()
        assertEquals(listOf(PICTURE, CLOCK, BUTTONS, WIDGETS, CARDS, ALL), seen)
    }

    @Test fun aPartWaitsForWhatItNeeds() {
        assertEquals(PICTURE, next(PICTURE, READING, PATIENCE_MS))
        assertEquals(CLOCK, next(PICTURE, CLOCK_READ, 0L))
        assertEquals(CLOCK, next(CLOCK, CLOCK_READ, PATIENCE_MS))
        assertEquals(BUTTONS, next(CLOCK, ALL_READ, 0L))
    }

    @Test fun nothingWaitsForever() {
        assertEquals(PICTURE, next(PICTURE, NOT_STARTED, 100L))
        assertEquals(CLOCK, next(PICTURE, NOT_STARTED, PATIENCE_MS))
        assertEquals(CLOCK, next(PICTURE, READING, READING_MS))
        assertEquals(BUTTONS, next(CLOCK, CLOCK_READ, READING_MS))
    }

    @Test fun aSlowGraphicsCardGetsAFewDrawingCallsAtATime() {
        assertEquals(listOf(3, 4, 6, 9, 13), generateSequence(ColdStartPolicy.ROOM) { ColdStartPolicy.room(it, 200L) }.take(5).toList())
        assertEquals(listOf(3, 12, 48, 192), generateSequence(ColdStartPolicy.ROOM) { ColdStartPolicy.room(it, 16L) }.take(4).toList())
    }
}
