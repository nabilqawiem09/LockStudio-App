package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

// [BARU] Real screen scaling and finite wake animation.
class ScreenMotionPolicyTest {
    @Test fun pixel8ProPreviewKeepsActualAspect(){
        val fit=ScreenMotionPolicy.fit(1440,3120,300,600)!!
        assertEquals(600f/3120f,fit.scale,.0001f)
        assertEquals(0f,fit.top,.01f)
        assertEquals((300f-1440f*fit.scale)/2f,fit.left,.01f)
    }
    @Test fun invalidBoundsAreNotDrawn(){
        assertNull(ScreenMotionPolicy.fit(1440,3120,0,600))
        assertNull(ScreenMotionPolicy.fit(0,3120,300,600))
    }
    @Test fun wakeMotionIsMonotonicAndSettles(){
        assertEquals(153,ScreenMotionPolicy.clockOpacity(0L))
        assertTrue(ScreenMotionPolicy.clockOpacity(100L)>153)
        assertEquals(255,ScreenMotionPolicy.clockOpacity(260L))
        assertEquals(255,ScreenMotionPolicy.clockOpacity(999L))
        assertEquals(1.035f,ScreenMotionPolicy.wallpaperZoom(0L),.0001f)
        assertEquals(1f,ScreenMotionPolicy.wallpaperZoom(360L),.0001f)
        assertEquals(0f,ScreenMotionPolicy.progress(-1L,260L),.0001f)
    }
}
