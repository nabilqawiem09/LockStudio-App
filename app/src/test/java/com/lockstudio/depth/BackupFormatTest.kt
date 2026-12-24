package com.lockstudio.depth

import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class BackupFormatTest {
    @Test fun everySettingTypeSurvivesTheRoundTrip() {
        val all = mapOf("a" to "teks", "b" to true, "c" to 7, "d" to Long.MAX_VALUE, "e" to 1.25f, "f" to setOf("x", "y"))
        assertEquals(all, BackupFormat.decode(JSONArray(BackupFormat.encode(all).toString())))
    }
    @Test fun stateOfThisPhoneStaysOut() {
        val all = mapOf("bank_shield_paused_by_us" to true, "access_guard_known" to true, "size" to 100)
        assertEquals(setOf("size"), BackupFormat.decode(BackupFormat.encode(all)).keys)
        val sneaky = JSONArray("""[{"k":"access_guard_known","t":"b","v":true}]""")
        assertTrue(BackupFormat.decode(sneaky).isEmpty())
    }
    @Test fun onlyKnownFilesAreAccepted() {
        val id = "00000000-0000-4000-8000-000000000001"
        for (name in listOf("active/background.png", "wallpaper_profiles/$id/profile.json", "master_clock.gif",
            "widget_image_photo.jpg")) assertTrue(name, BackupFormat.file(name))
        for (name in listOf("../shared_prefs/x.xml", "active/../x.png", "wallpaper_profiles/$id/../../x", "/etc/x",
            "lock_diary.txt", "active/other.png", "wallpaper_profiles/x/profile.json")) assertFalse(name, BackupFormat.file(name))
    }
    @Test fun marksOfTheWallpaperFollowItsNewRevision() {
        val out = BackupFormat.revise(mapOf("revision" to 5L, "scenic_depth_revision" to 5L, "cinematic_revision" to 3L), 90L)
        assertEquals(mapOf("revision" to 90L, "scenic_depth_revision" to 90L, "cinematic_revision" to 3L), out)
    }
}
