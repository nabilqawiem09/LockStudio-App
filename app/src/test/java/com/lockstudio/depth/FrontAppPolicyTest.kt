package com.lockstudio.depth

import com.lockstudio.depth.FrontAppPolicy.Event
import com.lockstudio.depth.FrontAppPolicy.Kind.LEFT
import com.lockstudio.depth.FrontAppPolicy.Kind.OPENED
import org.junit.Assert.*
import org.junit.Test

class FrontAppPolicyTest {
    private fun state(vararg events: Event) = FrontAppPolicy.state(events.toList(), "own", "home")
    private fun own(at: Long) = Event(at, "own/lock", "own", OPENED)
    private fun call(at: Long, kind: FrontAppPolicy.Kind) = Event(at, "phone/call", "phone", kind)

    @Test fun openCallScreenKeepsPriority(){
        assertFalse(FrontAppPolicy.left(state(own(1), call(100, OPENED)), 90_000))
    }
    @Test fun leavingTheCallScreenCountsAfterAMoment(){
        val left = state(own(1), call(100, OPENED), call(5000, LEFT))
        assertFalse(FrontAppPolicy.left(left, 5899))
        assertTrue(FrontAppPolicy.left(left, 5900))
    }
    @Test fun homeBehindTheLockScreenIsNotAnOpenApp(){
        assertTrue(FrontAppPolicy.left(state(call(100, OPENED), call(5000, LEFT), Event(5001, "home/main", "home", OPENED)), 9000))
    }
    @Test fun nothingHappensOnceLockStudioIsBackOrNoAppWasOpened(){
        assertFalse(FrontAppPolicy.left(state(call(100, OPENED), call(5000, LEFT), own(5100)), 9000))
        assertFalse(FrontAppPolicy.left(state(own(1)), 9000))
        // The app in use when the phone was locked.
        assertFalse(FrontAppPolicy.left(state(call(1, LEFT)), 9000))
    }
    @Test fun movingToAnotherScreenOfTheAppIsNotLeaving(){
        assertFalse(FrontAppPolicy.left(state(call(100, OPENED), call(5000, LEFT), Event(5200, "phone/keypad", "phone", OPENED)), 9000))
    }
    @Test fun callScreenGetsTimeToOpen(){
        val none = state()
        assertFalse(FrontAppPolicy.callScreenGone(none, 9000, 1000, 5000))
        assertFalse(FrontAppPolicy.callScreenGone(none, 9000, 5000, 1000))
        assertTrue(FrontAppPolicy.callScreenGone(none, 9000, 5000, 5000))
        assertFalse(FrontAppPolicy.callScreenGone(state(call(100, OPENED)), 9000, 5000, 5000))
    }
}
