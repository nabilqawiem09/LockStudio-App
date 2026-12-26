package com.lockstudio.depth

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

class SoundVolumeTest {
    private fun prefs(values: Map<String, Int>) = Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader, arrayOf(SharedPreferences::class.java)
    ) { _, method, args ->
        check(method.name == "getInt")
        values[args[0]] ?: args[1]
    } as SharedPreferences

    @Test fun theOldSharedVolumeIsTheStartingPoint() {
        val p = prefs(mapOf("sound_volume" to 57))
        for (event in listOf("unlock", "lock", "swipe", "charge", "wireless", "notification", "message_receive", "message_send"))
            assertEquals(57, SoundVolume.of(p, event))
        assertEquals(60, SoundVolume.of(prefs(emptyMap()), "lock"))
    }
    @Test fun movingOneSoundLeavesTheOthers() {
        val p = prefs(mapOf("sound_volume" to 57, SoundVolume.key("charge") to 10, SoundVolume.key("message_receive") to 0))
        assertEquals(10, SoundVolume.of(p, "charge"))
        assertEquals(57, SoundVolume.of(p, "wireless"))
        assertEquals(0, SoundVolume.of(p, "message_receive"))
        assertEquals(57, SoundVolume.of(p, "notification"))
    }
    @Test fun aRestoredValueStaysInRange() {
        assertEquals(100, SoundVolume.of(prefs(mapOf(SoundVolume.key("lock") to 900)), "lock"))
    }
}
