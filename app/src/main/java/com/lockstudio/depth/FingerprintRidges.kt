package com.lockstudio.depth

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

// Pure geometry of the decorative fingerprint: x,y polylines in a -1..1 oval, independent of Android.
internal object FingerprintRidges {
    private const val CORE = -.12f
    private const val WIDTH = .86f

    /** Even, upright arches around a short stem, each broken once like a One UI line icon. */
    val lines: List<FloatArray> by lazy {
        // Arch radius, then the fractions of its length that stay visible.
        val arches = listOf(
            .2f to listOf(0f to 1f),
            .42f to listOf(0f to .70f, .79f to 1f),
            .64f to listOf(0f to .2f, .28f to 1f),
            .86f to listOf(.13f to .60f, .68f to .87f))
        val stem = (0..16).map { 0f to CORE + .04f + it * .045f }
        listOf(flat(stem)) + arches.flatMap { (r, parts) ->
            val line = arch(r)
            parts.map { (from, to) -> flat(line.subList((from * line.size).toInt(), (to * line.size).toInt())) }
        }
    }

    // Up one side, over the top and down the other; the feet end on the oval.
    private fun arch(r: Float): List<Pair<Float, Float>> {
        val leg = generateSequence(CORE) { it + .03f }
            .takeWhile { y -> val x = side(r, y) / WIDTH; x * x + y * y < 1f && y < .97f }.map { side(r, it) to it }.toList()
        val n = ceil(r * 60f).toInt().coerceAtLeast(12)
        val top = (1 until n).map { val a = PI + PI * it / n; (cos(a) * r).toFloat() to CORE + (sin(a) * r).toFloat() }
        return leg.reversed().map { -it.first to it.second } + top + leg
    }

    // Legs draw in slightly as they go down.
    private fun side(r: Float, y: Float): Float = r * (1f - .16f * (y - CORE) * (y - CORE))

    private fun flat(line: List<Pair<Float, Float>>) =
        FloatArray(line.size * 2) { if (it % 2 == 0) line[it / 2].first else line[it / 2].second }
}
