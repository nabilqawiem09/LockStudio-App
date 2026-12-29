package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class SettingsHubTest {
    @Test fun thereAreEightCategories() = assertEquals(8, SettingsCategory.entries.size)
    @Test fun recentKeepsTheNewestWithoutDoubles() {
        var ids = emptyList<String>()
        for (id in listOf("a", "b", "a", "c", "d", "e", "f", "g")) ids = SettingsMemory.used(ids, id)
        assertEquals(listOf("g", "f", "e", "d", "c", "a"), ids)
    }
    @Test fun favouritesToggleAndSurviveSaving() {
        val ids = SettingsMemory.toggled(SettingsMemory.toggled(emptyList(), "k:a"), "t:2:Kelajuan ombak")
        assertEquals(ids, SettingsMemory.read(SettingsMemory.write(ids)))
        assertEquals(listOf("k:a"), SettingsMemory.toggled(ids, "t:2:Kelajuan ombak"))
        assertTrue(SettingsMemory.read(null).isEmpty())
    }
    @Test fun focusModesBelongToAutomation() {
        assertEquals(SettingsCategory.AUTOMATION, SettingsCategory.of("focus_modes", SettingsCategory.WALLPAPER))
        assertEquals(SettingsCategory.DEPTH, SettingsCategory.of(null, SettingsCategory.DEPTH))
    }
    @Test fun oldClockNamesAreNotDamage() {
        assertTrue(ConfigCheck.damaged(mapOf("clock_style" to "SAMSUNG_STACK")).isEmpty())
        assertEquals(MultiStyleDepthClockView.ClockStyle.SAM_02, MultiStyleDepthClockView.named("SAMSUNG_STACK"))
        assertNull(MultiStyleDepthClockView.named("NOPE"))
    }
}
