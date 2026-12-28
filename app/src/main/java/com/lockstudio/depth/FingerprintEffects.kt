package com.lockstudio.depth

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.PowerManager
import android.os.SystemClock
import android.view.View

/**
 * The authentication shortcut's fingerprint: one plain line icon for every depth mode. It is hidden until a
 * finger lands on or near the sensor, then appears with a soft ring and fades away after the finger lifts.
 * Decorative only: no biometric input, sensor control, or simulated authentication.
 */
internal class FingerprintEffects(private val context: Context) {
    companion object {
        /** Half the icon's height, in dp. */
        const val HALF = 24f
        private const val RING = 380L
        private const val APPEAR = 140L
        private const val FADE = 260L
        private const val SHORTEST = 1000L
        private const val LINGER = 600L

        /** When the icon starts to fade, or null while the finger is still down. */
        fun fadeAt(shown: Long, released: Long): Long? =
            if (released < 0L) null else maxOf(shown + SHORTEST, released + LINGER)

        /** How visible the icon is, from 0 to 1. Times are uptimes; negative means it has not happened. */
        fun visibility(now: Long, shown: Long, released: Long): Float {
            if (shown < 0L) return 0f
            val appeared = ((now - shown).toFloat() / APPEAR).coerceIn(0f, 1f)
            val fade = fadeAt(shown, released) ?: return appeared
            return minOf(appeared, 1f - ((now - fade).toFloat() / FADE).coerceIn(0f, 1f))
        }
    }

    private val density = context.resources.displayMetrics.density
    private val power = context.getSystemService(PowerManager::class.java)
    private var shown = -1L
    private var ring = -1L
    private var released = -1L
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

    fun reset() { shown = -1L; ring = -1L; released = -1L }

    fun press(view: View) {
        val now = SystemClock.uptimeMillis()
        // Touched again while still visible: stay, rather than appear from nothing.
        shown = now - (visibility(now, shown, released) * APPEAR).toLong()
        ring = now
        released = -1L
        view.invalidate()
    }

    fun release(view: View) {
        if (shown < 0L || released >= 0L) return
        released = SystemClock.uptimeMillis()
        view.invalidate()
    }

    fun draw(canvas: Canvas, view: View, cx: Float, cy: Float) {
        if (shown < 0L) return
        val now = SystemClock.uptimeMillis()
        val fade = fadeAt(shown, released)
        if (!power.isInteractive || (fade != null && now >= fade + FADE)) { reset(); return }
        val motion = IntelligentStudio.motion(context) && !LockPerformance.constrained(context)
        val visible = visibility(now, shown, released)
        val turn = if (motion) ((now - ring).toFloat() / RING).coerceIn(0f, 1f) else 1f
        render(canvas, cx, cy, turn, if (motion) visible else 1f)
        when {
            motion && (visible < 1f || turn < 1f) -> requestStudioAnimationFrame(view)
            fade != null -> requestStudioFrameIn(view, (if (motion) fade else fade + FADE) - now)
        }
    }

    /** [t] runs from 0 at the touch to 1 when the ring is gone; [visible] is the icon's opacity. */
    internal fun render(canvas: Canvas, cx: Float, cy: Float, t: Float, visible: Float) {
        val half = HALF * density
        val saved = canvas.save()
        canvas.translate(cx, cy)
        if (t < 1f) {
            paint.strokeWidth = 1.5f * density
            paint.color = white(.55f * (1f - t) * visible)
            canvas.drawCircle(0f, 0f, (28f + 7f * t) * density, paint)
        }
        val size = half * (.88f + .12f * visible)
        canvas.scale(size, size)
        // A faint dark edge keeps the thin lines readable on bright wallpapers.
        paint.strokeWidth = 2.9f * density / half
        paint.color = (0x38 * visible).toInt() shl 24
        canvas.drawPath(print, paint)
        paint.strokeWidth = 1.9f * density / half
        paint.color = white(.94f * visible)
        canvas.drawPath(print, paint)
        canvas.restoreToCount(saved)
    }

    private fun white(alpha: Float) = 0xffffff or ((alpha * 255f).toInt() shl 24)
}
