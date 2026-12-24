package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class NavigationNowPolicyTest {
    @Test fun mapsDistanceAndTurnArePreserved(){
        val g=NavigationNowPolicy.guidance("300 m","Turn right onto Jalan Merdeka")!!
        assertEquals("Turn right onto Jalan Merdeka",g.instruction)
        assertEquals("300 m",g.detail)
        assertEquals("→",g.arrow)
    }
    @Test fun malayDirectionUsesRealInstruction(){
        val g=NavigationNowPolicy.guidance("500 m","Belok ke kiri")!!
        assertEquals("←",g.arrow)
    }
    @Test fun ambiguousOrMissingDirectionDoesNotMakeUpArrow(){
        assertEquals("•",NavigationNowPolicy.guidance("Navigation active","ETA 12:40")!!.arrow)
        assertEquals("•",NavigationNowPolicy.guidance("Turn left then turn right","")!!.arrow)
        assertNull(NavigationNowPolicy.guidance("",""))
    }
    @Test fun unrelatedMapsNotificationNotClassified(){
        assertFalse(NavigationNowPolicy.isNavigation("com.google.android.apps.maps","service","Location history","Updated"))
        assertTrue(NavigationNowPolicy.isNavigation("com.google.android.apps.maps","service","300 m","Turn right"))
        assertTrue(NavigationNowPolicy.isNavigation("com.waze","navigation","Route",""))
    }
}
