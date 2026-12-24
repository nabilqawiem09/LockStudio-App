package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

// [BARU] Regression tests for the pure adaptive animation policy.
class FrameBudgetTest {
    @Test fun fastFramesStayUnpaced(){
        val budget=FrameBudget()
        repeat(30){budget.record(4.0,120f)}
        assertFalse(budget.paced)
        assertEquals(0L,budget.delay(true))
    }
    @Test fun sustainedOverloadAndRecovery(){
        val budget=FrameBudget()
        repeat(5){budget.record(20.0,60f)}
        assertFalse(budget.paced)
        budget.record(20.0,60f)
        assertTrue(budget.paced)
        assertEquals(33L,budget.delay(true))
        assertEquals(0L,budget.delay(false))
        repeat(9){budget.record(4.0,60f)}
        assertFalse(budget.paced)
    }
    @Test fun highRefreshUsesSmallerBudget(){
        val fast=FrameBudget()
        val standard=FrameBudget()
        repeat(6){fast.record(12.0,120f);standard.record(12.0,60f)}
        assertTrue(fast.paced)
        assertFalse(standard.paced)
    }
    @Test fun invalidSamplesDoNotThrottle(){
        val budget=FrameBudget()
        repeat(20){budget.record(Double.POSITIVE_INFINITY,120f);budget.record(-1.0,120f)}
        assertFalse(budget.paced)
        repeat(6){budget.record(12.0,0f)}
        assertFalse(budget.paced)
    }
    @Test fun invalidRateUsesSafeDefault(){
        val budget=FrameBudget()
        repeat(6){budget.record(12.0,Float.NaN)}
        assertFalse(budget.paced)
    }

    // [BARU] A mutable wallpaper must refresh its proxy even when object
    // identity is unchanged; blur changes remain a separate cache key.
    @Test fun renderCacheTracksBitmapGenerationAndBlur(){
        assertFalse(RenderCachePolicy.changed(true,7,7,12f,12f))
        assertTrue(RenderCachePolicy.changed(false,7,7,12f,12f))
        assertTrue(RenderCachePolicy.changed(true,7,8,12f,12f))
        assertTrue(RenderCachePolicy.changed(true,7,7,12f,18f))
    }
}

