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

    @Test fun knowsADeviceByItsNameFirst() {
        fun kind(name: String, deviceClass: Int = 0x418) = NamedBatteryPolicy.kind(deviceClass, name)
        for (name in listOf("Galaxy Buds2 Pro", "AirPods Pro", "Nothing Ear (2)", "FreeBuds 5", "WF-1000XM5", "Mi AirDots")) assertEquals(name, BatteryKind.BUDS, kind(name, 0))
        for (name in listOf("WH-1000XM5", "AirPods Max", "JBL Headphones")) assertEquals(name, BatteryKind.HEADPHONES, kind(name))
        for (name in listOf("Galaxy Watch7", "Mi Smart Band 9", "Galaxy Fit3")) assertEquals(name, BatteryKind.WATCH, kind(name, 0))
        assertEquals(BatteryKind.BLUETOOTH, kind("Heart Gear", 0))
    }

    @Test fun anUntellingNameFallsBackToTheBluetoothClass() {
        val kinds = mapOf(0x404 to BatteryKind.BUDS, 0x418 to BatteryKind.BUDS, 0x414 to BatteryKind.SPEAKER, 0x420 to BatteryKind.CAR,
            0x508 to BatteryKind.GAMEPAD, 0x540 to BatteryKind.KEYBOARD, 0x580 to BatteryKind.MOUSE, 0x10c to BatteryKind.COMPUTER,
            0x20c to BatteryKind.PHONE, 0x704 to BatteryKind.WATCH, 0x1f00 to BatteryKind.BLUETOOTH, 0 to BatteryKind.BLUETOOTH)
        for ((number, kind) in kinds) assertEquals(kind, NamedBatteryPolicy.kind(number, "X1"))
    }
}
