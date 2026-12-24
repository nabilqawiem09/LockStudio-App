package com.lockstudio.depth

import kotlin.math.abs
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class FingerprintRidgesTest {
    private val lines = FingerprintRidges.lines

    @Test fun linesFillTheIconWithoutLeavingIt() {
        assertTrue(lines.all { line -> line.size > 4 && line.all { it.isFinite() && abs(it) <= 1f } })
        val ys = lines.flatMap { line -> line.filterIndexed { i, _ -> i % 2 == 1 } }
        assertTrue(ys.max() > .85f)
        assertTrue(ys.min() < -.85f)
    }

    @Test fun strokesAreUnbroken() {
        for (line in lines) for (i in 2 until line.size step 2)
            assertTrue(hypot(line[i] - line[i - 2], line[i + 1] - line[i - 1]) < .1f)
    }
}
