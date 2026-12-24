package com.lockstudio.depth

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.PowerManager
import android.os.SystemClock
import android.view.View

/**
 * The authentication shortcut's fingerprint: one plain line icon for every depth mode, with a soft ring
 * when it is touched. Decorative only: no biometric input, sensor control, or simulated authentication.
 */
internal class FingerprintEffects(private val context: Context) {
    companion object {
        /** Half the icon's height, in dp. */
        const val HALF = 24f
        private const val PRESS = 380L
    }

    private val density = context.resources.displayMetrics.density
    private val power = context.getSystemService(PowerManager::class.java)
    private var pressed = -1L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val print = Path().apply {
        for (line in FingerprintRidges.lines) {
            moveTo(line[0], line[1])
            for (i in 2 until line.size step 2) lineTo(line[i], line[i + 1])
        }
    }

    fun reset() { pressed = -1L }

    fun press(view: View) {
        if (!IntelligentStudio.motion(context) || LockPerformance.constrained(context) || !power.isInteractive) return
        pressed = SystemClock.uptimeMillis()
        view.invalidate()
    }

    fun draw(canvas: Canvas, view: View, cx: Float, cy: Float) {
        val age = SystemClock.uptimeMillis() - pressed
        val moving = pressed >= 0L && age in 0L until PRESS
        render(canvas, cx, cy, if (moving) age.toFloat() / PRESS else 1f)
        if (moving) requestStudioAnimationFrame(view)
    }

    /** [t] runs from 0 at the touch to 1 at rest. */
    internal fun render(canvas: Canvas, cx: Float, cy: Float, t: Float) {
        val half = HALF * density
        val saved = canvas.save()
        canvas.translate(cx, cy)
        if (t < 1f) {
            paint.strokeWidth = 1.5f * density
            paint.color = white(.55f * (1f - t))
            canvas.drawCircle(0f, 0f, (28f + 7f * t) * density, paint)
        }
        canvas.scale(half, half)
        // A faint dark edge keeps the thin lines readable on bright wallpapers.
        paint.strokeWidth = 2.9f * density / half
        paint.color = 0x38000000
        canvas.drawPath(print, paint)
        paint.strokeWidth = 1.9f * density / half
        paint.color = white(.94f)
        canvas.drawPath(print, paint)
        canvas.restoreToCount(saved)
    }

    private fun white(alpha: Float) = 0xffffff or ((alpha * 255f).toInt() shl 24)
}
