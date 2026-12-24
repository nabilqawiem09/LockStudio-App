package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

// [BARU] The lock screen returns after the camera without covering an app in use.
class CoverReturnPolicyTest {
    @Test fun returnsOnceTheCameraStaysReleased(){
        assertFalse(CoverReturnPolicy.cameraLeft(1000L,5000L,5799L))
        assertTrue(CoverReturnPolicy.cameraLeft(1000L,5000L,5800L))
    }
    @Test fun openingAPhotoFromTheCameraIsNotLeaving(){
        assertFalse(CoverReturnPolicy.cameraLeft(4700L,5000L,6000L))
        assertFalse(CoverReturnPolicy.cameraLeft(5300L,5000L,6000L))
    }
    @Test fun faceUnlockAloneNeverBringsItBack(){
        assertFalse(CoverReturnPolicy.cameraLeft(0L,5000L,9000L))
    }
    @Test fun cameraStillOpenKeepsPriority(){
        assertFalse(CoverReturnPolicy.cameraLeft(1000L,0L,9000L))
    }
}
