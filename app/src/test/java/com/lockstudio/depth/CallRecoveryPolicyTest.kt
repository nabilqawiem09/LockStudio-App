package com.lockstudio.depth

import android.media.AudioManager
import org.junit.Assert.*
import org.junit.Test

// [BARU] The lock screen returns quickly after a call without covering a live one.
class CallRecoveryPolicyTest {
    @Test fun answeredPhoneCallReturnsFast(){
        for(notice in listOf(true,false,null))
            assertEquals(200L,CallRecoveryPolicy.settle(AudioManager.MODE_IN_CALL,notice))
    }
    @Test fun ringingOrInternetCallStaysCautiousUntilItsNotificationIsGone(){
        for(mode in listOf(AudioManager.MODE_RINGTONE,AudioManager.MODE_IN_COMMUNICATION)){
            assertEquals(1500L,CallRecoveryPolicy.settle(mode,true))
            assertEquals(1500L,CallRecoveryPolicy.settle(mode,null))
        }
        assertEquals(400L,CallRecoveryPolicy.settle(AudioManager.MODE_RINGTONE,false))
        assertEquals(200L,CallRecoveryPolicy.settle(AudioManager.MODE_IN_COMMUNICATION,false))
    }
    @Test fun unknownCallTypeWithoutNotificationAccessStaysCautious(){
        assertEquals(1500L,CallRecoveryPolicy.settle(AudioManager.MODE_NORMAL,null))
    }
    @Test fun onlyRealCallModesAreActive(){
        assertTrue(CallRecoveryPolicy.active(AudioManager.MODE_RINGTONE))
        assertTrue(CallRecoveryPolicy.active(AudioManager.MODE_IN_CALL))
        assertTrue(CallRecoveryPolicy.active(AudioManager.MODE_IN_COMMUNICATION))
        assertFalse(CallRecoveryPolicy.active(AudioManager.MODE_NORMAL))
    }
    @Test fun earlyStopNeedsARecentRecovery(){
        assertFalse(CallRecoveryPolicy.earlyStop(0L,500L))
        assertTrue(CallRecoveryPolicy.earlyStop(1000L,1500L))
        assertFalse(CallRecoveryPolicy.earlyStop(1000L,2200L))
    }
}
