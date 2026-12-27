package com.lockstudio.depth

import com.lockstudio.depth.LockGuardPolicy.Incident
import com.lockstudio.depth.LockGuardPolicy.Look.*
import com.lockstudio.depth.LockGuardPolicy.Reason.*
import org.junit.Assert.*
import org.junit.Test

class LockGuardPolicyTest {
    private fun look(on: Boolean = true, awake: Boolean = true, locked: Boolean = true, expected: Boolean = true,
                     yielded: Boolean = false, shown: Boolean = false) =
        LockGuardPolicy.look(on, awake, locked, expected, yielded, shown)

    @Test fun aLockedPhoneWithoutItIsLost() {
        assertEquals(LOST, look())
        assertEquals(SHOWN, look(shown = true))
    }
    @Test fun neverReopensAgainstTheUser() {
        for (it in listOf(look(on = false), look(awake = false), look(locked = false), look(expected = false), look(yielded = true)))
            assertEquals(NOT_NEEDED, it)
    }
    @Test fun namesTheFirstBrokenPart() {
        assertEquals(SERVICE_OFF, LockGuardPolicy.reason(false, false, false, false))
        assertEquals(SERVICE_STOPPED, LockGuardPolicy.reason(true, false, false, false))
        assertEquals(STUCK, LockGuardPolicy.reason(true, true, true, true))
        assertEquals(CLOSED, LockGuardPolicy.reason(true, true, false, false, true))
        assertEquals(NO_PICTURE, LockGuardPolicy.reason(true, true, false, false))
        assertEquals(NOT_OPENED, LockGuardPolicy.reason(true, true, true, false))
    }
    @Test fun aQuickUnlockIsNotAMiss() {
        assertFalse(LockGuardPolicy.missed(true, true, false, false, 900L))
        assertTrue(LockGuardPolicy.missed(true, true, false, false, 4000L))
        assertFalse(LockGuardPolicy.missed(true, true, false, true, 4000L))
        assertFalse(LockGuardPolicy.missed(true, false, false, false, 4000L))
        assertFalse(LockGuardPolicy.missed(true, true, true, false, 4000L))
    }
    @Test fun keepsTheNewestIncidentsAndSkipsBadData() {
        val all = List(25) { Incident(it.toLong(), STUCK, it % 2 == 0) }
        assertEquals(all.takeLast(LockGuardPolicy.KEPT), LockGuardPolicy.read(LockGuardPolicy.write(all)))
        assertEquals(listOf(Incident(4L, NOT_OPENED, true)), LockGuardPolicy.read("x:STUCK:1,3:GONE:1,,4:NOT_OPENED:1"))
    }
}
