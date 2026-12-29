package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class DiagnosticsTest {
    @Test fun oldPerformanceSwitchBecomesAProfile() {
        assertEquals(PerformanceProfile.ADAPTIVE, PerformanceProfile.parse(null, true))
        assertEquals(PerformanceProfile.QUALITY, PerformanceProfile.parse(null, false))
        assertEquals(PerformanceProfile.SAVER, PerformanceProfile.parse("saver", true))
        assertEquals(PerformanceProfile.ADAPTIVE, PerformanceProfile.parse("other", true))
    }
    @Test fun profilesRestAsPromised() {
        assertFalse(PerformanceProfile.ADAPTIVE.rests(false, 1)); assertTrue(PerformanceProfile.ADAPTIVE.rests(false, 2)); assertTrue(PerformanceProfile.ADAPTIVE.rests(true, 0))
        assertFalse(PerformanceProfile.QUALITY.rests(true, 2)); assertTrue(PerformanceProfile.QUALITY.rests(false, 3))
        assertTrue(PerformanceProfile.SAVER.rests(false, 0))
        assertEquals(33L, PerformanceProfile.ADAPTIVE.pause(true)); assertEquals(0L, PerformanceProfile.ADAPTIVE.pause(false)); assertEquals(0L, PerformanceProfile.QUALITY.pause(true))
    }
    @Test fun frameWindowKeepsTheNewestFrames() {
        val w = FrameWindow(4)
        assertNull(w.summary())
        for (ms in listOf(100.0, 5.0, 6.0, 7.0, 20.0)) w.add(ms, 16.0)
        w.add(Double.NaN, 16.0)
        val s = w.summary()!!
        assertEquals(4, s.frames); assertEquals(20.0, s.worst, .001); assertEquals(1, s.late); assertEquals(25.0, s.latePercent, .001); assertEquals(9.5, s.average, .001)
    }
    @Test fun damagedSettingsAreFound() {
        val good = mapOf("clock_style" to "SAM_03", "depth_mode" to "AQUATIC", "size" to 100, "master_layers" to "[]", "unknown" to 5)
        assertTrue(ConfigCheck.damaged(good).isEmpty())
        assertEquals(listOf("clock_style", "depth", "master_digits", "master_layers", "size"),
            ConfigCheck.damaged(mapOf("clock_style" to "NOPE", "depth" to "yes", "size" to 900, "master_layers" to "[{]", "master_digits" to "x")))
    }
    @Test fun everySettingBelongsToOnePart() {
        val want = mapOf("focus_modes" to BackupPart.AUTOMATION, "routines_enabled" to BackupPart.AUTOMATION, "revision" to BackupPart.WALLPAPER, "scenic_depth_points" to BackupPart.WALLPAPER,
            "clock_style" to BackupPart.CLOCK, DigitLooks.KEY to BackupPart.CLOCK, "notification_style" to BackupPart.NOTIFICATIONS, "notify_people" to BackupPart.NOTIFICATIONS,
            "smart_widget_order" to BackupPart.WIDGETS, "now_bar" to BackupPart.WIDGETS, "prayer_zone" to BackupPart.WIDGETS, "bank_shield_packages" to BackupPart.SYSTEM, "sound_volume" to BackupPart.SYSTEM)
        for ((key, part) in want) assertEquals(key, part, BackupPart.of(key))
        assertEquals(BackupPart.AUTOMATION, BackupPart.ofFile("focus_modes/x/profile.json")); assertEquals(BackupPart.WALLPAPER, BackupPart.ofFile("active/background.png"))
        assertEquals(BackupPart.WIDGETS, BackupPart.ofFile("widget_image_photo.jpg")); assertEquals(BackupPart.CLOCK, BackupPart.ofFile("master_clock.gif"))
    }
    @Test fun resetKeepsWhatThePhoneNeeds() {
        for (key in listOf("overlay_enabled", "native_engine", "bank_shield_packages", "access_guard_enabled", "revision", "focus_modes", "routines")) assertFalse(key, SettingsSnapshot.resets(key))
        for (key in listOf("clock_style", "smart_widget_order", "notification_style", "sound_volume")) assertTrue(key, SettingsSnapshot.resets(key))
    }
}
