package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class WidgetPlacementPolicyTest {
    private val d=3f
    private val h=2992f

    @Test fun unknownOrMissingChoiceKeepsTheOldPlace(){
        assertEquals(WidgetPlace.AUTO,WidgetPlace.parse(null))
        assertEquals(WidgetPlace.AUTO,WidgetPlace.parse("left"))
        for(place in WidgetPlace.entries)assertEquals(place,WidgetPlace.parse(place.id))
    }

    @Test fun clockStartsBelowTheTopRows(){
        for(rows in listOf(60f*d,126f*d)){
            val end=WidgetPlacementPolicy.bandTop(h,d)+rows
            assertTrue(WidgetPlacementPolicy.clockBelow(h,d,rows)>=end+WidgetPlacementPolicy.CLOCK_GAP_DP*d-.01f)
            assertTrue(WidgetPlacementPolicy.clockHasRoom(h,d,rows))
        }
        assertFalse(WidgetPlacementPolicy.clockHasRoom(500f*d,d,126f*d))
    }

    @Test fun fixedClockAreaMovesDownButNotIntoTheCards(){
        assertEquals(430f,WidgetPlacementPolicy.shiftedBottom(430f,0f,300f),0f)
        assertEquals(500f,WidgetPlacementPolicy.shiftedBottom(430f,70f,900f),0f)
        assertEquals(460f,WidgetPlacementPolicy.shiftedBottom(430f,70f,460f),0f)
        assertEquals(430f,WidgetPlacementPolicy.shiftedBottom(430f,70f,300f),0f)
    }

    @Test fun rowAboveTheFingerprintShortensTheClockArea(){
        val layout=LockLayout.ORBIT
        fun limit(lift:Float)=layout.clockLimit(900f*d,720f*d,d,657f*d,false,true,false,false,notificationCount=3,lift=lift)
        assertEquals(limit(0f)-72f*d,limit(72f*d),.01f)
        assertTrue(layout.clockLimit(900f*d,720f*d,d,657f*d,false,false,false,false,lift=134f*d)<657f*d)
    }

    @Test fun clockAreaKeepsItsTopEdge(){
        val space=ClockSpace(1344f,h,2100f,true,1f,false,546f)
        for(stretch in listOf(.6f,3f,6f)){
            val height=space.height(stretch)
            assertEquals(546f,space.top(.12f,height),.01f)
            assertTrue(space.top(.80f,height)+height<=2100.01f)
        }
    }

    @Test fun placeTravelsWithWallpaperProfiles(){
        assertEquals(1,WallpaperProfiles.type(WidgetPlacement.key("battery_named")))
        assertEquals(1,WallpaperProfiles.type(WidgetPlacement.GLOBAL))
    }
}
