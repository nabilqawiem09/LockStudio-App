package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NamedBatteryTest {
    @Test fun ownNameWinsThenDeviceThenGeneric() {
        assertEquals("My phone", NamedBatteryPolicy.shown("  My \n phone ", "Pixel", "Phone", false))
        assertEquals("Pixel", NamedBatteryPolicy.shown("   ", "Pixel", "Phone", false))
        assertEquals("Phone", NamedBatteryPolicy.shown(null, null, "Phone", false))
    }

    @Test fun hiddenPersonalContentHidesEveryName() {
        assertEquals("Phone", NamedBatteryPolicy.shown("My phone", "Pixel", "Phone", true))
    }

    @Test fun namesAreBounded() {
        assertEquals(NamedBatteryPolicy.MAX_NAME, NamedBatteryPolicy.clean("a".repeat(80)).length)
    }

    @Test fun onlyConnectedDevicesWithARealLevelCount() {
        assertTrue(NamedBatteryPolicy.usable(true, 0))
        assertTrue(NamedBatteryPolicy.usable(true, 100))
        assertFalse(NamedBatteryPolicy.usable(true, -1))
        assertFalse(NamedBatteryPolicy.usable(true, -100))
        assertFalse(NamedBatteryPolicy.usable(false, 80))
    }

    @Test fun eachDeviceKeepsItsOwnNameKey() {
        assertEquals("battery_name_00aa11bb22cc", NamedBatteryPolicy.nameKey("00:AA:11:BB:22:CC"))
        assertTrue(BackupFormat.setting(NamedBatteryPolicy.nameKey("00:AA:11:BB:22:CC")))
    }

    @Test fun oldBatteryWidgetsBecomeTheNewOneInTheSameSlot() {
        assertEquals(listOf("date", "battery_named", "alarm"), NamedBatteryPolicy.replaceOld(listOf("date", "battery", "alarm")))
        assertEquals(listOf("battery_named", "date"), NamedBatteryPolicy.replaceOld(listOf("battery", "date", "battery_bar", "battery_named")))
        assertEquals(listOf("weather"), NamedBatteryPolicy.replaceOld(listOf("weather")))
    }

    @Test fun ringsAreTheDefaultStyle() {
        assertEquals("rings", NamedBatteryPolicy.style(null))
        assertEquals("rings", NamedBatteryPolicy.style("unknown"))
        assertEquals("list", NamedBatteryPolicy.style("list"))
    }
}
