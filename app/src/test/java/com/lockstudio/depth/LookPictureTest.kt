package com.lockstudio.depth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [BARU] */
class LookPictureTest {
    @Test fun `the picture for the launcher hides personal words, and only there`() {
        val picture = KeptPrefs(mapOf("picture_for_launcher" to true))
        for (id in listOf("calendar", "reminder", "stack")) { assertTrue(id, LookPicture.hides(picture, id)); assertFalse(id, LookPicture.hides(KeptPrefs(emptyMap()), id)) }
        for (id in listOf("battery", "date", "alarm", "photo")) assertFalse(id, LookPicture.hides(picture, id))
    }
}
