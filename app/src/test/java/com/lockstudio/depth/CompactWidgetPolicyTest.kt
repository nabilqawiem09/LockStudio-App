package com.lockstudio.depth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// [BARU] Mixed capsule and small widgets preserve order and remain reachable.
class CompactWidgetPolicyTest {
    @Test fun mixedCapsulesAndCompactWidgets() {
        val ids=listOf("battery","photo","calendar","weather","alarm")
        val rows=CompactWidgetPolicy.pack(ids,4){if(it in setOf("photo","calendar"))2 else 1}
        assertEquals(listOf(listOf("battery","photo"),listOf("calendar","weather","alarm")),rows)
        assertEquals(ids,rows.flatten())
    }
    @Test fun narrowScreenDoesNotLoseCalendar() {
        val ids=listOf("photo","calendar","battery")
        assertEquals(ids.map{listOf(it)},CompactWidgetPolicy.pack(ids,1){2})
    }
    @Test fun calendarAndBatteryFitWhenBothUseWideShapes(){
        val ids=listOf("calendar","battery")
        assertEquals(listOf(ids),CompactWidgetPolicy.adaptivePack(ids,3){2})
        assertEquals(listOf(ids),CompactWidgetPolicy.adaptivePack(ids,2){2})
    }
    @Test fun adaptiveRowsPreserveOrderAndNeverLoseWidgets(){
        val ids=listOf("calendar","battery","weather","photo","alarm","date")
        val rows=CompactWidgetPolicy.adaptivePack(ids,3){if(it in setOf("calendar","photo","date"))2 else 1}
        assertEquals(ids,rows.flatten())
        assertEquals(true,rows.all{it.size<=3})
        assertEquals(136f,CompactWidgetPolicy.rowBudgetDp(5),0f)
    }
    @Test fun emptySelectionHasNoRows() {
        assertEquals(emptyList<List<String>>(),CompactWidgetPolicy.pack(emptyList<String>(),4){1})
    }
    @Test fun fourSlotsRejectFifthAndPreserveCalendarOnMigration(){
        val old=listOf("battery","date","alarm","music","calendar","weather")
        assertEquals(listOf("battery","date","alarm","calendar"),CompactWidgetPolicy.cap(old))
        val selected=CompactWidgetPolicy.cap(old)
        assertEquals(selected,CompactWidgetPolicy.change(selected,"weather",true))
        val freed=CompactWidgetPolicy.change(selected,"date",false)
        assertEquals(listOf("battery","alarm","calendar","weather"),CompactWidgetPolicy.change(freed,"weather",true))
    }
    @Test fun wideAndMixedWidgetsAlwaysAppearWithinTwoRows(){
        val ids=listOf("calendar","battery","music","focus")
        for(cols in 2..5)for(mask in 0..15){
            val rows=CompactWidgetPolicy.visibleRows(ids,cols){if(mask and (1 shl ids.indexOf(it))!=0)2 else 1}
            assertEquals(ids,rows.flatten())
            assertEquals(true,rows.size<=2)
        }
        assertEquals(listOf(listOf("calendar","battery")),CompactWidgetPolicy.visibleRows(ids.take(2),2){2})
    }

    // [BARU] A vertical photo capsule keeps every other card beside it, in at most two rows.
    @Test fun verticalCapsuleKeepsOthersBesideIt(){
        val weight={id:String->if(id=="calendar")2 else 1}
        assertTrue(CompactWidgetPolicy.rowsBesideTall(emptyList(),4,weight).isEmpty())
        assertEquals(listOf(listOf("battery","calendar")),CompactWidgetPolicy.rowsBesideTall(listOf("battery","calendar"),4,weight))
        val rows=CompactWidgetPolicy.rowsBesideTall(listOf("battery","calendar","weather"),4,weight)
        assertEquals(listOf("battery","calendar","weather"),rows.flatten())
        assertTrue(rows.size<=CompactWidgetPolicy.TALL_ROWS)
    }
    @Test fun verticalCapsuleReservesTwoRows(){
        assertEquals(136f,CompactWidgetPolicy.rowBudgetDp(CompactWidgetPolicy.spaceCount(1,true)),0f)
        assertEquals(84f,CompactWidgetPolicy.rowBudgetDp(CompactWidgetPolicy.spaceCount(1,false)),0f)
        assertEquals(4,CompactWidgetPolicy.spaceCount(4,true))
    }
}
