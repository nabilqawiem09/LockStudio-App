package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class WidgetPlacementTest {
    private val d=3f

    @Test fun unknownOrMissingChoiceKeepsTheOldPlace(){
        assertEquals(WidgetPlace.AUTO,WidgetPlace.parse(null))
        assertEquals(WidgetPlace.AUTO,WidgetPlace.parse("left"))
        for(place in WidgetPlace.entries)assertEquals(place,WidgetPlace.parse(place.id))
    }

    @Test fun rowAboveTheFingerprintShortensTheClockArea(){
        val layout=LockLayout.ORBIT
        fun limit(lift:Float)=layout.clockLimit(900f*d,720f*d,d,657f*d,false,true,false,false,notificationCount=3,lift=lift)
        assertEquals(limit(0f)-72f*d,limit(72f*d),.01f)
        assertTrue(layout.clockLimit(900f*d,720f*d,d,657f*d,false,false,false,false,lift=134f*d)<657f*d)
    }

    @Test fun placeTravelsWithWallpaperProfiles(){
        assertEquals(1,WallpaperProfiles.type(WidgetPlacement.key("battery_named")))
        assertEquals(1,WallpaperProfiles.type(WidgetPlacement.GLOBAL))
    }
}
