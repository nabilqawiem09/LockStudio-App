package com.lockstudio.depth

import com.lockstudio.depth.BankShieldPolicy.Act.*
import org.junit.Assert.*
import org.junit.Test

class StabilityPolicyTest {
    @Test fun lockingInsideABankAppBringsTheLockScreenBack() {
        assertEquals(RESUME, BankShieldPolicy.act(true, true, false, true, 100L))
        assertEquals(RESUME, BankShieldPolicy.act(null, true, false, true, 100L))
        assertEquals(NONE, BankShieldPolicy.act(true, true, true, false, 100L))
    }
    @Test fun aBankInFrontPausesUntilItIsLeft() {
        assertEquals(PAUSE, BankShieldPolicy.act(true, false, true, false, 0L))
        assertEquals(NONE, BankShieldPolicy.act(true, false, false, true, 60_000L))
        assertEquals(RESUME, BankShieldPolicy.act(false, false, false, true, 60_000L))
        assertEquals(CLEAR, BankShieldPolicy.act(false, false, true, true, 60_000L))
    }
    @Test fun aLateReportOfTheOpenedBankDoesNotEndThePause() {
        assertEquals(NONE, BankShieldPolicy.act(false, false, false, true, 300L))
        assertEquals(NONE, BankShieldPolicy.act(null, false, false, true, 60_000L))
    }
    @Test fun theUsersOwnChoiceIsNeverReversed() {
        assertEquals(NONE, BankShieldPolicy.act(false, false, false, false, 60_000L))
        assertEquals(NONE, BankShieldPolicy.act(false, true, false, false, 60_000L))
    }
    @Test fun aDialogOrTheLockScreenIsNotLeavingTheBank() {
        assertTrue(BankShieldPolicy.isAbove("com.google.android.permissioncontroller", null))
        assertTrue(BankShieldPolicy.isAbove("com.lockstudio.depth", NativeLockActivity::class.java.name))
        assertTrue(BankShieldPolicy.isAbove("com.lockstudio.depth", KeyguardUnlockActivity::class.java.name))
        assertFalse(BankShieldPolicy.isAbove("com.lockstudio.depth", MainActivity::class.java.name))
        assertFalse(BankShieldPolicy.isAbove("com.example.bank", "com.example.bank.Main"))
        assertFalse(BankShieldPolicy.isAbove(null, null))
    }
    @Test fun idleChecksAreSlow() {
        assertEquals(BankShieldPolicy.IDLE_MS, BankShieldPolicy.nextCheck(false, 60_000L))
        assertEquals(BankShieldPolicy.FAST_MS, BankShieldPolicy.nextCheck(true, 60_000L))
        assertEquals(BankShieldPolicy.FAST_MS, BankShieldPolicy.nextCheck(false, 1000L))
    }

    private fun guard(enabled: Boolean = true, granted: Boolean = true, lockOn: Boolean = true, known: Boolean = true,
                      userOff: Boolean = false, paused: Boolean = false, on: Boolean = false,
                      connected: Boolean = false, attempts: Int = 0) =
        AccessGuardPolicy.act(enabled, granted, lockOn, known, userOff, paused, on, connected, attempts)

    @Test fun guardRestoresAServiceThatWentOff() {
        assertEquals(AccessGuardPolicy.Act.RESTORE, guard())
        assertEquals(AccessGuardPolicy.Act.REBIND, guard(on = true))
        assertEquals(AccessGuardPolicy.Act.NONE, guard(on = true, connected = true))
    }
    @Test fun guardStandsBackWhenItMust() {
        for (act in listOf(guard(enabled = false), guard(granted = false), guard(lockOn = false), guard(known = false),
            guard(userOff = true), guard(paused = true), guard(attempts = 3))) assertEquals(AccessGuardPolicy.Act.NONE, act)
    }
    @Test fun onlySettingsCountsAsTheUserSwitchingItOff() {
        assertTrue(AccessGuardPolicy.switchedOffByUser(false, "com.android.settings", "com.android.settings"))
        assertFalse(AccessGuardPolicy.switchedOffByUser(true, "com.android.settings", "com.android.settings"))
        assertFalse(AccessGuardPolicy.switchedOffByUser(false, "com.example.home", "com.android.settings"))
    }
    @Test fun attemptsExpireAndSurviveBadData() {
        val now = 10_000_000L
        assertEquals(listOf(now - 5L), AccessGuardPolicy.recent("x,,${now - 5L},${now - 4_000_000L},${now + 50L}", now))
    }
    @Test fun crashNotesLeaveOutMessages() {
        val lines = DiaryFormat.crash(IllegalStateException("private words", RuntimeException("more private words")))
        assertTrue(lines[0].contains("IllegalStateException"))
        assertTrue(lines.any { it.contains("caused by java.lang.RuntimeException") })
        assertFalse(lines.any { it.contains("private words") })
    }
    @Test fun aFreezeKeepsTheMainThreadAndOurOwn() {
        val trace = """
            |----- pid 1 -----
            |"Signal Catcher" daemon prio=10 tid=6 Runnable
            |  at other.Code.run(Code.java:1)
            |
            |"main" prio=5 tid=1 Blocked
            |  | group="main"
            |  at com.lockstudio.depth.Draw.now(Draw.kt:5)
            |  - waiting to lock <0x1> held by thread 9
            |
            |"Thread-2" prio=5 tid=9 Native
            |  at com.lockstudio.depth.Load.now(Load.kt:7)
            |""".trimMargin()
        assertEquals(listOf("FROZEN", "\"main\"", "  at com.lockstudio.depth.Draw.now(Draw.kt:5)",
            "  - waiting to lock <0x1> held by thread 9", "\"Thread-2\"", "  at com.lockstudio.depth.Load.now(Load.kt:7)"),
            DiaryFormat.freeze(trace.lineSequence()))
    }
    @Test fun diaryStaysSmall() {
        assertEquals(300, DiaryFormat.trim(List(401) { "$it" }).size)
        assertEquals("400", DiaryFormat.trim(List(401) { "$it" }).last())
        assertFalse(DiaryFormat.line("t", "a\nb").contains('\n'))
    }
}
