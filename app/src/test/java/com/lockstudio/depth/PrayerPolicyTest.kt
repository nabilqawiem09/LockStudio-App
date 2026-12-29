package com.lockstudio.depth

import java.time.LocalDate
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PrayerPolicyTest {
    private fun day(date: String, fajr: String = "06:05:00") = """{"hijri":"1448-07-20","date":"$date","day":"Wednesday","imsak":"05:55:00","fajr":"$fajr","syuruk":"07:17:00","dhuha":"07:42:00","dhuhr":"13:18:00","asr":"16:41:00","maghrib":"19:16:00","isha":"20:30:00"}"""
    private val times = listOf(355, 365, 437, 798, 1001, 1156, 1230)

    @Test fun readsMalayMonthsAndSkipsBrokenDays() {
        val json = JSONObject("""{"prayerTime":[${day("30-Dis-2026")},${day("31-Ogos-2026")},${day("01-Mac-2027")},${day("02-Mei-2027", "05:00:00")},{"date":"03-Mei-2027"},${day("??")}]}""")
        val days = PrayerPolicy.parse(json)
        assertEquals(setOf(LocalDate.of(2026, 12, 30), LocalDate.of(2026, 8, 31), LocalDate.of(2027, 3, 1)), days.keys)
        assertEquals(times, days[LocalDate.of(2026, 12, 30)]!!.minutes)
        assertTrue("An answer without records gives nothing", PrayerPolicy.parse(JSONObject("""{"prayerTime":{"data":["No data"]}}""")).isEmpty())
    }
    @Test fun readsTheBearing() {
        assertEquals(292.521f, PrayerPolicy.bearing("292&#176; 31&#8242; 16&#8243;")!!, .001f)
        assertNull(PrayerPolicy.bearing(""))
        assertNull(PrayerPolicy.bearing("400&#176; 1&#8242; 1&#8243;"))
    }
    @Test fun theNextPrayerGoesOnAfterMidnight() {
        assertEquals(3 to 78, PrayerPolicy.next(times, times, 720))
        assertEquals("Syuruk is not a prayer", 3 to 398, PrayerPolicy.next(times, times, 400))
        assertEquals(1 to 205 + 365 - 5, PrayerPolicy.next(times, times, 1240))
        assertNull(PrayerPolicy.next(times, null, 1240))
        assertEquals(4, PrayerPolicy.begun(times, 1005, 10))
        assertNull(PrayerPolicy.begun(times, 1015, 10))
    }
    @Test fun namesTheHijriDate() {
        assertEquals(Triple(20, "Rejab", 1448), PrayerPolicy.hijri("1448-07-20"))
        assertNull(PrayerPolicy.hijri("1448-13-20"))
    }
    @Test fun findsTheZoneOrAdmitsItDoesNotKnow() {
        assertEquals(60, PrayerZones.all.size)
        assertTrue(PrayerZones.groups().all { it.second.isNotEmpty() })
        assertEquals("SGR01", PrayerZones.match("Selangor", listOf("Shah Alam", "Petaling"))?.code)
        assertEquals("SGR03", PrayerZones.match("Selangor", listOf("", "Klang"))?.code)
        assertEquals("WLY01", PrayerZones.match("Wilayah Persekutuan Kuala Lumpur", emptyList())?.code)
        assertEquals("PNG01", PrayerZones.match("Penang", listOf("George Town"))?.code)
        assertEquals("SWK08", PrayerZones.match("Sarawak", listOf("Kuching"))?.code)
        assertNull(PrayerZones.match("Johor", listOf("Unknown")))
        assertNull(PrayerZones.match("Singapore", listOf("Klang")))
    }
    @Test fun turnsTheShortWay() {
        assertEquals(20f, QiblaPolicy.turn(350f, 10f), .01f)
        assertEquals(-20f, QiblaPolicy.turn(10f, 350f), .01f)
        assertEquals(355f, QiblaPolicy.smooth(350f, 10f), .01f)
    }
    @Test fun addsUpTheScreen() {
        assertEquals(0L, ScreenTimePolicy.total(emptyList(), 0, 100))
        assertEquals(10L + 20 + 10, ScreenTimePolicy.total(listOf(10L to false, 30L to true, 40L to true, 50L to false, 90L to true), 0, 100))
        assertEquals("1j 5m", ScreenTimePolicy.text(65, true))
    }
}
