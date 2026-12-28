package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationStyleTest {
    private val policy = NotificationStylePolicy

    @Test
    fun unknownStylesFallBackToTheCards() {
        assertEquals(NotificationStyle.CLASSIC, NotificationStyle.parse(null))
        assertEquals(NotificationStyle.CLASSIC, NotificationStyle.parse("gone"))
        for (style in NotificationStyle.entries) assertEquals(style, NotificationStyle.parse(style.id))
    }

    @Test
    fun pillsShrinkToOneLineBeforeTheyDisappear() {
        assertEquals(2, policy.pillRows(policy.PILLS_DP, 3))
        assertEquals(1, policy.pillRows(policy.PILLS_DP - 1f, 3))
        assertEquals(1, policy.pillRows(300f, 1))
        assertEquals(0, policy.pillRows(policy.PILL_DP - 1f, 3))
        assertEquals(0, policy.pillRows(300f, 0))
        assertEquals(0, policy.pillRows(Float.NaN, 2))
    }

    @Test
    fun timelineAlwaysFitsAndNamesWhatIsLeftOut() {
        for (room in 0..400) for (cards in 0..8) {
            val plan = policy.timeline(room.toFloat(), cards)
            assertTrue(plan.heightDp <= room + .01f)
            assertTrue(plan.rows <= minOf(cards, 3))
            if (plan.rows > 0) {
                assertTrue(plan.rowDp in policy.LEAST_ROW_DP..policy.ROW_DP)
                assertEquals(cards > plan.rows, plan.footerDp > 0f)
            }
        }
        assertEquals(3, policy.timeline(200f, 3).rows)
        assertEquals(0, policy.timeline(Float.NaN, 3).rows)
    }

    @Test
    fun timelineKeepsFacesClearButNeverVanishes() {
        assertEquals(3, policy.timeline(300f, 300f, 7).rows)
        assertEquals(2, policy.timeline(300f, 140f, 7).rows)
        assertEquals(1, policy.timeline(300f, 0f, 7).rows)
        assertEquals(0, policy.timeline(60f, 0f, 7).rows)
    }

    @Test
    fun reservedHeightHoldsEveryRow() {
        for (cards in 1..6) {
            assertEquals(minOf(cards, 3), policy.timeline(policy.reserveDp(NotificationStyle.TIMELINE, cards)!!, cards).rows)
            assertEquals(if (cards > 1) 2 else 1, policy.pillRows(policy.reserveDp(NotificationStyle.PILLS, cards)!!, cards))
        }
        assertEquals(0f, policy.reserveDp(NotificationStyle.PILLS, 0)!!, 0f)
        for (style in listOf(NotificationStyle.CLASSIC, NotificationStyle.TINT)) {
            assertNull(policy.reserveDp(style, 3))
            assertEquals(NotificationStackPolicy.reserveDp(3, false), NotificationStackPolicy.reserveDp(3, false, style), 0f)
        }
        assertEquals(0f, NotificationStackPolicy.fullRowsExtraDp(3, false, NotificationStyle.TIMELINE), 0f)
    }

    @Test
    fun roomEndsBelowTheFaces() {
        assertEquals(300f, policy.room(500f, 0f, 800f), 0f)
        assertEquals(100f, policy.room(500f, 700f, 800f), 0f)
        assertEquals(0f, policy.room(500f, 900f, 800f), 0f)
    }

    @Test
    fun chipsLeaveSpaceForTheRest() {
        assertEquals(3, policy.chips(listOf(60f, 60f, 60f), 8f, 52f, 196f))
        assertEquals(2, policy.chips(listOf(60f, 60f, 60f), 8f, 52f, 195f))
        assertEquals(0, policy.chips(listOf(60f, 60f), 8f, 52f, 60f))
        assertEquals(0, policy.chips(emptyList(), 8f, 52f, 60f))
    }

    @Test
    fun iconColourIsItsMostCommonVividHue() {
        val red = 0xffe03020.toInt()
        val white = -1
        assertEquals(red, AppColours.strongest(IntArray(100) { if (it < 40) red else if (it < 55) 0xff2060e0.toInt() else white }))
        assertNull(AppColours.strongest(IntArray(100) { if (it < 5) red else 0xff101010.toInt() }))
        assertNull(AppColours.strongest(IntArray(100) { 0x00e03020 }))
        assertNull(AppColours.strongest(IntArray(0)))
    }

    @Test
    fun textStaysReadableOnEveryAppColour() {
        for (colour in listOf(0xff42e579, 0xffffe000, 0xffffffff, 0xff000000, 0xff40b9f6, 0xffff695c)) for (ink in listOf(-1, 0xff17171b.toInt()))
            assertTrue(PaletteColours.contrast(PaletteColours.readable(colour.toInt(), ink, 4.5f), ink) >= 4.5f)
    }
}
