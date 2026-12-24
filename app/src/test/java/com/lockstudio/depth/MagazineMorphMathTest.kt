package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

// [BARU] Verify the exact affine fit used by the live Android glyph renderer.
class MagazineMorphMathTest {
    @Test fun screenshotCaseCannotStretchNarrowNumeralsIntoTallSlivers(){
        // Simulate wide 08:54 run and an excessively tall user resize box.
        val f=MagazineTypography.fit(220f,75f,240f,520f,470f,1.48f)
        assertTrue(f.y/f.x<=1.48001f)
        assertTrue(f.x*240f<=520.001f)
        assertTrue(f.y*75f<=470.001f)
        assertTrue(f.y*75f<300f)
    }
    @Test fun allAspectRatiosStayBounded(){
        for(w in listOf(30f,90f,220f,340f))for(h in listOf(18f,70f,120f))
            for(rw in listOf(12f,180f,540f))for(rh in listOf(24f,90f,1200f))
                for(cap in listOf(1.12f,1.48f,1.58f,1.78f)){
                    val f=MagazineTypography.fit(w,h,w+4f,rw,rh,cap)
                    assertTrue(f.x>0f&&f.y>0f)
                    assertTrue(f.x*(w+4f)<=rw+.01f)
                    assertTrue(f.y*h<=rh+.01f)
                    assertTrue(f.y/f.x<=cap+.0001f)
                    assertTrue(f.x/f.y<=1.0601f)
                }
    }
    @Test fun subjectNeverPullsGlyphsTowardEmptySpace(){
        assertEquals(0f,MagazineTypography.contourTranslation(100f,200f,null),.001f)
        assertEquals(0f,MagazineTypography.contourTranslation(100f,200f,450f),.001f)
        assertEquals(0f,MagazineTypography.contourTranslation(100f,200f,80f),.001f)
    }
    @Test fun onlySmallWholeRunMotionFollowsNearbySubject(){
        assertEquals(2.2f,MagazineTypography.contourTranslation(100f,200f,210f),.001f)
        assertEquals(-3.5f,MagazineTypography.contourTranslation(100f,200f,180f),.001f)
        assertEquals(3.5f,MagazineTypography.contourTranslation(100f,200f,224f),.001f)
    }
    @Test fun oversizedDuoBoxDoesNotSeparateTheRows(){
        val gap=MagazineTypography.duoGap(900f,250f,1.5f)
        val row=MagazineTypography.duoRow(900f,250f,gap)
        assertTrue(gap<=21.251f)
        assertEquals(150f,row,.001f)
        assertTrue(2*row+gap<900f)
    }
    // [BARU] At the previous screenshot proportions, aspect-limited ink must
    // meet the foreground rather than float hundreds of pixels above it.
    @Test fun cappedInkEndsBehindSubject(){
        val boundary=520f
        val target=MagazineTypography.overlapBottom(boundary,160f,700f,1536f)
        val fit=MagazineTypography.fit(220f,75f,240f,520f,470f,1.48f)
        val nativeBottom=75f*fit.y
        val offset=MagazineTypography.bottomOffset(nativeBottom,target,2f)
        assertTrue(nativeBottom+offset>boundary)
        assertEquals(target-2f,nativeBottom+offset,.001f)
        assertEquals(540f,MagazineTypography.overlapBottom(boundary,160f,540f,1536f),.001f)
    }
}
