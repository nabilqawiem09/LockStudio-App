package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** One matching set of colours taken from a picture, free of Android APIs for JVM tests. */
internal data class PaletteColours(
    val light: Boolean,
    val hue: Float,
    val tint: Float,
    val clock: Int,
    val clockAccent: Int,
    val clockQuiet: Int,
) {
    val card = card(light)
    val ink = ink(light)
    val accent = accent(light)

    /** Fill of cards, tiles and buttons, opaque. */
    fun card(light: Boolean) = if (light) hsl(hue, .75f * tint, .94f) else hsl(hue, .38f * tint, .15f)
    fun ink(light: Boolean) = if (light) hsl(hue, .45f * tint, .20f) else hsl(hue, .55f * tint, .95f)
    fun quiet(light: Boolean) = if (light) hsl(hue, .30f * tint, .34f) else hsl(hue, .30f * tint, .80f)
    fun accent(light: Boolean) = readable(hsl(hue - 10f, .58f * tint, if (light) .42f else .74f), card(light), 3f)

    companion object {
        /** [pixels] run row by row, [width] per row, cropped like the screen. */
        fun of(pixels: IntArray, width: Int): PaletteColours? {
            if (width <= 0 || pixels.size < width) return null
            val height = pixels.size / width
            val weights = FloatArray(24)
            var luma = 0f
            var strength = 0f
            for (pixel in pixels) {
                val r = (pixel shr 16 and 255) / 255f
                val g = (pixel shr 8 and 255) / 255f
                val b = (pixel and 255) / 255f
                val high = max(r, max(g, b))
                val span = high - min(r, min(g, b))
                luma += luminance(r, g, b)
                if (span < .04f) continue
                strength += span
                val hue = when (high) {
                    r -> 60f * ((g - b) / span)
                    g -> 60f * ((b - r) / span + 2f)
                    else -> 60f * ((r - g) / span + 4f)
                }.let { (it + 360f) % 360f }
                // A large calm area sets the mood; a small vivid object must not take over.
                weights[(hue / 15f).toInt().coerceIn(0, 23)] += .15f + span
            }
            val strongest = weights.indices.maxBy { weights[it] + .5f * (weights[(it + 1) % 24] + weights[(it + 23) % 24]) }
            val hue = strongest * 15f + 7.5f
            // Almost grey pictures get almost grey colours.
            val tint = (strength / pixels.size / .10f).coerceIn(.12f, 1f)

            var clockLuma = 0f
            var count = 0
            for (y in height / 10..(height * 2 / 5).coerceAtMost(height - 1)) for (x in 0 until width) {
                val pixel = pixels[y * width + x]
                clockLuma += luminance((pixel shr 16 and 255) / 255f, (pixel shr 8 and 255) / 255f, (pixel and 255) / 255f)
                count++
            }
            val behind = clockLuma / max(1, count)
            val dark = behind > .36f
            val ground = (behind * 255f).toInt().coerceIn(0, 255).let { grey(it / 255f) }
            val clock = readable(if (dark) hsl(hue, .50f * tint, .20f) else hsl(hue, .60f * tint, .95f), ground, 4f)
            val accent = readable(if (dark) hsl(hue - 10f, .55f * tint, .40f) else hsl(hue - 10f, .85f * tint, .76f), ground, 3f)
            val quiet = readable(if (dark) hsl(hue, .32f * tint, .30f) else hsl(hue, .35f * tint, .86f), ground, 3f)
            return PaletteColours(luma / pixels.size > .36f, hue, tint, clock, accent, quiet)
        }

        /** Relative luminance as used for text contrast. */
        fun luminance(r: Float, g: Float, b: Float): Float {
            fun line(v: Float) = if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)
            return .2126f * line(r) + .7152f * line(g) + .0722f * line(b)
        }
        private fun luminance(c: Int) = luminance((c shr 16 and 255) / 255f, (c shr 8 and 255) / 255f, (c and 255) / 255f)

        private fun grey(luminance: Float): Int {
            val v = if (luminance <= .0031308f) luminance * 12.92f else 1.055f * luminance.pow(1f / 2.4f) - .055f
            val n = (v * 255f).toInt().coerceIn(0, 255)
            return 0xff000000.toInt() or (n shl 16) or (n shl 8) or n
        }

        fun contrast(a: Int, b: Int): Float {
            val x = luminance(a)
            val y = luminance(b)
            return (max(x, y) + .05f) / (min(x, y) + .05f)
        }

        /** Moves [colour] away from [ground] until it reaches [least], keeping its hue. */
        fun readable(colour: Int, ground: Int, least: Float): Int {
            val towards = if (luminance(ground) > .18f) 0 else 255
            var result = colour
            for (step in 1..20) {
                if (contrast(result, ground) >= least) return result
                fun part(shift: Int): Int {
                    val from = colour shr shift and 255
                    return (from + (towards - from) * step / 20) shl shift
                }
                result = 0xff000000.toInt() or part(16) or part(8) or part(0)
            }
            return result
        }

        fun hsl(hue: Float, saturation: Float, lightness: Float): Int {
            val h = ((hue % 360f) + 360f) % 360f
            val s = saturation.coerceIn(0f, 1f)
            val c = (1f - abs(2f * lightness - 1f)) * s
            val x = c * (1f - abs(h / 60f % 2f - 1f))
            val m = lightness - c / 2f
            val (r, g, b) = when ((h / 60f).toInt()) {
                0 -> Triple(c, x, 0f)
                1 -> Triple(x, c, 0f)
                2 -> Triple(0f, c, x)
                3 -> Triple(0f, x, c)
                4 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            fun part(v: Float) = ((v + m) * 255f + .5f).toInt().coerceIn(0, 255)
            return 0xff000000.toInt() or (part(r) shl 16) or (part(g) shl 8) or part(b)
        }
    }
}

/** Colours of the picture on screen, or null while the switch is off. Main thread only. */
internal object WallpaperPalette {
    private const val WIDTH = 24
    private const val HEIGHT = 52
    private var source: Bitmap? = null
    private var generation = -1
    private var filter: ColorFilter? = null
    private var framing = Framing.CENTRED
    private var sampled: PaletteColours? = null

    var now: PaletteColours? = null
        private set

    fun refresh(context: Context, picture: Bitmap?, colours: ColorFilter?) {
        if (!LockEffects.on(context, LockEffects.PALETTE) || picture == null || picture.isRecycled) {
            now = null
            return
        }
        val frame = WallpaperFrame.of(picture)
        if (frame != framing || picture !== source || picture.generationId != generation || colours !== filter) {
            source = picture
            generation = picture.generationId
            filter = colours
            framing = frame
            sampled = runCatching { sample(picture, colours, frame) }.getOrNull()
        }
        now = sampled
    }

    private fun sample(picture: Bitmap, colours: ColorFilter?, frame: Framing): PaletteColours? {
        val small = Bitmap.createScaledBitmap(picture, WIDTH * 2, (WIDTH * 2f * picture.height / picture.width).toInt().coerceIn(8, 400), true)
        val cpu = if (small.config == Bitmap.Config.HARDWARE) small.copy(Bitmap.Config.ARGB_8888, false) else small
        val grid = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val place = RectF()
        WallpaperFrame.place(place, cpu, frame, WIDTH.toFloat(), HEIGHT.toFloat())
        Canvas(grid).drawBitmap(cpu, null, place,
            Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = colours })
        val pixels = IntArray(WIDTH * HEIGHT)
        grid.getPixels(pixels, 0, WIDTH, 0, 0, WIDTH, HEIGHT)
        return PaletteColours.of(pixels, WIDTH)
    }
}
