package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class LockLayoutTest {
    // [BARU] A short list stays compact; a long list scrolls inside available bounds.
    @Test fun frostedConversationHeightFitsContentAndViewport(){
        assertEquals(138f,FrostedReaderPolicy.stackHeight(340f,1),.001f)
        assertEquals(215f,FrostedReaderPolicy.stackHeight(340f,2),.001f)
        assertEquals(340f,FrostedReaderPolicy.stackHeight(340f,25),.001f)
        assertEquals(0f,FrostedReaderPolicy.stackHeight(100f,1),.001f)
        assertEquals(0f,FrostedReaderPolicy.stackHeight(340f,0),.001f)
        assertEquals(0f,FrostedReaderPolicy.stackHeight(Float.NaN,1),.001f)
    }
    // [BARU] Fit measured text, preserve action space, and keep photo-only mode full height.
    @Test fun frostedMessageHeightRespectsMeasuredContentAndPhoto(){
        assertEquals(160f,FrostedReaderPolicy.messageHeight(340f,12f,false),.001f)
        assertEquals(240f,FrostedReaderPolicy.messageHeight(340f,100f,false),.001f)
        assertEquals(340f,FrostedReaderPolicy.messageHeight(340f,600f,false),.001f)
        assertEquals(340f,FrostedReaderPolicy.messageHeight(340f,12f,true),.001f)
        assertEquals(0f,FrostedReaderPolicy.messageHeight(150f,100f,false),.001f)
    }

    // [BARU] The same zoom must yield the same normalized height on both surfaces.
    @Test fun magazineUsesForegroundZoomAtEveryScale(){
        val tops=floatArrayOf(.1f,.25f,.6f)
        for(scale in listOf(.25f,1f,2f)){
            val w=1344f*scale
            val h=2992f*scale
            assertEquals(.25f,SubjectContour.project(tops,.5f,w,h,0f,0f,w,h)!!,.00001f)
            assertEquals(.235f,SubjectContour.project(tops,.5f,w,h,-.03f*w,-.03f*h,1.06f*w,1.06f*h)!!,.00001f)
        }
    }

    // [BARU] A shifted foreground moves both the sampled column and the resulting Y.
    @Test fun magazineFollowsNearPlaneInsteadOfBackground(){
        val tops=floatArrayOf(.1f,.9f)
        assertEquals(.5f,SubjectContour.project(tops,.5f,400f,800f,-50f,-100f,500f,1000f)!!,.00001f)
        assertEquals(.475f,SubjectContour.project(tops,.5f,400f,800f,-25f,-80f,500f,1000f)!!,.00001f)
    }

    // [BARU] Keep an exact edge sample even if the adjacent column is empty.
    @Test fun contourGapsDoNotInventSubjectPixels(){
        val tops=floatArrayOf(.3f,Float.NaN,.7f)
        fun at(x:Float)=SubjectContour.project(tops,x,400f,800f,0f,0f,400f,800f)
        assertEquals(.3f,at(0f)!!,.00001f)
        assertNull(at(.25f))
        assertNull(at(.5f))
        assertEquals(.7f,at(1f)!!,.00001f)
        assertNull(SubjectContour.project(tops,.5f,400f,800f,0f,0f,0f,800f))
        assertNull(SubjectContour.project(tops,0f,400f,800f,10f,0f,400f,800f))
    }

    // [BARU] A narrow outline such as 11 must use the tabular advance rather
    // than expanding into a giant wide figure or an abnormally tall figure.
    @Test fun magazineNarrowPairsKeepTheirNaturalProportions(){
        val a=MagazineTypography.fit(30f,60f,100f,300f,700f,1.12f)
        val b=MagazineTypography.fit(90f,60f,100f,300f,700f,1.12f)
        assertEquals(a,b)
        assertEquals(3f,a.x,.001f)
        assertTrue(a.y/a.x<=1.12001f)
    }

    // [BARU] Ignore a stale play or pause icon after a change from another device.
    @Test fun mediaTapsRequireMatchingLiveState(){
        val playing=android.media.session.PlaybackState.STATE_PLAYING
        val paused=android.media.session.PlaybackState.STATE_PAUSED
        val stopped=android.media.session.PlaybackState.STATE_STOPPED
        assertTrue(NowBarPolicy.canToggle(playing,playing))
        assertTrue(NowBarPolicy.canToggle(paused,paused))
        assertFalse(NowBarPolicy.canToggle(paused,playing))
        assertFalse(NowBarPolicy.canToggle(playing,paused))
        assertFalse(NowBarPolicy.canToggle(null,playing))
        assertFalse(NowBarPolicy.canToggle(stopped,stopped))
    }

    @Test fun playerFollowsTheTapUntilTheSessionAnswers(){
        val playing=android.media.session.PlaybackState.STATE_PLAYING
        val paused=android.media.session.PlaybackState.STATE_PAUSED
        val buffering=android.media.session.PlaybackState.STATE_BUFFERING
        val echo=PlaybackEcho<String>()
        assertEquals(playing,echo.shown("a",playing,0L))
        echo.toggle("a",paused,1000L)
        assertEquals(paused,echo.shown("a",playing,1001L))
        assertEquals(playing,echo.shown("b",playing,1001L))
        // The app never agreed: its own state is shown again.
        assertEquals(playing,echo.shown("a",playing,1000L+PlaybackEcho.HOLD_MS))
        // Pause and play in quick succession: the late report of the pause does not flicker.
        echo.toggle("a",playing,5000L);echo.reported("a",paused)
        assertEquals(playing,echo.shown("a",paused,5100L))
        echo.reported("a",playing)
        assertEquals(paused,echo.shown("a",paused,5200L))
        // Between two songs the player stays.
        echo.skip("a",playing,9000L);echo.reported("a",playing)
        assertEquals(playing,echo.shown("a",android.media.session.PlaybackState.STATE_STOPPED,9100L))
        assertEquals(playing,echo.shown("a",buffering,99000L))
    }

    @Test fun albumColoursKeepTheTextReadableOnAnyBackdrop(){
        val covers=(0 until 360 step 15).map{PaletteColours.hsl(it.toFloat(),.8f,.5f)}+
            listOf(0xff000000,0xffffffff,0xff808080,0xffc8a070,0xff3a2a1c).map{it.toInt()}
        for(cover in covers){
            val album=AlbumColours.of(IntArray(AlbumColours.SIZE*AlbumColours.SIZE){cover})!!
            for(behind in listOf(0xff000000,0xffa98d6a,0xffffffff).map{it.toInt()}){
                fun part(shift:Int)=((album.fill shr shift and 255)*AlbumColours.FILL_ALPHA+(behind shr shift and 255)*(1f-AlbumColours.FILL_ALPHA)).toInt() shl shift
                val ground=0xff000000.toInt() or part(16) or part(8) or part(0)
                assertTrue(PaletteColours.contrast(AlbumColours.INK,ground)>=4.5f)
                assertTrue(PaletteColours.contrast(AlbumColours.QUIET,ground)>=4f)
            }
            assertTrue(PaletteColours.contrast(album.onAccent,album.accent)>=4.5f)
        }
        // Brown and orange covers stay brown and orange, grey ones stay almost grey.
        val brown=AlbumColours.of(IntArray(576){0xffc8a070.toInt()})!!.fill
        assertTrue((brown shr 16 and 255)>(brown and 255)*2)
        val grey=AlbumColours.of(IntArray(576){0xff808080.toInt()})!!.fill
        assertTrue(kotlin.math.abs((grey shr 16 and 255)-(grey and 255))<3)
    }

    @Test fun skipButtonsAreFoundByName(){
        assertTrue(SkipWords.matches("Next track",true))
        assertTrue(SkipWords.matches("com.player.SKIP_TO_NEXT",true))
        assertTrue(SkipWords.matches("Sebelumnya",false))
        assertFalse(SkipWords.matches("Preview",false))
        assertFalse(SkipWords.matches("Next",false))
        assertFalse(SkipWords.matches(null,true))
    }

    @Test fun openedPlayerKeepsBelowTheFaces(){
        for(d in listOf(1f,3f)){
            assertEquals(300f*d to 456f*d,PlayerSpot.place(300f*d,630f*d,0f,d,false))
            assertEquals(400f*d to 556f*d,PlayerSpot.place(300f*d,630f*d,400f*d,d,false))
            // No room for the large card below the faces.
            assertEquals(550f*d to 618f*d,PlayerSpot.place(300f*d,630f*d,550f*d,d,false))
            assertEquals(538f*d to 630f*d,PlayerSpot.place(300f*d,630f*d,575f*d,d,true))
            // A tall clock and no faces: use what is left, never less than the small card.
            assertEquals(500f*d to 630f*d,PlayerSpot.place(500f*d,630f*d,0f,d,false))
            assertEquals(562f*d to 630f*d,PlayerSpot.place(620f*d,630f*d,0f,d,false))
        }
    }

    // [BARU] A cached cover must disappear when its source is hidden or disabled.
    @Test fun albumArtHonorsPrivacyBeforeCacheReuse(){
        val hidden=setOf("private.player")
        assertTrue(NowBarPolicy.allowArt(true,"music.player",hidden))
        assertFalse(NowBarPolicy.allowArt(true,"private.player",hidden))
        assertFalse(NowBarPolicy.allowArt(false,"music.player",emptySet()))
        assertTrue(NowBarPolicy.allowArt(true,null,hidden))
    }

    // [BARU] A playing fallback only needs to be compared with the preferred app.
    @Test fun selectionSkipsRedundantPlaybackQueries(){
        val checked=mutableListOf<String>()
        fun choose(preferred:String?)=LockAppPrivacy.player(listOf("first","second","third"),emptySet(),
            preferred,{it},{checked.add(it);android.media.session.PlaybackState.STATE_PLAYING},{false})
        assertEquals("first",choose(null))
        assertEquals(listOf("first"),checked)
        checked.clear()
        assertEquals("third",choose("third"))
        assertEquals(listOf("first","third"),checked)
    }

    // [BARU] Skip hidden apps before inspecting playback state, even when preferred.
    @Test fun hiddenMediaNeverSuppliesPlaybackState(){
        val inspected=mutableListOf<String>()
        val selected=LockAppPrivacy.player(listOf("private.app","music.app"),setOf("private.app"),
            "private.app",{it},{inspected.add(it);android.media.session.PlaybackState.STATE_PLAYING},{false})
        assertEquals("music.app",selected)
        assertEquals(listOf("music.app"),inspected)
        assertFalse(LockAppPrivacy.visible("",emptySet()))
        assertFalse(LockAppPrivacy.visible("private.app",setOf("private.app")))
        assertTrue(LockAppPrivacy.visible("private.app.other",setOf("private.app")))
    }

    // [BARU] Permission changes also apply to the brief user-paused session.
    @Test fun hiddenOrUnrelatedPausedSessionCannotReturn(){
        fun paused(hidden:Set<String>,retained:String)=LockAppPrivacy.player(
            listOf("first","second"),hidden,null,{it},{android.media.session.PlaybackState.STATE_PAUSED},{it==retained})
        assertNull(paused(setOf("first"),"first"))
        assertNull(paused(emptySet(),"third"))
        assertEquals("second",paused(emptySet(),"second"))
    }

    // [BARU] Preserve preferred-player priority, then Android order, then retained pause.
    @Test fun visiblePlayingSessionWinsOverPausedFallback(){
        fun choose(hidden:Set<String>)=LockAppPrivacy.player(listOf("paused","first","preferred"),hidden,
            "preferred",{it},{if(it=="paused")android.media.session.PlaybackState.STATE_PAUSED
                else android.media.session.PlaybackState.STATE_PLAYING},{it=="paused"})
        assertEquals("preferred",choose(emptySet()))
        assertEquals("first",choose(setOf("preferred")))
        assertEquals("paused",choose(setOf("preferred","first")))
        assertNull(choose(setOf("preferred","first","paused")))
    }

    // [BARU] Dots, transparent cards and full cards occupy different amounts of space.
    @Test fun adaptiveClockReservesActualNotificationHeight(){
        val layout=LockLayout.ORBIT
        for(d in listOf(1f,2.625f,3.5f)){
            fun limit(enabled:Boolean,dots:Boolean,transparent:Boolean)=
                layout.clockLimit(900f*d,720f*d,d,657f*d,false,enabled,dots,transparent)
            assertEquals(657f*d,limit(false,false,false),.01f)
            assertEquals(622f*d,limit(true,true,false),.01f)
            assertEquals(508f*d,limit(true,false,true),.01f) // [BARU]
            assertEquals(508f*d,limit(true,false,false),.01f) // [BARU] Reserve two compact cards and a count.
            assertEquals(438f*d,layout.clockLimit(900f*d,720f*d,d,657f*d,false,true,false,false,notificationCount=3),.01f) // [BARU]
        }
    }

    // [BARU] Account for both the screen cap and the fingerprint area.
    @Test fun adaptiveClockLeavesSpaceForPagedWidgets(){
        val layout=LockLayout.ORBIT
        for(d in listOf(1f,2.625f,3.5f))for(sensor in listOf(.70f,.80f,.88f))
            for(dots in listOf(true,false))for(transparent in listOf(true,false)){
                val h=850f*d
                val auth=h*sensor
                val end=layout.accessoryBottom(h,auth,d)
                val clock=layout.clockLimit(h,auth,d,h*.73f,true,true,dots,transparent)
                val widgetEnd=layout.widgetLimit(end,d,true,dots,transparent)
                assertTrue(widgetEnd-clock-layout.accessoryGapDp*d>=80f*d)
                assertTrue(end<=auth-38f*d)
                assertTrue(end<=h*.77f)
            }
    }

    // [BARU] A shifted narrow clock must never cross either safe edge.
    @Test fun depthSearchUsesRealScreenWidth(){
        val layout=LockLayout.ORBIT
        assertTrue(layout.fitsClockWidth(55f,945f,1000f))
        assertFalse(layout.fitsClockWidth(54f,254f,1000f))
        assertFalse(layout.fitsClockWidth(780f,980f,1000f))
        assertTrue(layout.fitsClockWidth(740f,940f,1000f))
        assertFalse(layout.fitsClockWidth(0f,0f,0f))
    }

    // [BARU] Round-trip the positions used by the sliders and live editor.
    @Test fun clockDragRoundTripsAcrossPreviewAndDisplay(){
        for(scale in listOf(.25f,1f,3f))for(tall in listOf(false,true))for(duo in listOf(false,true)){
            val space=ClockSpace(1344f*scale,2992f*scale,(if(tall)2100f else 1250f)*scale,tall,.85f,duo)
            val width=space.width(.86f)
            val height=space.height(1.25f)
            for(x in 10..90){val left=space.left(x/100f,width);assertEquals(if(ClockBalance.near(left+width/2f,space.w))50 else x,space.xAt(left,width,50))}
            for(y in 12..80)assertEquals(y,space.yAt(space.top(y/100f,height),height,27))
            assertEquals(86,space.widthAt(width))
            assertEquals(125,space.stretchAt(height))
        }
    }

    // [BARU] Saturated sizes have no usable travel. Retain the saved anchor.
    @Test fun clockDragClampsEdgesAndPreservesFullWidthAnchor(){
        val space=ClockSpace(400f,900f,650f,true,1f,false)
        assertEquals(63,space.xAt(80f,space.width(1.5f),63))
        assertEquals(10,space.xAt(-100f,200f,50))
        assertEquals(90,space.xAt(500f,200f,50))
        assertEquals(12,space.yAt(-100f,200f,27))
        assertEquals(80,space.yAt(1000f,200f,27))
        assertEquals(60,space.stretchAt(-1f))
        assertEquals(600,space.stretchAt(2000f))
    }

    // [BARU] Resizing by the lower handle keeps the top edge within one slider step.
    @Test fun manualTallResizePreservesTop(){
        val space=ClockSpace(400f,900f,650f,true,1f,false)
        for(stretch in 60..450){
            val height=space.height(stretch/100f)
            assertEquals(stretch,space.stretchAt(height))
            val pos=space.yAt(160f,height,27)
            assertEquals(160f,space.top(pos/100f,height),4.2f)
        }
    }

    // [BARU] Every template must survive preference reload without changing shape.
    @Test fun fusionTemplatesMatchSavedFacesAndMaterials(){
        assertEquals(6,HyperFusion.presets.size)
        for(item in HyperFusion.presets){
            assertEquals(item.style,MultiStyleDepthClockView.ClockStyle.restored(item.style).name)
            assertTrue(item.material in setOf("solid","outline","metallic","ribbon","gradient"))
            assertEquals(item.material=="gradient",item.gradient)
        }
    }

    // [BARU] A light theme must never substitute its blue accent for the user's choice.
    @Test fun explicitGradientUsesSelectedEndColor(){
        val pink=0xffeb85ba.toInt()
        val blue=0xff4268a8.toInt()
        assertEquals(pink,ClockGradient.endColor(true,pink,0,blue,1))
        assertEquals(pink,ClockGradient.endColor(true,pink,pink,pink,1))
        assertEquals(blue,ClockGradient.endColor(false,pink,0,blue,1))
        assertEquals(1,ClockGradient.endColor(false,pink,blue,blue,1))
    }

    // [BARU] Both rows share the same date exclusion in short and tall layouts.
    @Test fun duoGradientExcludesOnlyVisibleDate(){
        assertEquals(0f,ClockGradient.dateBand(false,600f,400f),0f)
        assertEquals(21f,ClockGradient.dateBand(true,100f,400f),.001f)
        assertEquals(26.8f,ClockGradient.dateBand(true,600f,400f),.001f)
    }

    // [BARU] Never seek a different player or a stream without a known duration.
    @Test fun seekRequiresDisplayedSessionAndValidTimeline(){
        assertNull(NowBarPolicy.seekTarget(false,true,120000L,.5f))
        assertNull(NowBarPolicy.seekTarget(true,false,120000L,.5f))
        assertNull(NowBarPolicy.seekTarget(true,true,0L,.5f))
        assertNull(NowBarPolicy.seekTarget(true,true,100L,Float.NaN))
        assertEquals(60000L,NowBarPolicy.seekTarget(true,true,120000L,.5f)!!)
        assertEquals(100L,NowBarPolicy.seekTarget(true,true,100L,1.2f)!!)
        assertEquals(0L,NowBarPolicy.seekTarget(true,true,100L,-1f)!!)
    }

    // [BARU] Handle missing timestamps, paused sessions and playback speed.
    @Test fun mediaPositionUsesOnlyValidElapsedTime(){
        assertEquals(500L,NowBarPolicy.position(500,true,0,900000,1f,10000))
        assertEquals(500L,NowBarPolicy.position(500,false,100,900,1f,10000))
        assertEquals(1700L,NowBarPolicy.position(500,true,100,900,1.5f,10000))
        assertEquals(1000L,NowBarPolicy.position(500,true,100,900,1.5f,1000))
        assertEquals(-1L,NowBarPolicy.position(-1,true,100,900,1f,1000))
    }

    // [BARU] Use Android's status as well as the physical connection.
    @Test fun chargingRequiresValidActiveBattery(){
        val charging=android.os.BatteryManager.BATTERY_STATUS_CHARGING
        assertEquals(75,NowBarPolicy.chargingPercent(true,charging,150,200))
        assertEquals(100,NowBarPolicy.chargingPercent(true,android.os.BatteryManager.BATTERY_STATUS_FULL,100,100))
        assertEquals(-1,NowBarPolicy.chargingPercent(false,charging,50,100))
        assertEquals(-1,NowBarPolicy.chargingPercent(true,android.os.BatteryManager.BATTERY_STATUS_NOT_CHARGING,50,100))
        assertEquals(-1,NowBarPolicy.chargingPercent(true,charging,1,0))
        assertEquals(-1,NowBarPolicy.chargingPercent(true,charging,101,100))
    }

    // [BARU] Prevent gallery selections being silently replaced on reload.
    @Test fun everyVisibleFaceRoundTrips(){
        val faces=MultiStyleDepthClockView.ClockStyle.gallery()
        assertEquals(MultiStyleDepthClockView.ClockStyle.SAM_02,faces.first())
        assertEquals(35,faces.size) // [BARU] Meridian added, old 34 preserved.
        assertEquals(faces.size,faces.distinct().size)
        for(face in faces){
            assertEquals(MultiStyleDepthClockView.Collection.SAMSUNG,face.collection)
            assertEquals(face,MultiStyleDepthClockView.ClockStyle.restored(face.name))
        }
        // [BARU] Every old ID must migrate to a visible face, including saved profiles.
        for(face in MultiStyleDepthClockView.ClockStyle.entries)
            assertTrue(MultiStyleDepthClockView.ClockStyle.restored(face.name) in faces)
        for(preset in HyperFusion.presets)
            assertTrue(faces.any{it.name==preset.style})
    }

    // [BARU] Every advertised adaptive edition is visible, persists, and selects the shared fit path.
    @Test fun adaptiveEditionsAreDistinctAndUseAllDepthModeFits(){
        val faces=MultiStyleDepthClockView.ClockStyle.gallery()
        val editions=faces.filter{it.adaptiveEdition}
        assertEquals((18..35).map{"SAM_%02d".format(java.util.Locale.ROOT,it)},editions.map{it.name})
        assertEquals(18,editions.map{it.title}.distinct().size)
        assertEquals(18,editions.map{it.detail}.distinct().size)
        assertEquals(21,faces.count{it.adjustable})
        for(face in editions){
            assertTrue(face.adjustable)
            assertEquals(face,MultiStyleDepthClockView.ClockStyle.restored(face.name))
            for(mode in MultiStyleDepthClockView.DepthMode.entries){
                assertFalse(ClockFitPolicy.fitOnImport(true,mode,face.adjustable,false))
                assertTrue(ClockFitPolicy.key(mode).isNotBlank())
            }
        }
    }

    // [BARU] The artistic filter never advertises old legacy/analog faces as vector artwork.
    @Test fun artisticFacesAreRealAdaptiveGalleryEntries(){
        val faces=MultiStyleDepthClockView.ClockStyle.gallery().filter{it.artisticEdition}
        assertEquals((26..34).map{"SAM_%02d".format(java.util.Locale.ROOT,it)},faces.map{it.name})
        assertTrue(faces.all{it.adaptiveEdition&&it.adjustable})
        for(face in faces){
            assertEquals(face,MultiStyleDepthClockView.ClockStyle.restored(face.name))
            if(face.sculptureEdition)assertNotNull(SculptedDigitPaths.recipe(face)) else assertNotNull(ArtisticDigitPaths.recipe(face))
        }
        assertNull(ArtisticDigitPaths.recipe(MultiStyleDepthClockView.ClockStyle.SAM_03))
        for(i in 0..9){
            assertEquals(i,ArtisticDigitPaths.decimalDigit(('0'.code+i).toChar()))
            assertEquals(i,ArtisticDigitPaths.decimalDigit(('٠'.code+i).toChar()))
        }
        assertNull(ArtisticDigitPaths.decimalDigit(':'))
    }

    // [BARU] Test the distinct original slot patterns and shared bounded stroke calculations.
    @Test fun tallSculpturesKeepIndependentSlotGeometryAndUniformStroke(){
        val faces=MultiStyleDepthClockView.ClockStyle.gallery().filter{it.sculptureEdition}
        assertEquals(listOf("SAM_32","SAM_33","SAM_34"),faces.map{it.name})
        assertTrue(faces.all{it.adjustable&&it.artisticEdition&&it.adaptiveEdition})
        val patterns=faces.map{face->(0..3).map{SculptedDigitPaths.slot(face,it)}}
        assertEquals(3,patterns.distinct().size)
        assertEquals(1,patterns[1].distinct().size)
        assertTrue(patterns[0].distinct().size>1)
        assertTrue(patterns[2].distinct().size>1)
        for(face in faces){
            val stroke=SculptedDigitPaths.strokeWidth(face,20f,120f,0)
            assertTrue(stroke in 1f..6f)
            assertTrue(SculptedDigitPaths.strokeWidth(face,20f,120f,900)>stroke)
            assertTrue(SculptedDigitPaths.strokeWidth(face,20f,3f,900)<=1f)
        }
    }

    @Test fun defaultAndLegacyTallHaveResizeHandles(){
        assertEquals(MultiStyleDepthClockView.ClockStyle.SAM_02,MultiStyleDepthClockView.ClockStyle.restored(null))
        assertEquals(MultiStyleDepthClockView.ClockStyle.SAM_03,MultiStyleDepthClockView.ClockStyle.restored("IOS_13"))
        for(id in listOf("SAM_01","SAM_02","SAM_03"))assertTrue(MultiStyleDepthClockView.ClockStyle.restored(id).adjustable)
        assertFalse(MultiStyleDepthClockView.ClockStyle.restored("SAM_04").adjustable)
    }

    // [BARU] Legacy installs and previews must choose the same layout.
    @Test fun oneLayoutForAllSettings(){
        for(id in listOf(null,"unknown","glass","orbit"))assertEquals(LockLayout.ORBIT,LockLayout.parse(id))
    }

    // [BARU] Cover each combination including Auto Depth changing mode during import.
    @Test fun importsOnlyRepositionEligibleStandardFaces(){
        for(mode in MultiStyleDepthClockView.DepthMode.entries)
            for(enabled in listOf(false,true))for(portrait in listOf(false,true))
                for(face in listOf(MultiStyleDepthClockView.ClockStyle.SAM_02,MultiStyleDepthClockView.ClockStyle.SAM_04)){
                    val expected=enabled && !portrait && mode.name=="STANDARD" && face.name=="SAM_04"
                    assertEquals(expected,ClockFitPolicy.fitOnImport(enabled,mode,face.adjustable,portrait))
                }
    }

    // [BARU] Renaming the UI must never reset an existing saved mode or its fit choice.
    @Test fun adaptiveContourRetainsLegacyModeAndFitKey(){
        val modes=MultiStyleDepthClockView.DepthMode.entries
        assertEquals(listOf("STANDARD","FOLLOW_SHAPE","ADAPTIVE_TALL","AQUATIC"),modes.map{it.name})
        assertEquals(listOf("Standard Depth","Adaptive Contour","Adaptive Tall","Aquatic Depth"),modes.map{it.title})
        assertEquals("magazine_auto_fit",ClockFitPolicy.key(MultiStyleDepthClockView.DepthMode.valueOf("FOLLOW_SHAPE")))
        assertEquals("aquatic_auto_fit",ClockFitPolicy.key(MultiStyleDepthClockView.DepthMode.AQUATIC)) // [BARU]
    }

    // [BARU] Only a missing Adaptive Tall scene launches the heavier semantic scan.
    @Test fun autoFitAnalyzesOnlyMissingAdaptiveTallScene(){
        for(mode in MultiStyleDepthClockView.DepthMode.entries){
            assertEquals(mode==MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL,
                ClockFitPolicy.needsSceneAnalysis(mode,false))
            assertFalse(ClockFitPolicy.needsSceneAnalysis(mode,true))
        }
    }

    // [BARU] Every independent switch has a distinct, truthful label in both languages.
    @Test fun autoFitLabelsMatchTheActiveDepthMode(){
        val modes=MultiStyleDepthClockView.DepthMode.entries
        assertEquals(4,modes.map{ClockFitPolicy.key(it)}.distinct().size)
        for(ms in listOf(false,true)){
            val labels=modes.map{ClockFitPolicy.label(it,ms)}
            assertEquals(4,labels.distinct().size)
            assertTrue(labels.all{it.startsWith("Auto Fit")})
        }
        assertTrue(ClockFitPolicy.label(MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE,false).contains("contour"))
        assertTrue(ClockFitPolicy.label(MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL,true).contains("ruang"))
    }

    @Test fun geometryOverridesOnlyActiveMode(){
        val modes=MultiStyleDepthClockView.DepthMode.entries
        assertEquals(4,modes.map{ClockFitPolicy.key(it)}.toSet().size)
        // [BARU] Legacy presets preserve every independent Auto Fit choice.
        for(mode in modes)assertTrue(ClockFitPolicy.preserveWhenMissing(ClockFitPolicy.key(mode)))
        assertFalse(ClockFitPolicy.preserveWhenMissing("smart_layout"))
        for(key in listOf("clock_stretch","master_width","size","position","position_x"))assertTrue(ClockFitPolicy.manualGeometry(key))
        for(key in listOf("master_weight","master_depth","master_gradient"))assertFalse(ClockFitPolicy.manualGeometry(key))
        assertTrue(ClockFitPolicy.extended(MultiStyleDepthClockView.DepthMode.FOLLOW_SHAPE))
    }

    // [BARU] Opacity is independent of Standard/Magazine/Tall and fit.
    @Test fun depthOnlyDependsOnUserStrengthAndValidMatte(){
        for(mode in MultiStyleDepthClockView.DepthMode.entries){
            assertEquals(255,ClockFitPolicy.maskAlpha(true,1f,true))
            assertEquals(128,ClockFitPolicy.maskAlpha(true,.5f,true))
            assertEquals(0,ClockFitPolicy.maskAlpha(false,1f,true))
            assertEquals(0,ClockFitPolicy.maskAlpha(true,1f,false))
            assertEquals(0,ClockFitPolicy.maskAlpha(true,0f,true))
        }
        assertEquals(0,ClockFitPolicy.maskAlpha(true,Float.NaN,true))
    }

    // [BARU] Auto Fit accepts the first readable priority candidate and never a rejected tail.
    @Test fun autoFitKeepsFirstReadableOrOriginal(){
        val candidates=listOf("blocked","first","later")
        assertEquals("first",ClockFitPolicy.firstReadableOr("original",candidates){it!="blocked"})
        assertEquals("original",ClockFitPolicy.firstReadableOr("original",candidates){false})
    }

    @Test fun extendedDepthFullHeightAndWidthStayAdjustable(){
        val s=ClockSpace(1344f,2992f,2090f,true,1f,false)
        for(v in 60..599)assertTrue(s.height(v/100f)<s.height((v+1)/100f))
        for(v in 50..149)assertTrue(s.width(v/100f)<s.width((v+1)/100f))
        val full=s.height(6f)
        assertTrue(s.top(.8f,full)>s.top(.12f,full)+100f)
        assertEquals(600,s.stretchAt(full))
        assertEquals(150,s.widthAt(s.width(1.5f)))
    }

    // [BARU] The bar must clear both shortcuts and the fingerprint touch zone.
    @Test fun nowBarAdaptsToDisplayAndSensor(){
        val layout=LockLayout.ORBIT
        for(d in listOf(1f,2.5f,3.5f)){
            val h=900f*d
            assertEquals(202f*d,layout.nowBarWidth(360f*d,h,d,h*.80f),.01f)
            assertEquals(272f*d,layout.nowBarWidth(480f*d,h,d,h*.80f),.01f)
            assertEquals(0f,layout.nowBarWidth(300f*d,h,d,h*.80f),0f)
            assertEquals(202f*d,layout.nowBarWidth(360f*d,h,d,h*.88f),.01f)
            val high=layout.nowBarVertical(h,d,h*.88f)!!
            assertTrue(high.first+high.second/2f<=h*.88f-30f*d || high.first-high.second/2f>=h*.88f+49f*d)
            val compact=layout.nowBarVertical(520f*d,d,416f*d)!!
            assertTrue(compact.first+compact.second/2f<=416f*d-30f*d || compact.first-compact.second/2f>=416f*d+49f*d)
            if(compact.first<416f*d)assertTrue(layout.accessoryBottom(520f*d,416f*d,d,0f,true)<=compact.first-compact.second/2f-8f*d)
        }
    }

    // [BARU] Permission without active playback must not fabricate a music bar.
    @Test fun nowBarSourceMatchesLiveAndPreviewPriority(){
        assertEquals(NowBarPolicy.Content.MEDIA,NowBarPolicy.content(true,false,88))
        assertEquals(NowBarPolicy.Content.MEDIA,NowBarPolicy.content(false,true,88))
        assertEquals(NowBarPolicy.Content.CHARGING,NowBarPolicy.content(false,false,88))
        assertEquals(NowBarPolicy.Content.NONE,NowBarPolicy.content(false,false,-1))
        assertEquals(NowBarPolicy.Content.NONE,NowBarPolicy.content(false,false,101))
    }

    // [BARU] Media-session discovery is bounded, but time rollback and explicit zero interval refresh.
    @Test fun mediaSessionRefreshIsBoundedAndRollbackSafe(){
        assertTrue(NowBarPolicy.shouldRefresh(-1L,1000L,750L))
        assertFalse(NowBarPolicy.shouldRefresh(1000L,1749L,750L))
        assertTrue(NowBarPolicy.shouldRefresh(1000L,1750L,750L))
        assertTrue(NowBarPolicy.shouldRefresh(1000L,999L,750L))
        assertTrue(NowBarPolicy.shouldRefresh(1000L,1000L,0L))
    }

    // [BARU] A full widget stack must leave a complete notification row and gap.
    @Test fun widgetLimitReservesOrbitGapAtEveryDensity(){
        val layout=LockLayout.ORBIT
        for(d in listOf(1f,2.625f,3.5f)){
            val bottom=650f*d
            assertEquals(bottom,layout.widgetLimit(bottom,d,false,true,true),0f)
            assertEquals(590f*d,layout.widgetLimit(bottom,d,true,true,false),.01f)
            assertEquals(476f*d,layout.widgetLimit(bottom,d,true,false,true),.01f) // [BARU]
            assertEquals(476f*d,layout.widgetLimit(bottom,d,true,false,false),.01f) // [BARU]
            assertEquals(554f*d,layout.widgetLimit(bottom,d,true,false,false,1),.01f) // [BARU] Single alert retains original height.
            assertEquals(406f*d,layout.widgetLimit(bottom,d,true,false,false,NotificationStackPolicy.previewCount),.01f) // [BARU] Preview reserves all three live rows.
            assertEquals(0f,layout.widgetLimit(40f*d,d,true,true,false),0f)
        }
    }

    @Test fun accessoriesStayAboveFingerprint(){
        for(profile in LockLayout.entries){
            for(h in listOf(640f,1080f,2400f,2992f)){
                for(d in listOf(1f,2.5f,3.5f)){
                    val auth=h*.80f
                    assertTrue(profile.accessoryBottom(h,auth,d)<=auth-38f*d)
                    assertTrue(profile.shortcutCenterY(h,d)<=h-71f*d)
                }
            }
        }
    }

    @Test fun orbitHasDistinctVisualGeometry(){
        assertTrue(LockLayout.ORBIT.sideMarginDp>LockLayout.GLASS.sideMarginDp)
        assertTrue(LockLayout.ORBIT.cardRadiusDp<LockLayout.GLASS.cardRadiusDp)
        assertTrue(LockLayout.ORBIT.accessoryGapDp>LockLayout.GLASS.accessoryGapDp)
    }
    // [BARU] Verify full pill ends at multiple densities and safe expanded corners.
    @Test fun adaptiveOvalNotificationRadiusAndHeight(){
        for(d in listOf(1f,2.625f,3.5f)){
            assertEquals(84f,NotificationCapsule.rowHeightDp(false),0f)
            assertEquals(78f,NotificationCapsule.rowHeightDp(true),0f)
            assertEquals(42f*d,NotificationCapsule.radius(360f*d,84f*d,d),.01f)
            assertEquals(28f*d,NotificationCapsule.radius(360f*d,280f*d,d,true),.01f)
            assertEquals(20f*d,NotificationCapsule.radius(40f*d,84f*d,d),.01f)
            assertEquals(0f,NotificationCapsule.radius(0f,84f*d,d),0f)
            // [BARU] Invalid geometry must never send NaN/Infinity to Canvas.
            assertEquals(0f,NotificationCapsule.radius(Float.NaN,84f*d,d),0f)
            assertEquals(0f,NotificationCapsule.radius(360f*d,Float.POSITIVE_INFINITY,d),0f)
            assertEquals(0f,NotificationCapsule.radius(360f*d,84f*d,0f),0f)
            val profile=LockLayout.ORBIT
            val bottom=650f*d
            val top=profile.sampleNotificationTop(350f*d,0f,bottom,d,false,false)
            assertEquals(84f*d,bottom-top!!,.01f)
        }
    }
    // [BARU] Large tall clock must not cause a sample card to cross the authentication region.
    @Test fun previewBoundsRespectClockWidgetsAndNotificationMode(){
        val profile=LockLayout.ORBIT
        val d=3f
        val bottom=profile.accessoryBottom(2400f,1920f,d)
        for(dots in listOf(false,true))for(transparent in listOf(false,true)){
            val limit=profile.widgetLimit(bottom,d,true,dots,transparent)
            val y=profile.sampleNotificationTop(800f,limit,bottom,d,dots,transparent)
            assertNotNull(y)
            assertTrue(y!!>=limit+profile.accessoryGapDp*d)
            assertTrue(y<bottom)
            assertNull(profile.sampleNotificationTop(bottom,0f,bottom,d,dots,transparent))
        }
        assertEquals(bottom,profile.widgetLimit(bottom,d,false,false,false),0f)
    }

    // [BARU] Narrow Tall-clock regions retain a visible, tappable count.
    @Test fun notificationStackShowsAllPossibleCardsAndOverflow(){
        assertEquals(0f,NotificationStackPolicy.reserveDp(0,false),0f) // [BARU]
        assertEquals(84f,NotificationStackPolicy.reserveDp(1,false),0f)
        assertEquals(162f,NotificationStackPolicy.reserveDp(2,false),0f)
        assertEquals(232f,NotificationStackPolicy.reserveDp(3,false),0f)
        assertEquals(232f,NotificationStackPolicy.reserveDp(20,true),0f)
        assertEquals(3,NotificationStackPolicy.previewCount) // [BARU]
        val narrow=NotificationStackPolicy.plan(70f,7,false)
        assertEquals(0,narrow.rows)
        assertEquals(44f,narrow.heightDp,0f)
        val one=NotificationStackPolicy.plan(92f,7,false)
        assertEquals(1,one.rows)
        assertEquals(64f,one.rowDp,0f)
        assertEquals(28f,one.headerDp,0f)
        val dense=NotificationStackPolicy.plan(130f,7,false)
        assertEquals(2,dense.rows)
        assertEquals(48f,dense.rowDp,0f)
        val two=NotificationStackPolicy.plan(162f,7,false)
        assertEquals(2,two.rows)
        assertEquals(162f,two.heightDp,0f)
        val three=NotificationStackPolicy.plan(232f,7,false)
        assertEquals(3,three.rows)
        assertEquals(232f,three.heightDp,0f)
        val grouped=NotificationStackPolicy.plan(92f,1,false,5)
        assertEquals(1,grouped.rows)
        assertEquals(28f,grouped.headerDp,0f)
        assertEquals(0,NotificationStackPolicy.plan(200f,0,false).rows)
        assertEquals(0,NotificationStackPolicy.plan(Float.NaN,4,false).rows)
    }
    // [BARU] At every size, the plan bounds the entire stack above authentication.
    @Test fun notificationStackNeverExceedsAvailableSpace(){
        for(count in 1..30)for(height in 1..400)for(transparent in listOf(false,true)){
            val plan=NotificationStackPolicy.plan(height.toFloat(),count,transparent)
            assertTrue(plan.heightDp<=height+.001f)
            assertTrue(plan.rows in 0..minOf(count,3))
            if(plan.rows>0)assertTrue(plan.rowDp>=48f)
            if(count>plan.rows)assertTrue(plan.headerDp>0f)
        }
    }

    // [BARU] Split clocks must not restart their gradient on each numeral.
    @Test fun gradientSpanIsSharedAcrossEverySemanticHourMinutePair(){
        val hour=ClockGradient.span(true,true,100f,900f,1344f,220f,510f)
        val minute=ClockGradient.span(true,true,100f,900f,1344f,540f,820f)
        assertEquals(hour,minute)
        assertEquals(190.048f,hour.top,.01f)
        assertEquals(900f,hour.bottom,0f)

        val standalone=ClockGradient.span(false,true,100f,900f,1344f,220f,510f)
        assertEquals(220f,standalone.top,0f)
        assertEquals(510f,standalone.bottom,0f)
    }

    // [BARU] Invalid allocation data falls back to measured glyph bounds.
    @Test fun gradientSpanRejectsInvalidAllocation(){
        val fallback=ClockGradient.span(true,true,Float.NaN,900f,1344f,240f,520f)
        assertEquals(240f,fallback.top,0f)
        assertEquals(520f,fallback.bottom,0f)
        assertEquals(0f,ClockGradient.dateBand(true,Float.NaN,1344f),0f)
    }

    // [BARU] The user's explicit Gradient material wins over a retained Dual Tone preference.
    @Test fun explicitGradientIsNeverMaskedByDualTone(){
        assertTrue(ClockGradient.useDualTone(true,false))
        assertFalse(ClockGradient.useDualTone(true,true))
        assertFalse(ClockGradient.useDualTone(false,false))
        assertFalse(ClockGradient.useDualTone(false,true))
    }

    // [BARU] Auto Fit counts the cards users see, not every update emitted by a chat app.
    @Test fun notificationDemandMatchesMergedConversationCards(){
        assertEquals(0,NotificationStackPolicy.displayCount(emptyList()))
        assertEquals(3,NotificationStackPolicy.displayCount(listOf(null,null,null)))
        assertEquals(1,NotificationStackPolicy.displayCount(listOf("chat-a","chat-a","chat-a")))
        assertEquals(4,NotificationStackPolicy.displayCount(listOf("chat-a","chat-a","chat-b",null,null)))
        assertEquals(2,NotificationStackPolicy.displayCount(listOf("","")))
        // [BARU] Ordinary alerts from one app share a visible row only when grouping is on.
        val chats=listOf<String?>(null,null,null,null)
        val apps=listOf("mail","mail","calendar","")
        assertEquals(4,NotificationStackPolicy.displayCount(chats,apps,false))
        assertEquals(3,NotificationStackPolicy.displayCount(chats,apps,true))
        assertEquals(1,NotificationStackPolicy.displayCount(listOf("thread","thread"),listOf("chat","chat"),true))
        assertEquals(2,NotificationStackPolicy.displayCount(listOf("thread-a","thread-b"),listOf("chat","chat"),true)) // [BARU]
    }

    // [BARU] “View all” must not silently retain the old twelve-card cutoff.
    @Test fun cardAndDotReadersShareTheFiftyEntrySafetyBound(){
        assertEquals(50,NotificationStackPolicy.maxLiveEntries)
        assertTrue(NotificationStackPolicy.maxLiveEntries>NotificationStackPolicy.previewCount)
    }

    // [BARU] Opening an app group must keep every currently permitted item and no other app.
    @Test fun groupReaderShowsAllScopedRowsWithoutChangingPrivacy(){
        val entries=listOf("app:mail" to 1,"chat:thread" to 2,"app:mail" to 3,"app:calendar" to 4,"app:mail" to 5,"app:mail" to 6)
        assertEquals(entries,NotificationStackPolicy.readerEntries(entries,null){it.first})
        assertEquals(listOf(1,3,5,6),NotificationStackPolicy.readerEntries(entries,"app:mail"){it.first}.map{it.second})
        assertTrue(NotificationStackPolicy.readerEntries(entries,"app:removed"){it.first}.isEmpty())
        assertFalse(NotificationStackPolicy.matchesReaderScope("app:mail","app:calendar"))
        assertTrue(NotificationStackPolicy.requiresReadUnlock(true,false))
        assertFalse(NotificationStackPolicy.requiresReadUnlock(true,true))
        assertFalse(NotificationStackPolicy.requiresReadUnlock(false,false))
    }

    // [BARU] Automatic Tall analysis and Standard results remain bound to their initiating state.
    @Test fun autoFitRejectsStaleWallpaperAndModeResults(){
        val standard=MultiStyleDepthClockView.DepthMode.STANDARD
        val tall=MultiStyleDepthClockView.DepthMode.ADAPTIVE_TALL
        assertFalse(ClockFitPolicy.prepareSceneOnEnable(false,tall,false))
        assertTrue(ClockFitPolicy.prepareSceneOnEnable(true,tall,false))
        assertFalse(ClockFitPolicy.prepareSceneOnEnable(true,tall,true))
        assertFalse(ClockFitPolicy.prepareSceneOnEnable(true,standard,false))
        assertTrue(ClockFitPolicy.acceptResult(7L,7L,standard,standard))
        assertFalse(ClockFitPolicy.acceptResult(7L,8L,standard,standard))
        assertFalse(ClockFitPolicy.acceptResult(7L,7L,standard,tall))
    }
    // [BARU] Preview and live budgets honor the same enable switch.
    @Test fun previewCountDoesNotReadPrivateLiveEntries(){
        var calls=0
        fun live():Int {calls++;return 7}
        assertEquals(0,NotificationStackPolicy.resolveCount(false,3,::live))
        assertEquals(3,NotificationStackPolicy.resolveCount(true,3,::live))
        assertEquals(0,NotificationStackPolicy.resolveCount(true,-1,::live))
        assertEquals(0,calls)
        assertEquals(7,NotificationStackPolicy.resolveCount(true,null,::live))
        assertEquals(1,calls)
    }

    // The strip Contour uses for widgets, on a 1344 x 2992 Pixel panel and on small ones.
    @Test fun widgetStripClearsTheFingerprintAndTheBottomControls(){
        val d=3f;val h=2992f;val auth=2261f
        for(rows in listOf(60f,126f))for(bar in listOf(true,false)){
            val (top,bottom)=LockLayout.ORBIT.widgetStrip(h,auth,d,rows*d,bar)!!
            assertTrue(top>=auth+45f*d)
            assertTrue(bottom<=LockLayout.ORBIT.shortcutCenterY(h,d)-LockLayout.ORBIT.shortcutRadiusDp*d)
            val now=LockLayout.ORBIT.nowBarVertical(h,d,auth)!!
            if(bar)assertTrue(bottom<=now.first-now.second/2f)
            assertTrue(bottom-top<=rows*d+.01f)
        }
    }
    @Test fun widgetStripIsRefusedWithoutReadableRoom(){
        assertNull(LockLayout.ORBIT.widgetStrip(2400f,2400f*.86f,3f,180f,true))
        assertNull(LockLayout.ORBIT.widgetStrip(Float.NaN,2000f,3f,180f,true))
        assertNull(LockLayout.ORBIT.widgetStrip(2992f,2261f,3f,0f,true))
    }

    @Test fun rhythmMovesWhilePlayingAndSettlesOnPause(){
        val r=MusicRhythm()
        var now=1000L
        fun run(playing:Boolean,motion:Boolean,frames:Int){repeat(frames){now+=MusicRhythm.FRAME_MS;r.update(playing,motion,now)}}
        r.update(true,true,now);run(true,true,12)
        assertEquals(1f,r.energy,0f);assertTrue(r.moving)
        val before=(0..4).map{r.level(it,5)};run(true,true,3)
        assertTrue(before!=(0..4).map{r.level(it,5)})
        run(false,true,14)
        assertFalse(r.moving) // No more frames are asked for.
        for(i in 0..4)assertEquals(MusicRhythm.REST,r.level(i,5),.0001f)
    }
    @Test fun rhythmHoldsAStillPoseWithoutMotion(){
        val r=MusicRhythm()
        r.update(true,false,1000L);val pose=r.pose
        r.update(true,false,9000L)
        assertEquals(pose,r.pose);assertFalse(r.moving);assertEquals(1f,r.energy,0f)
    }
    @Test fun rhythmBarsStayInRange(){
        for(t in 0L..20000L step 37L)for(i in 0 until 40)assertTrue(MusicRhythm.level(i,40,t) in MusicRhythm.REST..1f)
    }
    @Test fun textStaysReadableOverTheRhythmGlow(){
        for(hue in 0 until 360 step 10)for(tint in listOf(0f,.4f,.9f)){
            val album=AlbumColours.of(IntArray(576){PaletteColours.hsl(hue.toFloat(),tint,.5f)})!!
            assertTrue("$hue ink",PaletteColours.contrast(AlbumColours.INK,album.glow)>=4.5f)
            assertTrue("$hue quiet",PaletteColours.contrast(AlbumColours.QUIET,album.glow)>=4f)
            assertTrue("$hue visible",PaletteColours.contrast(album.glow,album.fill)>=1.35f)
        }
    }
    @Test fun wavesFlowWithoutJumpsAndRestOnPause(){
        for(t in 0L..12000L step 5L)assertTrue("$t",kotlin.math.abs(MusicRhythm.swell(t+5L)-MusicRhythm.swell(t))<.1f)
        val r=MusicRhythm();var now=1000L
        fun run(playing:Boolean,frames:Int){repeat(frames){now+=MusicRhythm.FRAME_MS;r.update(playing,true,now)}}
        run(true,20)
        var high=0f
        repeat(200){run(true,1);for(layer in 0 until MusicRhythm.WAVES)for(x in 0..40)high=maxOf(high,r.wave(layer,x/10f))}
        assertTrue("$high",high in .6f..1f)
        run(false,20)
        assertFalse(r.moving)
        for(layer in 0 until MusicRhythm.WAVES)for(x in 0..40)assertTrue(r.wave(layer,x/10f)<=.14f)
    }
    @Test fun wavesStopOnlyForARealReason(){
        assertNull(MusicRhythm.still(false,false,true,0))
        assertNull(MusicRhythm.still(false,false,true,android.os.PowerManager.THERMAL_STATUS_MODERATE)) // Warm, for example while charging.
        assertEquals(MusicRhythm.Still.SAVER,MusicRhythm.still(true,false,true,0))
        assertEquals(MusicRhythm.Still.REDUCED,MusicRhythm.still(false,true,true,0))
        assertEquals(MusicRhythm.Still.SYSTEM,MusicRhythm.still(false,false,false,0))
        assertEquals(MusicRhythm.Still.HOT,MusicRhythm.still(false,false,true,android.os.PowerManager.THERMAL_STATUS_SEVERE))
    }
    @Test fun uprightPlayerStandsLowAndNeedsRoom(){
        for(d in listOf(1f,3f)){
            assertEquals(440f*d to 630f*d,PlayerSpot.card(300f*d,630f*d,d,false)) // Right above the notifications.
            assertEquals(416f*d to 630f*d,PlayerSpot.card(300f*d,630f*d,d,true))
            assertEquals(460f*d to 630f*d,PlayerSpot.card(460f*d,630f*d,d,false)) // Lower cover, never over the clock.
            assertNull(PlayerSpot.card(480f*d,630f*d,d,false))
        }
        assertEquals(20f,PlayerSpot.cardLeft("left",448f,20f,164f),0f)
        assertEquals(142f,PlayerSpot.cardLeft("center",448f,20f,164f),0f)
        assertEquals(264f,PlayerSpot.cardLeft("right",448f,20f,164f),0f)
        assertEquals(142f,PlayerSpot.cardLeft(null,448f,20f,164f),0f)
    }
}
