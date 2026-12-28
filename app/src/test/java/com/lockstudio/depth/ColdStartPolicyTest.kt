package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ColdStartPolicyTest {
    @Test fun everyPartComesInItsOwnFrame() {
        val seen = generateSequence(ColdStartPolicy.PICTURE) { ColdStartPolicy.next(it, true, 0L).takeIf { next -> next != it } }.toList()
        assertEquals(listOf(ColdStartPolicy.PICTURE, ColdStartPolicy.CLOCK, ColdStartPolicy.BUTTONS, ColdStartPolicy.WIDGETS,
            ColdStartPolicy.CARDS, ColdStartPolicy.ALL), seen)
    }

    @Test fun onlyThePictureWaitsAndNotForever() {
        assertEquals(ColdStartPolicy.PICTURE, ColdStartPolicy.next(ColdStartPolicy.PICTURE, false, 100L))
        assertEquals(ColdStartPolicy.CLOCK, ColdStartPolicy.next(ColdStartPolicy.PICTURE, false, ColdStartPolicy.PATIENCE_MS))
        for (step in ColdStartPolicy.CLOCK until ColdStartPolicy.ALL) assertTrue(ColdStartPolicy.next(step, false, 0L) == step + 1)
    }
}
