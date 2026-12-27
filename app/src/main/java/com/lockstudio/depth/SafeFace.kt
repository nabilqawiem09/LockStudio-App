package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.text.format.DateFormat
import android.view.View
import java.util.Date
import java.util.Locale

// [BARU] What the lock screen shows when the chosen look cannot be loaded or drawn.
// A plain clock keeps the lock screen, its gestures and unlocking available.
internal object SafeFace {
    private val reported = mutableSetOf<String>()

    fun drawSafely(canvas: Canvas, view: View, part: String, plainClock: Boolean, draw: () -> Unit) {
        val save = canvas.save()
        try {
            draw()
        } catch (error: Throwable) {
            canvas.restoreToCount(save)
            if (reported.add(part + error.javaClass.name)) {
                LockDiary.note("could not draw the $part")
                DiaryFormat.crash(error).take(8).forEach { LockDiary.note(it) }
            }
            if (plainClock) clock(canvas, view)
            return
        }
        canvas.restoreToCount(save)
    }

    /** Only the plain clock, for the strictest safe mode. */
    fun drawPlain(canvas: Canvas, view: View) = clock(canvas, view)

    private fun clock(canvas: Canvas, view: View) {
        val w = view.width.toFloat()
        val h = view.height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawColor(Color.rgb(15, 24, 43))
        val now = Date()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
        paint.textSize = w * .05f
        val pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "EEEEdMMMM")
        canvas.drawText(DateFormat.format(pattern, now).toString(), w / 2f, h * .16f, paint)
        paint.textSize = w * .22f
        canvas.drawText(DateFormat.getTimeFormat(view.context).format(now), w / 2f, h * .27f, paint)
    }

    // Second choice: the same picture at half size. Last choice: a plain background.
    fun artwork(context: Context): DepthStore.Layers? {
        val chosen = DepthStore.prefs(context).getLong("revision", 0L) > 0L || DepthStore.hasArtwork(context)
        if (!chosen) return null
        if (!SafeMode.plain) try {
            DepthStore.loadReduced(context)?.let { LockDiary.note("wallpaper loaded at half size"); return it }
        } catch (error: Throwable) {
            LockDiary.note("wallpaper failed: " + error.javaClass.simpleName)
        }
        return try {
            LockDiary.note("plain background used")
            val background = Bitmap.createBitmap(180, 400, Bitmap.Config.ARGB_8888)
            Canvas(background).drawPaint(Paint().apply {
                shader = LinearGradient(0f, 0f, 0f, 400f, Color.rgb(24, 38, 66), Color.rgb(8, 12, 22), Shader.TileMode.CLAMP)
            })
            DepthStore.Layers(background, Bitmap.createBitmap(180, 400, Bitmap.Config.ARGB_8888))
        } catch (error: Throwable) {
            null
        }
    }
}
