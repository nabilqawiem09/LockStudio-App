package com.lockstudio.depth

import android.app.Notification // [BARU]
import org.junit.Assert.*
import org.junit.Test

// [BARU] Explicit upgrade regression coverage; no mock live Android data.
class StudioV16PolicyTest {
    @Test fun compactDensityRespectsManualAndInvalidScreens(){
        assertTrue(StudioV16Policy.notificationDots(true,false,0,0))
        assertTrue(StudioV16Policy.notificationDots(false,true,320,820))
        assertTrue(StudioV16Policy.notificationDots(false,true,430,600))
        assertFalse(StudioV16Policy.notificationDots(false,true,430,890))
        assertFalse(StudioV16Policy.notificationDots(false,false,320,600))
        assertFalse(StudioV16Policy.notificationDots(false,true,0,0))
    }
    @Test fun privacyNeverOverridesSystem(){
        assertEquals(0,StudioV16Policy.notificationPolicy(0,true))
        assertEquals(0,StudioV16Policy.notificationPolicy(99,true))
        assertEquals(3,StudioV16Policy.notificationPolicy(2,true))
        assertEquals(3,StudioV16Policy.notificationPolicy(1,true))
        assertEquals(2,StudioV16Policy.notificationPolicy(2,false))
    }
    @Test fun personalWidgetSlotsRemainVisibleWithoutReordering(){
        val list=listOf("calendar","battery","signature","alarm","reminder","date")
        assertEquals(list,StudioV16Policy.widgetIds(list,false))
        assertEquals(list,StudioV16Policy.widgetIds(list,true))
        assertTrue(StudioV16Policy.maskWidget("calendar",true))
        assertTrue(StudioV16Policy.maskWidget("photo_fixed",true)) // [BARU]
        assertFalse(StudioV16Policy.maskWidget("battery",true))
        assertFalse(StudioV16Policy.maskWidget("calendar",false))
    }
    @Test fun depthMotionRemainsFiniteAndWithinOverscan(){
        assertEquals(0f,StudioV16Policy.depthOffset(Float.NaN,20f,100),0f)
        assertEquals(0f,StudioV16Policy.depthOffset(100f,Float.NaN,100),0f)
        assertEquals(20f,StudioV16Policy.depthOffset(300f,20f,50),.001f)
        assertEquals(-40f,StudioV16Policy.depthOffset(-300f,20f,500),.001f)
        assertEquals(0f,StudioV16Policy.depthOffset(20f,20f,0),0f)
    }
    @Test fun actualPlaybackProgressIsBounded(){
        assertNull(StudioV16Policy.progress(-1L,100L))
        assertNull(StudioV16Policy.progress(50L,0L))
        assertEquals(.5f,StudioV16Policy.progress(50L,100L)!!,.001f)
        assertEquals(1f,StudioV16Policy.progress(Long.MAX_VALUE,100L)!!,0f)
        assertEquals(0L,StudioV16Policy.pauseRetention(-1))
        assertEquals(60000L,StudioV16Policy.pauseRetention(1000))
    }
    @Test fun widgetBudgetMatchesClassicTransparentAndEmptyLayouts(){
        assertEquals(530f,StudioV16Policy.widgetClockLimit(1000f,530f,0),.001f)
        assertEquals(430f,StudioV16Policy.widgetClockLimit(1000f,530f,1),.001f)
        assertEquals(340f,StudioV16Policy.widgetClockLimit(1000f,530f,5),.001f)
        assertEquals(290f,StudioV16Policy.widgetClockLimit(1000f,530f,9),.001f)
        assertEquals(250f,StudioV16Policy.widgetClockLimit(1000f,530f,13),.001f)
        assertEquals(0f,StudioV16Policy.widgetClockLimit(Float.NaN,530f,1),0f)
        assertEquals(0f,StudioV16Policy.widgetClockLimit(1000f,Float.POSITIVE_INFINITY,1),0f)
    }
    // [BARU] A single tap anywhere in a conversation opens its in-lockscreen reader.
    @Test fun chatAndStackTapsExpandInsteadOfLaunching(){
        assertTrue(StudioV16Policy.notificationTapExpands(true,0,1))
        assertTrue(StudioV16Policy.notificationTapExpands(true,1,1))
        assertTrue(StudioV16Policy.notificationTapExpands(true,8,1))
        assertTrue(StudioV16Policy.notificationTapExpands(false,3,1))
        assertTrue(StudioV16Policy.notificationTapExpands(false,0,2))
        assertFalse(StudioV16Policy.notificationTapExpands(false,0,1))
    }
    @Test fun inboxLinesAreSourceOrderedBoundedAndNotFabricated(){
        assertEquals(listOf("A","A","B"),StudioV16Policy.notificationInboxLines(listOf("A"," ","A","B")))
        assertEquals((5..29).map{it.toString()},StudioV16Policy.notificationInboxLines((0..29).map{it.toString()}))
        assertEquals(2001,StudioV16Policy.notificationInboxLines(listOf("a".repeat(3000))).single().length)
        assertTrue(StudioV16Policy.notificationInboxLines(emptyList()).isEmpty())
    }
    @Test fun powerSaverPreservesExplicitOptOut(){
        assertFalse(StudioV16Policy.canAnimate(true,true))
        assertTrue(StudioV16Policy.canAnimate(false,true))
        assertFalse(StudioV16Policy.seconds(true,true,true))
        assertFalse(StudioV16Policy.seconds(false,false,false))
        assertTrue(StudioV16Policy.seconds(true,true,false))
    }
    @Test fun barPriorityAndGeometryAreExplicit(){
        assertEquals(NowBarPolicy.Content.MEDIA,NowBarPolicy.content(true,false,55,false))
        assertEquals(NowBarPolicy.Content.CHARGING,NowBarPolicy.content(true,false,55,true))
        assertEquals(NowBarPolicy.Content.MEDIA,NowBarPolicy.content(true,false,-1,true))
        assertEquals(NowBarPolicy.Content.NONE,NowBarPolicy.content(false,false,-1,true))
        // [BARU] Live charging never draws over the media surface selected by preview.
        assertFalse(NowBarPolicy.allowChargingSurface(true))
        assertTrue(NowBarPolicy.allowChargingSurface(false))
        assertEquals(0f,LockLayout.ORBIT.nowBarWidth(Float.NaN,900f,1f,720f),0f)
        assertEquals(0f,LockLayout.ORBIT.nowBarWidth(420f,900f,1f,-1f),0f)
    }
    @Test fun editorClearanceMovesBoundsWithoutMovingAuthentication(){
        val baseline=LockLayout.ORBIT.accessoryBottom(900f,720f,1f)
        assertEquals(baseline-24f,LockLayout.ORBIT.accessoryBottom(900f,720f,1f,24f),.001f)
        assertEquals(baseline,LockLayout.ORBIT.accessoryBottom(900f,720f,1f,Float.NaN),.001f)
        assertEquals(0f,LockLayout.ORBIT.accessoryBottom(Float.NaN,720f,1f,24f),0f)
    }
    @Test fun meridianIsSelectableAndAdaptive(){
        val face=MultiStyleDepthClockView.ClockStyle.SAM_35
        assertTrue(face.adjustable)
        assertEquals(face,MultiStyleDepthClockView.ClockStyle.restored(face.name))
        assertTrue(face in MultiStyleDepthClockView.ClockStyle.gallery())
    }
    // [BARU] Both shortcut slots accept the same built-in and installed-app IDs.
    @Test fun independentShortcutSlotsAndValidation(){
        assertEquals("phone",LockShortcutPolicy.normalize(null,true))
        assertEquals("camera",LockShortcutPolicy.normalize("invalid",false))
        for(id in LockShortcutPolicy.builtins){
            assertEquals(id,LockShortcutPolicy.normalize(id,true))
            assertEquals(id,LockShortcutPolicy.normalize(id,false))
        }
        assertEquals("app:com.example.chat",LockShortcutPolicy.normalize("app:com.example.chat",false))
        assertEquals("phone",LockShortcutPolicy.normalize("app:invalid/path",true))
        assertFalse(LockShortcutPolicy.visible("none"))
        assertTrue(LockShortcutPolicy.localTorch("torch"))
        assertFalse(LockShortcutPolicy.localTorch("camera"))
    }

    // [BARU] A captured shortcut launches only after both authoritative Android lock states clear.
    @Test fun shortcutUnlockRaceRequiresBothSystemStatesToBeOpen(){
        assertTrue(LockShortcutPolicy.deviceUnlocked(false,false))
        assertFalse(LockShortcutPolicy.deviceUnlocked(true,false))
        assertFalse(LockShortcutPolicy.deviceUnlocked(false,true))
        assertFalse(LockShortcutPolicy.deviceUnlocked(true,true))
    }

    // [BARU] The UI status and the service share the same fail-closed privacy gate.
    @Test fun privatePreviewRequiresSystemAndExplicitAppConsent(){
        assertEquals(LockPreviewPrivacy.State.BLOCKED,LockPreviewPrivacy.state(false,true,false,false,true))
        assertEquals(LockPreviewPrivacy.State.BLOCKED,LockPreviewPrivacy.state(true,true,true,false,true))
        assertEquals(LockPreviewPrivacy.State.SYSTEM_HIDDEN,LockPreviewPrivacy.state(true,false,false,false,true))
        assertEquals(LockPreviewPrivacy.State.SYSTEM_HIDDEN,LockPreviewPrivacy.state(true,true,false,true,true))
        assertEquals(LockPreviewPrivacy.State.APP_HIDDEN,LockPreviewPrivacy.state(true,true,false,false,false))
        assertEquals(LockPreviewPrivacy.State.ALLOWED,LockPreviewPrivacy.state(true,true,false,false,true))
    }

    // [BARU] Android 9-11 fall back to channel/post visibility instead of hiding every card.
    @Test fun previewDefaultsToAndroidPolicyAndLegacyRankingUsesNoOverride(){
        assertTrue(LockPreviewPrivacy.DEFAULT_OPT_IN)
        assertEquals(LockPreviewPrivacy.NO_RANKING_OVERRIDE,
            LockPreviewPrivacy.rankingOverride(30,Notification.VISIBILITY_SECRET))
        assertEquals(Notification.VISIBILITY_SECRET,
            LockPreviewPrivacy.rankingOverride(31,Notification.VISIBILITY_SECRET))
    }

    // [BARU] The stable updater must accept the real model-sized APK and correct repository.
    @Test fun finalUpdaterUsesOwnerRepositoryAndBoundedRealApk(){
        assertEquals("https://api.github.com/repos/nabilqawiem09/LockStudio-App",StudioUpdatePolicy.API)
        assertEquals("https://github.com/nabilqawiem09/LockStudio-App/releases/latest",StudioUpdatePolicy.RELEASE)
        assertTrue(StudioUpdatePolicy.acceptsSize(153176503L))
        assertTrue(StudioUpdatePolicy.acceptsSize(256L*1024*1024))
        assertFalse(StudioUpdatePolicy.acceptsSize(0L))
        assertFalse(StudioUpdatePolicy.acceptsSize(256L*1024*1024+1L))
        assertTrue(StudioUpdatePolicy.acceptsAsset("LockStudio-V16.0.0-FINAL.apk","16.0.0"))
        assertTrue(StudioUpdatePolicy.acceptsAsset("app-debug.apk","16.0.0"))
        assertFalse(StudioUpdatePolicy.acceptsAsset("LockStudio-V16.0.0-rc4.apk","16.0.0"))
        assertFalse(StudioUpdatePolicy.acceptsAsset("unrelated.apk","16.0.0"))
    }

    // [BARU] Android restrictions take priority over weaker LockStudio switches in user guidance.
    @Test fun privacyStatusReportsTheEffectiveBlockerFirst(){
        assertEquals(LockPreviewPrivacy.Blocker.ANDROID_BLOCKED,
            LockPreviewPrivacy.blocker(LockPreviewPrivacy.State.BLOCKED,true))
        assertEquals(LockPreviewPrivacy.Blocker.SYSTEM_PRIVATE,
            LockPreviewPrivacy.blocker(LockPreviewPrivacy.State.SYSTEM_HIDDEN,true))
        assertEquals(LockPreviewPrivacy.Blocker.APP_PREVIEW,
            LockPreviewPrivacy.blocker(LockPreviewPrivacy.State.APP_HIDDEN,true))
        assertEquals(LockPreviewPrivacy.Blocker.STRICT_IDENTITY,
            LockPreviewPrivacy.blocker(LockPreviewPrivacy.State.ALLOWED,true))
        assertEquals(LockPreviewPrivacy.Blocker.NONE,
            LockPreviewPrivacy.blocker(LockPreviewPrivacy.State.ALLOWED,false))
    }

}
