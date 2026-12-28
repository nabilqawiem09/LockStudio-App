package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class FocusModesTest {
    private fun id(n: Int) = "00000000-0000-4000-8000-00000000000$n"
    private val work = FocusMode(id(1), "Kerja")
    private val sleep = FocusMode(id(2), "Tidur \"malam\"")

    @Test fun modesSurviveTheRoundTrip() =
        assertEquals(listOf(work, sleep), FocusModePolicy.decode(FocusModePolicy.encode(listOf(work, sleep))))
    @Test fun damagedListsLoseOnlyWhatIsDamaged() {
        assertTrue(FocusModePolicy.decode(null).isEmpty())
        assertTrue(FocusModePolicy.decode("{broken").isEmpty())
        val mixed = """[{"id":"../x","name":"A"},{"id":"${id(1)}","name":"Kerja"},{"id":"${id(1)}","name":"Again"},{"id":"${id(3)}","name":" "},7]"""
        assertEquals(listOf(work), FocusModePolicy.decode(mixed))
    }
    @Test fun namesAreTidied() {
        assertEquals("Kerja malam", FocusModePolicy.name("  Kerja \n malam "))
        assertEquals(FocusModePolicy.NAME_LENGTH, FocusModePolicy.name("a".repeat(90)).length)
    }
    @Test fun theLockScreenButtonGoesThroughAllModesAndBack() {
        val modes = listOf(work, sleep)
        assertEquals(work, FocusModePolicy.next(modes, null))
        assertEquals(sleep, FocusModePolicy.next(modes, work))
        assertNull(FocusModePolicy.next(modes, sleep))
    }
    @Test fun theBackupCarriesThem() {
        assertTrue(BackupFormat.file("focus_modes/${id(1)}/background.png"))
        assertTrue(BackupFormat.file("focus_modes/${id(1)}/profile.json"))
        assertFalse(BackupFormat.file("focus_modes/${id(1)}.part/profile.json"))
        assertTrue(BackupFormat.setting("focus_modes") && BackupFormat.setting("focus_mode_active"))
    }
    @Test fun theButtonWorksWithoutUnlocking() {
        assertTrue(LockShortcutPolicy.local("focus") && LockShortcutPolicy.local("torch"))
        assertFalse(LockShortcutPolicy.local("camera"))
    }
}
