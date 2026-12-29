package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

// [BARU] Real layout math with asymmetric, cropped and missing matte regions.
class MagazineContourLayoutTest {
    private fun scene(edge:(Float)->Float)=MagazineContourLayout.sample(400f,800f,80f,600f){x,y->if(y>=edge(x))255 else 0}!!
    private val row=MagazineContourLayout.cells("12:34",false)

    @Test fun digitsReachTheirOwnOutline(){
        val p=scene{ x->if(x<200f)300f else 480f }
        val left=p.floor(60f,130f,100f,550f)!!
        val right=p.floor(260f,330f,100f,550f)!!
        assertEquals(300f,left.max,14f)
        assertEquals(480f,right.max,14f)
    }
    @Test fun lowerEdgeFollowsASlopeWithoutTouchingIt(){
        val edge={x:Float->500f-x*.5f}
        val floor=scene(edge).floor(100f,180f,100f,550f)!!
        for(x in 100..180 step 10){
            assertTrue(floor.at(x.toFloat())<edge(x.toFloat()))
            assertTrue(floor.at(x.toFloat())>edge(x.toFloat())-28f)
        }
        assertTrue(floor.at(100f)>floor.at(180f)+25f)
    }
    @Test fun aCliffBecomesASlopeTheDigitCanFollow(){
        val floor=scene{ x->if(x<200f)520f else 250f }.floor(150f,230f,100f,550f)!!
        assertTrue(floor.at(230f)<250f)
        for(x in 150 until 230 step 5)assertTrue(floor.at(x.toFloat())-floor.at(x+5f)<=1.2f*5f+.1f)
    }
    @Test fun transparentSideIsAvailableRatherThanInventedEdge(){
        val floor=scene{ x->if(x<200f)300f else 900f }.floor(260f,330f,100f,550f)!!
        assertEquals(550f,floor.min,.01f)
        assertEquals(550f,floor.max,.01f)
    }
    @Test fun clockMovesBesideASubjectNearTheTop(){
        val frame=scene{ x->if(x<200f)100f else 530f }.frame(row,1,30f)!!
        assertTrue(frame.left>=200f)
        assertTrue(frame.right<=378.1f)
        assertTrue(frame.clear in 250f..530f)
    }
    @Test fun clockMovesBelowAnObjectAtTheTop(){
        val p=MagazineContourLayout.sample(400f,800f,80f,600f){_,y->if(y<170f)255 else 0}!!
        val frame=p.frame(row,1,30f)!!
        assertTrue(frame.top>=165f)
        assertTrue(frame.clear>frame.top+100f)
    }
    @Test fun openWallpaperGivesTheWidestClock(){
        val frame=scene{560f}.frame(row,1,30f)!!
        assertEquals(80f,frame.top,.01f)
        assertEquals(356f,frame.right-frame.left,.1f)
    }
    @Test fun everyDigitOfTheFrameIsClearOfTheSubject(){
        for(edge in listOf<(Float)->Float>({500f-it*.7f},{250f+kotlin.math.abs(it-200f)},{if(it in 120f..260f)280f else 520f})){
            val p=scene(edge)
            for((cells,rows) in listOf(row to 1,MagazineContourLayout.cells("12:34",true) to 2)){
                val frame=p.frame(cells,rows,30f,if(rows==2)MagazineContourLayout.LEAST_STACKED else MagazineContourLayout.LEAST)!!
                val span=frame.right-frame.left
                for(cell in cells)for(k in 0..10){
                    val a=frame.left+span*cell.start;val b=frame.left+span*cell.end
                    val x=a+(b-a)*k/10f
                    assertTrue(p.floor(a,b,frame.top,frame.bottom)!!.at(x)<=edge(x))
                    assertTrue(frame.clear<=edge(x))
                }
            }
        }
    }
    @Test fun noMaskOrSinglePixelNoiseDoesNotChangeGeometry(){
        assertNull(MagazineContourLayout.sample(400f,800f,80f,600f){_,_->0})
        assertNull(MagazineContourLayout.sample(400f,800f,80f,600f){_,y->if(y in 100f..101.5f)255 else 0})
    }
    @Test fun noFrameWhenTheSubjectLeavesNoRoom(){
        assertNull(scene{112f}.frame(row,1,30f))
    }
    @Test fun lowerBandIsCappedBeforeAccessories(){
        val p=MagazineContourLayout.sample(400f,800f,80f,440f){x,y->if(x<200f&&y>=300f)255 else 0}!!
        assertTrue(p.frame(row,1,0f)!!.bottom<=440f)
        assertTrue(p.floor(260f,330f,100f,500f)!!.max<=440f)
    }
    @Test fun invalidGeometryIsRejected(){
        assertNull(MagazineContourLayout.sample(Float.NaN,800f,80f,600f){_,_->255})
        val p=scene{300f}
        assertNull(p.floor(350f,20f,80f,300f))
        assertNull(p.frame(emptyList(),1,0f))
        assertNull(p.frame(row,1,Float.NaN))
    }
    @Test fun stableFrameIsReusedAcrossFrames(){
        val p=scene{ x->if(x<200f)300f else 480f }
        assertSame(p.frame(row,1,30f),p.frame(row,1,30f))
    }
    @Test fun cellsLeaveRoomForTheColon(){
        assertEquals(4,row.size)
        assertTrue(row[2].start-row[1].end>row[1].start-row[0].end+.05f)
        assertEquals(3,MagazineContourLayout.cells("9:41",false).size)
        assertEquals(2,MagazineContourLayout.cells("9:41",true).size)
    }
    @Test fun barsKeepTheirThicknessWhileStemsGrow(){
        // A 0-like shape: full bars in the first and last ten rows, two stems between them.
        val growth=ContourGlyph.growth(FloatArray(60){if(it<10||it>=50)100f else 20f})
        assertEquals(0f,growth.first(),0f)
        assertEquals(1f,growth.last(),.0001f)
        assertTrue(growth[8]<.01f)
        assertTrue(growth[52]>.99f)
        assertEquals(.5f,growth[30],.02f)
    }

    @Test fun subjectBelowTheBandLeavesOpenRoomInsteadOfTheOldBox(){
        assertNull(MagazineContourLayout.sample(1080f,2400f,300f,900f){_,_->0})
        val open=MagazineContourLayout.sample(1080f,2400f,300f,900f,true){_,_->0}!!
        val frame=open.frame(MagazineContourLayout.cells("12:03",false),1,80f,MagazineContourLayout.LEAST)!!
        assertTrue(frame.top>=300f&&frame.bottom<=900f)
        assertTrue(frame.right-frame.left>1080f*.6f)
    }
    @Test fun fullHeightCardsAreCountedOnTopOfTheCompactReserve(){
        for(count in 0..5)for(transparent in listOf(false,true)){
            val room=NotificationStackPolicy.reserveDp(count,transparent)+NotificationStackPolicy.fullRowsExtraDp(count,transparent)
            if(count>0)assertEquals(NotificationCapsule.rowHeightDp(transparent),NotificationStackPolicy.plan(room,count,transparent).rowDp,.01f)
            else assertEquals(0f,room,0f)
        }
    }
    /** [frame] rules out most places early. It must still choose what a full search chooses. */
    @Test fun quickSearchFindsTheSamePlaceAsAFullSearch(){
        val chance=kotlin.random.Random(5)
        repeat(60){round->
            val points=FloatArray(9){80f+chance.nextFloat()*620f}
            val p=MagazineContourLayout.sample(400f,800f,80f,600f){x,y->
                val at=(x/400f*8f).coerceIn(0f,7.999f);val i=at.toInt()
                if(y>=points[i]+(points[i+1]-points[i])*(at-i))255 else 0
            }?:return@repeat
            for(rows in 1..2)for(shortest in listOf(MagazineContourLayout.LEAST,MagazineContourLayout.LEAST_STACKED,1.6f)){
                val cells=MagazineContourLayout.cells("10:42",rows==2)
                assertEquals("round $round, $rows rows, $shortest",p.frame(cells,rows,32f,shortest,true),p.frame(cells,rows,32f,shortest))
            }
        }
    }
}
