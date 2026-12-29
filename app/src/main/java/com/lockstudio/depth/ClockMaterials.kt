package com.lockstudio.depth

import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import kotlin.math.max
import kotlin.math.min

/** [BARU] Drawn materials for the clock. Each keeps the clock's own colour, so it stays readable. */
internal object ClockMaterials {
    /** The V17 materials, after the earlier ones. */
    val added = listOf("titanium", "ceramic", "pearl", "satin", "smoked", "crystal", "prism")
    /** Everything the settings offer. */
    val all = listOf("preset", "solid", "outline", "gradient", "metallic", "ribbon") + added

    fun label(id: String, ms: Boolean) = when (id) {
        "preset" -> if (ms) "Asal" else "Preset"
        "solid" -> if (ms) "Pejal" else "Solid"
        "outline" -> if (ms) "Garisan" else "Outline"
        "gradient" -> if (ms) "Gradien" else "Gradient"
        "metallic" -> if (ms) "Logam" else "Metallic"
        "ribbon" -> if (ms) "Reben" else "Ribbon"
        "titanium" -> "Titanium"
        "ceramic" -> if (ms) "Seramik" else "Ceramic"
        "pearl" -> if (ms) "Mutiara" else "Pearl"
        "satin" -> "Satin"
        "smoked" -> if (ms) "Kaca asap" else "Smoked glass"
        "crystal" -> if (ms) "Kristal" else "Crystal"
        else -> if (ms) "Prisma" else "Prism"
    }

    fun mix(a: Int, b: Int, amount: Float): Int {
        fun c(shift: Int) = ((a ushr shift and 255) * (1f - amount) + (b ushr shift and 255) * amount + .5f).toInt().coerceIn(0, 255)
        return c(24) shl 24 or (c(16) shl 16) or (c(8) shl 8) or c(0)
    }
    private fun alpha(color: Int, a: Float) = color and 0xffffff or ((a * 255f).toInt().coerceIn(0, 255) shl 24)

    /** Draws [path] and returns true, or false for a material it does not know. [w] is the width of the screen. */
    fun draw(canvas: Canvas, path: Path, bounds: RectF, id: String?, col: Int, light: Boolean, w: Float, paint: Paint): Boolean {
        if (id !in added || bounds.isEmpty) return false
        val white = Color.WHITE
        val black = Color.BLACK
        val line = max(.8f, w * .0022f)
        fun down(colours: IntArray, stops: FloatArray? = null) = LinearGradient(0f, bounds.top, 0f, bounds.bottom, colours, stops, Shader.TileMode.CLAMP)
        fun across(colours: IntArray, stops: FloatArray? = null) = LinearGradient(bounds.left, bounds.top, bounds.right, bounds.bottom, colours, stops, Shader.TileMode.CLAMP)
        fun fill(shader: Shader) { paint.style = Paint.Style.FILL; paint.color = white; paint.shader = shader; canvas.drawPath(path, paint); paint.shader = null; paint.clearShadowLayer() }
        fun rim(shader: Shader?, color: Int, width: Float = line) {
            paint.clearShadowLayer()
            canvas.save(); canvas.clipPath(path) // Inside only, so the shape keeps its size.
            paint.style = Paint.Style.STROKE; paint.strokeJoin = Paint.Join.ROUND; paint.strokeWidth = width * 2f
            paint.color = color; paint.shader = shader
            canvas.drawPath(path, paint)
            paint.shader = null; paint.style = Paint.Style.FILL
            canvas.restore()
        }
        when (id) {
            "titanium" -> {
                val grey = mix(col, if (light) 0xff50545c.toInt() else 0xffb9bcc2.toInt(), .55f)
                fill(across(intArrayOf(mix(grey, white, .30f), grey, mix(grey, black, .22f), mix(grey, white, .18f), mix(grey, black, .10f)), floatArrayOf(0f, .3f, .52f, .74f, 1f)))
                // Fine brushing, always the same, so that the digits stay calm.
                canvas.save(); canvas.clipPath(path)
                val random = java.util.Random(41)
                paint.strokeWidth = max(.5f, w * .0007f); paint.style = Paint.Style.STROKE
                val rows = min(150, (bounds.height() / max(1.6f, w * .0034f)).toInt())
                for (i in 0 until rows) {
                    val y = bounds.top + bounds.height() * (i + random.nextFloat()) / rows
                    paint.color = if (random.nextBoolean()) 0x1affffff else 0x16000000
                    canvas.drawLine(bounds.left, y, bounds.right, y, paint)
                }
                paint.style = Paint.Style.FILL
                canvas.restore()
                rim(across(intArrayOf(alpha(white, .75f), alpha(white, .05f), alpha(black, .30f))), white)
            }
            "ceramic" -> {
                fill(down(intArrayOf(mix(col, white, .14f), col, mix(col, black, .13f)), floatArrayOf(0f, .42f, 1f)))
                canvas.save(); canvas.clipPath(path)
                paint.shader = down(intArrayOf(alpha(white, .55f), alpha(white, 0f)), floatArrayOf(0f, .20f))
                canvas.drawRect(bounds, paint); paint.shader = null
                canvas.restore()
                rim(down(intArrayOf(alpha(white, .8f), alpha(white, 0f), alpha(black, .22f)), floatArrayOf(0f, .4f, 1f)), white)
            }
            "pearl" -> {
                fill(across(intArrayOf(mix(col, white, .35f), mix(col, 0xffffc9de.toInt(), .34f), mix(col, 0xffc9f2e6.toInt(), .34f), mix(col, 0xffcfd6ff.toInt(), .38f), mix(col, 0xffffecc9.toInt(), .3f), mix(col, white, .3f)),
                    floatArrayOf(0f, .22f, .42f, .62f, .82f, 1f)))
                rim(across(intArrayOf(alpha(white, .85f), alpha(white, .1f), alpha(white, .5f))), white)
            }
            "satin" -> fill(LinearGradient(bounds.left, bounds.top, bounds.left + bounds.width() * .35f, bounds.bottom,
                intArrayOf(mix(col, black, .16f), mix(col, white, .22f), mix(col, black, .03f), mix(col, black, .13f)), floatArrayOf(0f, .34f, .62f, 1f), Shader.TileMode.CLAMP))
            "smoked" -> {
                val smoke = if (light) 0xffe9edf2.toInt() else 0xff10141b.toInt()
                fill(down(intArrayOf(alpha(smoke, .58f), alpha(smoke, .76f))))
                rim(down(intArrayOf(col, alpha(col, .72f), col)), white, line * 1.5f) // The colour of the clock carries its shape.
            }
            "crystal" -> {
                fill(across(intArrayOf(alpha(col, .72f), alpha(col, .34f), alpha(col, .60f), alpha(col, .30f), alpha(col, .66f)), floatArrayOf(0f, .28f, .5f, .72f, 1f)))
                canvas.save(); canvas.clipPath(path)
                paint.shader = across(intArrayOf(alpha(white, 0f), alpha(white, .5f), alpha(white, 0f)), floatArrayOf(.40f, .44f, .445f))
                canvas.drawRect(bounds, paint)
                paint.shader = across(intArrayOf(alpha(white, 0f), alpha(white, .32f), alpha(white, 0f)), floatArrayOf(.66f, .72f, .722f))
                canvas.drawRect(bounds, paint); paint.shader = null
                canvas.restore()
                rim(across(intArrayOf(mix(col, white, .7f), alpha(col, .7f), mix(col, white, .6f))), white, line * 1.2f)
            }
            "prism" -> {
                fill(down(intArrayOf(alpha(col, .80f), alpha(col, .56f), alpha(col, .74f))))
                val band = intArrayOf(0xffff6b8b.toInt(), 0xffffc35c.toInt(), 0xff7cf0a4.toInt(), 0xff5ccfff.toInt(), 0xffa78bff.toInt(), 0xffff6b8b.toInt())
                rim(SweepGradient(bounds.centerX(), bounds.centerY(), band, null), white, line * 1.9f)
                rim(null, alpha(white, .55f), line * .5f)
            }
        }
        return true
    }
}
