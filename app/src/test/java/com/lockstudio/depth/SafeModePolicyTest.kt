package com.lockstudio.depth

import com.lockstudio.depth.SafeModePolicy.State
import org.junit.Assert.*
import org.junit.Test

class SafeModePolicyTest {
    private val start = 1_000_000_000L
    private val minute = 60_000L
    private val hour = 60 * minute
    private fun after(vararg times: Long, from: State = State(version = 1L)) =
        times.fold(from) { state, at -> SafeModePolicy.crashed(state, at, 1L) }

    @Test fun oneCrashChangesNothing() = assertEquals(SafeModePolicy.OFF, after(start).level)

    @Test fun twoCrashesCloseTogetherRestTheEffects() {
        assertEquals(SafeModePolicy.LIGHT, after(start, start + minute).level)
        assertEquals(SafeModePolicy.OFF, after(start, start + 11 * minute).level)
    }
    @Test fun slowlyRepeatedCrashesCountToo() {
        assertEquals(SafeModePolicy.OFF, after(start, start + hour, start + 2 * hour).level)
        assertEquals(SafeModePolicy.LIGHT, after(start, start + hour, start + 2 * hour, start + 3 * hour).level)
        assertEquals(SafeModePolicy.OFF, after(start, start + 20 * hour, start + 40 * hour, start + 60 * hour).level)
    }
    @Test fun furtherCrashesLeaveOnlyThePlainClock() {
        val light = after(start, start + 1)
        assertEquals(SafeModePolicy.LIGHT, after(start + minute, from = light).level)
        val plain = after(start + minute, start + 2 * minute, from = light)
        assertEquals(SafeModePolicy.PLAIN, plain.level)
        assertEquals(SafeModePolicy.PLAIN, after(start + 3 * minute, start + 4 * minute, from = plain).level)
    }
    @Test fun aQuietDayGivesOneLevelBack() {
        val plain = State(SafeModePolicy.PLAIN, start, 1L)
        assertEquals(SafeModePolicy.PLAIN, SafeModePolicy.current(plain, start + 23 * hour, 1L).level)
        val light = SafeModePolicy.current(plain, start + 24 * hour, 1L)
        assertEquals(SafeModePolicy.LIGHT, light.level)
        assertEquals(SafeModePolicy.LIGHT, SafeModePolicy.current(light, start + 25 * hour, 1L).level)
        assertEquals(SafeModePolicy.OFF, SafeModePolicy.current(light, start + 48 * hour, 1L).level)
    }
    @Test fun aCrashRestartsTheQuietDay() {
        val light = after(start + 20 * hour, from = State(SafeModePolicy.LIGHT, start, 1L))
        assertEquals(SafeModePolicy.LIGHT, SafeModePolicy.current(light, start + 30 * hour, 1L).level)
    }
    @Test fun anUpdateStartsAfresh() {
        assertEquals(SafeModePolicy.OFF, SafeModePolicy.current(State(SafeModePolicy.PLAIN, start, 1L), start + 1, 2L).level)
    }
    @Test fun aClockMovedBackDoesNotHoldIt() {
        assertEquals(SafeModePolicy.OFF, SafeModePolicy.current(State(SafeModePolicy.LIGHT, start, 1L), start - 5 * hour, 1L).level)
    }
    @Test fun savedTimesSurviveBadData() {
        assertEquals(listOf(5L, 7L), SafeModePolicy.read("5,x,,7"))
        assertEquals(emptyList<Long>(), SafeModePolicy.read(null))
        assertEquals(listOf(5L, 7L), SafeModePolicy.read(SafeModePolicy.write(listOf(5L, 7L))))
    }
}
