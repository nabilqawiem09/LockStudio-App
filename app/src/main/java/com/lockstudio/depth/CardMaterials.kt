package com.lockstudio.depth

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader

/** [BARU] V17 surfaces of the widget cards. The text on them keeps the colours of light or dark cards. */
internal object CardMaterials {
    val added = listOf("Smoked", "Titanium", "Pearl", "Ceramic")

    /** [behind] paints the blurred wallpaper for the glass. False when [style] is not one of these. */
    fun draw(c: Canvas, r: RectF, style: String, radius: Float, opacity: Int, light: Boolean, base: Int, density: Float, p: Paint, behind: () -> Unit): Boolean {
        if (style !in added) return false
        fun mix(other: Int, amount: Float) = ClockMaterials.mix(base or 0xff000000.toInt(), other, amount)
        val alpha = (opacity.coerceIn(40, 100) * 2.55f).toInt()
        val white = Color.WHITE
        val black = Color.BLACK
        if (style == "Smoked") behind()
        p.reset(); p.isAntiAlias = true
        when (style) {
            "Smoked" -> {
                p.color = if (light) mix(white, .35f) else mix(black, .62f)
                p.alpha = alpha * 3 / 4
            }
            "Titanium" -> {
                val metal = mix(if (light) 0xffc6cad1.toInt() else 0xff3b4048.toInt(), .65f)
                p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(ClockMaterials.mix(metal, white, .12f), metal, ClockMaterials.mix(metal, black, .12f), ClockMaterials.mix(metal, white, .06f)),
                    floatArrayOf(0f, .38f, .7f, 1f), Shader.TileMode.CLAMP)
                p.alpha = alpha
            }
            "Pearl" -> {
                p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, intArrayOf(mix(0xffffc9de.toInt(), .14f), mix(0xffc9f2e6.toInt(), .12f), mix(0xffcfd6ff.toInt(), .16f), mix(0xffffecc9.toInt(), .12f)),
                    null, Shader.TileMode.CLAMP)
                p.alpha = alpha
            }
            else -> {
                p.shader = LinearGradient(0f, r.top, 0f, r.bottom, intArrayOf(mix(white, if (light) .5f else .09f), base or 0xff000000.toInt(), mix(black, .08f)), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
                p.alpha = alpha
            }
        }
        c.drawRoundRect(r, radius, radius, p)
        val half = density * .5f
        p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE; p.strokeWidth = density
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, if (light) 0x99ffffff.toInt() else 0x4dffffff, if (light) 0x1f000000 else 0x12ffffff, Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(r.left + half, r.top + half, r.right - half, r.bottom - half), radius - half, radius - half, p)
        p.reset(); p.isAntiAlias = true
        return true
    }
}
