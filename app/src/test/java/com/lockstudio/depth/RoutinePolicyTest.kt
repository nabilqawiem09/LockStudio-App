package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class RoutinePolicyTest {
    private fun id(n: Int) = "00000000-0000-4000-8000-0000000000%02d".format(n)
    private val modes = setOf(id(51), id(52))
    private val sleep = Routine(id(1), "Sleep", id(51), from = 23 * 60, to = 7 * 60)
    private val charge = Routine(id(2), "Charging", id(52), charging = Routine.CHARGING)

    @Test fun everythingSurvivesTheRoundTrip() {
        val full = sleep.copy(days = 31, charging = 2, batteryBelow = 20, saver = true, dnd = true, headphones = true, bluetooth = "AA:BB", bluetoothName = "Car", notices = 1, enabled = false)
        assertEquals(listOf(full, charge), RoutinePolicy.decode(RoutinePolicy.encode(listOf(full, charge))))
        assertTrue(RoutinePolicy.decode("{broken").isEmpty())
        assertTrue(RoutinePolicy.decode("""[{"id":"../x","name":"A"},{"id":"${id(1)}","name":"A","mode":"../x"}]""").isEmpty())
    }
    @Test fun aNightBelongsToTheDayItBegan() {
        val friday = sleep.copy(days = 1 shl 4)
        assertTrue(RoutinePolicy.inTime(friday, 4, 23 * 60 + 30))
        assertTrue(RoutinePolicy.inTime(friday, 5, 60))
        assertFalse(RoutinePolicy.inTime(friday, 4, 60))
        assertFalse(RoutinePolicy.inTime(friday, 5, 23 * 60 + 30))
        assertFalse(RoutinePolicy.inTime(friday, 5, 7 * 60))
        val sunday = sleep.copy(days = 1 shl 6)
        assertTrue(RoutinePolicy.inTime(sunday, 0, 60))
    }
    @Test fun allConditionsMustHold() {
        val r = charge.copy(headphones = true, bluetooth = "AA")
        assertFalse(RoutinePolicy.matches(r, RoutineContext(charging = true, headphones = true)))
        assertTrue(RoutinePolicy.matches(r, RoutineContext(charging = true, headphones = true, bluetooth = setOf("AA"))))
        assertFalse("A routine without conditions never runs", RoutinePolicy.matches(Routine(id(3), "Empty"), RoutineContext()))
    }
    @Test fun aBatteryLevelOnTheEdgeDoesNotFlicker() {
        val low = Routine(id(3), "Low", id(51), batteryBelow = 20)
        assertFalse(RoutinePolicy.matches(low, RoutineContext(battery = 21)))
        assertTrue(RoutinePolicy.matches(low, RoutineContext(battery = 22), running = true))
        assertFalse(RoutinePolicy.matches(low, RoutineContext(battery = 24), running = true))
    }
    @Test fun theFirstInTheListWinsAndDeletedModesAreSkipped() {
        val night = RoutineContext(minute = 60, charging = true)
        assertEquals(sleep, RoutinePolicy.winner(listOf(sleep, charge), night, modes, ""))
        assertEquals(charge, RoutinePolicy.winner(listOf(sleep, charge), night, setOf(id(52)), ""))
    }
    @Test fun aRoutineTurnsItsModeOnAndGoesBack() {
        val on = RoutinePolicy.decide(sleep, RoutineState(), id(52), modes)
        assertEquals(id(51), on.switchTo)
        val stay = RoutinePolicy.decide(sleep, on.state, id(51), modes)
        assertNull(stay.switchTo)
        val off = RoutinePolicy.decide(null, stay.state, id(51), modes)
        assertEquals(id(52), off.switchTo)
        assertEquals(RoutineState(), off.state)
    }
    @Test fun oneRoutineAfterAnotherStillGoesBackToTheFirstLook() {
        val first = RoutinePolicy.decide(charge, RoutineState(), "", modes)
        val second = RoutinePolicy.decide(sleep, first.state, id(52), modes)
        assertEquals(id(51), second.switchTo)
        assertEquals("", RoutinePolicy.decide(null, second.state, id(51), modes).switchTo)
    }
    @Test fun aChoiceMadeByHandStaysUntilTheRoutineEnds() {
        val on = RoutinePolicy.decide(sleep, RoutineState(), "", modes)
        val hand = RoutinePolicy.decide(sleep, on.state, id(52), modes)
        assertNull(hand.switchTo)
        assertEquals(sleep.id, hand.state.overruled)
        val end = RoutinePolicy.decide(null, hand.state, id(52), modes)
        assertNull(end.switchTo)
        assertEquals(id(51), RoutinePolicy.decide(sleep, end.state, id(52), modes).switchTo)
    }
    @Test fun aDeletedEarlierModeBecomesTheNormalLook() {
        val state = RoutineState(sleep.id, id(52), id(51))
        assertEquals("", RoutinePolicy.decide(null, state, id(51), setOf(id(51))).switchTo)
    }
    @Test fun theNextChangeIsFound() {
        assertEquals(60, RoutinePolicy.nextChange(listOf(sleep), 0, 22 * 60))
        assertEquals(480, RoutinePolicy.nextChange(listOf(sleep), 0, 23 * 60))
        assertNull(RoutinePolicy.nextChange(listOf(charge), 0, 0))
        assertEquals(1440, RoutinePolicy.nextChange(listOf(charge.copy(days = 1)), 6, 0))
    }
    @Test fun conflictsAreOnlyRealOnes() {
        assertTrue(RoutinePolicy.conflict(sleep, charge))
        assertFalse(RoutinePolicy.conflict(sleep, charge.copy(mode = sleep.mode)))
        assertFalse(RoutinePolicy.conflict(charge, sleep.copy(charging = Routine.ON_BATTERY)))
        assertFalse(RoutinePolicy.conflict(sleep, Routine(id(4), "Day", id(52), from = 9 * 60, to = 17 * 60)))
    }
}
