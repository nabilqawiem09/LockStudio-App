package com.lockstudio.depth

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.widget.Toast
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What the live weather draws and how the charging light moves, free of Android APIs for JVM tests. */
internal object ScenePolicy {
    enum class Sky { NONE, RAIN, STORM, SNOW, FOG }

    private const val FRESH = 3 * 3600_000L
    const val RISE = 1500L
    const val CHARGE_REST = 8000L
    const val WEATHER_REST = 20_000L
    private const val FADE = 1500L

    /** Open-Meteo weather codes; old readings show nothing. */
    fun sky(code: Int, age: Long): Sky = if (age !in 0L..FRESH) Sky.NONE else when (code) {
        in 51..67, in 80..82 -> Sky.RAIN
        in 95..99 -> Sky.STORM
        in 71..77, 85, 86 -> Sky.SNOW
        45, 48 -> Sky.FOG
        else -> Sky.NONE
    }

    /** Height of the light as a share of the screen; it stays below the clock even when full. */
    fun glow(percent: Int, elapsed: Long): Float =
        (.08f + .54f * percent.coerceIn(0, 100) / 100f) * ScreenMotionPolicy.progress(elapsed, RISE)

    /** 1 while moving, easing to 0 so that the picture comes to rest. */
    fun calm(elapsed: Long, rest: Long): Float = ((rest - elapsed).toFloat() / FADE).coerceIn(0f, 1f)

    /** A repeatable value in 0..1 for drop [index]. */
    fun scatter(index: Int, salt: Int): Float {
        var x = index * 374761393 + salt * 668265263
        x = (x xor (x ushr 13)) * 1274126177
        return ((x xor (x ushr 16)) and 0xffffff) / 16777216f
    }
}

/** Lets the user see each kind of weather without waiting for it. Never saved. */
internal object WeatherDemo {
    private const val LENGTH = 120_000L
    private var code = -1
    private var until = 0L

    fun current() = if (SystemClock.elapsedRealtime() < until) code else null

    fun choose(activity: Activity, changed: () -> Unit) {
        fun t(ms: String, en: String) = IntelligentStudio.t(activity, ms, en)
        val codes = listOf(63, 95, 45, 75)
        android.app.AlertDialog.Builder(activity).setTitle(t("Cuba cuaca", "Try the weather"))
            .setItems(arrayOf(t("Hujan", "Rain"), t("Ribut", "Storm"), t("Kabus", "Fog"), t("Salji", "Snow"))) { _, i ->
                code = codes[i]
                until = SystemClock.elapsedRealtime() + LENGTH
                changed()
                Toast.makeText(activity, t("Kunci skrin untuk lihat. Contoh ini tamat selepas 2 minit.",
                    "Lock the screen to see it. The sample ends after 2 minutes."), Toast.LENGTH_LONG).show()
            }.setNegativeButton(android.R.string.cancel, null).show()
    }
}

/** The charging light and the weather, both between the picture and its subject. */
internal class SceneEffects {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cut = Paint(Paint.FILTER_BITMAP_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val wave = Path()
    private val wash = Path()
    private val streaks = FloatArray(MAX_DROPS * 4)
    private val dots = FloatArray(MAX_DROPS * 2)
    private var startedAt = -1L
    private var chargingAt = -1L
    private var percent = -1
    private var percentReadAt = -10_000L
    private var weatherReadAt = -60_000L

    /** Milliseconds until the next frame is due, or null at rest. */
    var nextFrame: Long? = null
        private set

    fun restart() {
        startedAt = -1L
        chargingAt = -1L
        percentReadAt = -10_000L
    }

    private fun charge(context: Context, now: Long): Int {
        if (now - percentReadAt >= 1500L) {
            percentReadAt = now
            percent = SmartWidgets.chargingPercent(context)
        }
        if (percent < 0) chargingAt = -1L else if (chargingAt < 0L) chargingAt = now
        return percent
    }

    private fun sky(context: Context, now: Long): ScenePolicy.Sky {
        WeatherDemo.current()?.let { return ScenePolicy.sky(it, 0L) }
        if (now - weatherReadAt >= 60_000L) {
            weatherReadAt = now
            WidgetAutoData.refreshSaved(context)
        }
        val prefs = DepthStore.prefs(context)
        return ScenePolicy.sky(prefs.getInt("weather_code", -1), System.currentTimeMillis() - prefs.getLong("weather_cached_at", 0L))
    }

    /** Draws over the picture and leaves the subject untouched. [animate] false gives the resting state. */
    fun behindSubject(canvas: Canvas, context: Context, w: Float, h: Float, subject: Bitmap?, place: RectF?, animate: Boolean) {
        nextFrame = null
        val glowOn = LockEffects.on(context, LockEffects.CHARGE)
        val weatherOn = LockEffects.on(context, LockEffects.WEATHER)
        if (!glowOn && !weatherOn) return
        val now = SystemClock.uptimeMillis()
        if (startedAt < 0L) startedAt = now
        val level = if (glowOn) charge(context, now) else -1
        val sky = if (weatherOn) sky(context, now) else ScenePolicy.Sky.NONE
        if (level < 0 && sky == ScenePolicy.Sky.NONE) return
        val layer = canvas.saveLayer(0f, 0f, w, h, null)
        if (sky != ScenePolicy.Sky.NONE) weather(canvas, context, sky, w, h, now, animate)
        if (level >= 0) glow(canvas, context, level, w, h, now, animate)
        if (subject != null && !subject.isRecycled && place != null) canvas.drawBitmap(subject, null, place, cut)
        canvas.restoreToCount(layer)
    }

    private fun due(delay: Long) {
        nextFrame = min(nextFrame ?: delay, delay)
    }

    private fun glow(canvas: Canvas, context: Context, level: Int, w: Float, h: Float, now: Long, animate: Boolean) {
        val elapsed = if (animate) now - chargingAt else Long.MAX_VALUE / 2
        val height = ScenePolicy.glow(level, elapsed) * h
        val calm = ScenePolicy.calm(elapsed, ScenePolicy.CHARGE_REST)
        if (calm > 0f) due(if (elapsed < ScenePolicy.RISE) 0L else FRAME)
        val palette = WallpaperPalette.now
        val base = palette?.accent(false) ?: 0xffffb45e.toInt()
        fun tint(alpha: Int) = base and 0xffffff or (alpha shl 24)
        val top = h - height
        val swing = context.resources.displayMetrics.density * (5f + 5f * calm)
        val phase = (if (animate) elapsed.coerceAtMost(ScenePolicy.CHARGE_REST) else 0L) / 1000f
        wave.rewind()
        wash.rewind()
        for (i in 0..24) {
            val x = w * i / 24f
            val y = top + sin(i / 24f * 2f * PI.toFloat() * 1.2f + phase * 1.6f) * swing
            if (i == 0) wave.moveTo(x, y) else wave.lineTo(x, y)
        }
        wash.set(wave)
        wash.lineTo(w, h)
        wash.lineTo(0f, h)
        wash.close()
        // A soft halo above the edge, then the light itself.
        val halo = h * .11f
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, top - halo, 0f, top + swing, tint(0), tint(105), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, top - halo, w, top + swing, paint)
        paint.shader = LinearGradient(0f, top, 0f, h, tint(175), tint(95), Shader.TileMode.CLAMP)
        canvas.drawPath(wash, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = context.resources.displayMetrics.density * 1.6f
        paint.color = 0xccffffff.toInt()
        canvas.drawPath(wave, paint)
        paint.style = Paint.Style.FILL
        // Sparks rise through the light.
        for (i in 0 until 16) {
            val travel = (ScenePolicy.scatter(i, 3) + phase * (.05f + .06f * ScenePolicy.scatter(i, 4))) % 1f
            paint.color = 0xffffff or ((150f * sin(travel * PI.toFloat())).toInt() shl 24)
            canvas.drawCircle(w * ScenePolicy.scatter(i, 1), h - height * travel,
                context.resources.displayMetrics.density * (1.2f + 2f * ScenePolicy.scatter(i, 2)), paint)
        }
    }

    private fun weather(canvas: Canvas, context: Context, sky: ScenePolicy.Sky, w: Float, h: Float, now: Long, animate: Boolean) {
        val density = context.resources.displayMetrics.density
        val elapsed = if (animate) now - startedAt else 0L
        val calm = if (animate) ScenePolicy.calm(elapsed, ScenePolicy.WEATHER_REST) else 1f
        if (animate && calm > 0f) due(FRAME)
        val time = elapsed.coerceAtMost(ScenePolicy.WEATHER_REST) / 1000f
        val storm = sky == ScenePolicy.Sky.STORM
        // A cool veil, so that the drops also show on bright pictures.
        val veil = when (sky) {
            ScenePolicy.Sky.STORM -> 0x8a26323f.toInt()
            ScenePolicy.Sky.RAIN -> 0x62405064
            ScenePolicy.Sky.SNOW -> 0x46506478
            else -> 0x2a8896a4
        }
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, 0f, 0f, h, veil, veil and 0xffffff or ((Color.alpha(veil) * .55f).toInt() shl 24), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        when (sky) {
            ScenePolicy.Sky.RAIN, ScenePolicy.Sky.STORM -> {
                val slant = if (storm) .30f else .15f
                for (near in 0..1) {
                    val count = (if (storm) 110 else 75) / (near + 1)
                    val length = density * (if (near == 1) 34f else 20f)
                    for (i in 0 until count) {
                        val speed = (if (near == 1) 1.25f else .85f) * (.85f + .3f * ScenePolicy.scatter(i, 7 + near))
                        val fall = (ScenePolicy.scatter(i, 5 + near) + time * speed) % 1f
                        val y = fall * (h + length * 2f) - length
                        val x = ScenePolicy.scatter(i, 9 + near) * w * 1.3f - y * slant
                        streaks[i * 4] = x
                        streaks[i * 4 + 1] = y
                        streaks[i * 4 + 2] = x - length * slant
                        streaks[i * 4 + 3] = y + length
                    }
                    paint.strokeWidth = density * (if (near == 1) 1.5f else .9f)
                    paint.strokeCap = Paint.Cap.ROUND
                    paint.color = 0xe6f1ff or (((if (near == 1) 150f else 105f) * calm).toInt() shl 24)
                    canvas.drawLines(streaks, 0, count * 4, paint)
                }
            }
            ScenePolicy.Sky.SNOW -> for (near in 0..1) {
                val count = 60 / (near + 1)
                for (i in 0 until count) {
                    val fall = (ScenePolicy.scatter(i, 5 + near) + time * (.05f + .05f * near) * (.8f + .4f * ScenePolicy.scatter(i, 7))) % 1f
                    dots[i * 2] = w * ScenePolicy.scatter(i, 9 + near) + density * 14f * sin(time * .8f + i)
                    dots[i * 2 + 1] = fall * h * 1.04f - h * .02f
                }
                paint.strokeWidth = density * (if (near == 1) 6f else 3.4f)
                paint.strokeCap = Paint.Cap.ROUND
                paint.color = 0xffffff or ((if (near == 1) 225 else 170) shl 24)
                canvas.drawPoints(dots, 0, count * 2, paint)
            }
            else -> for (i in 0 until 5) {
                val y = h * (.16f + .17f * i)
                val tall = h * (.10f + .05f * ScenePolicy.scatter(i, 2))
                val drift = sin(time * .22f + i * 1.7f) * w * .12f
                val cx = w * (.2f + .6f * ScenePolicy.scatter(i, 1)) + drift
                paint.shader = android.graphics.RadialGradient(0f, 0f, 1f, 0x9cf2f5f8.toInt(), 0x00f2f5f8, Shader.TileMode.CLAMP)
                canvas.save()
                canvas.translate(cx, y)
                canvas.scale(w * .95f, tall)
                canvas.drawCircle(0f, 0f, 1f, paint)
                canvas.restore()
                paint.shader = null
            }
        }
    }

    /** Water drops on the clock, for rain and storms. */
    fun onClock(canvas: Canvas, context: Context, clock: RectF, w: Float, h: Float, subject: Bitmap?, place: RectF?, animate: Boolean) {
        if (clock.isEmpty || !LockEffects.on(context, LockEffects.WEATHER)) return
        val sky = sky(context, SystemClock.uptimeMillis())
        if (sky != ScenePolicy.Sky.RAIN && sky != ScenePolicy.Sky.STORM) return
        val density = context.resources.displayMetrics.density
        val time = if (animate) (SystemClock.uptimeMillis() - startedAt).coerceIn(0L, ScenePolicy.WEATHER_REST) / 1000f else 0f
        val layer = canvas.saveLayer(clock.left, clock.top, clock.right, clock.bottom, null)
        paint.style = Paint.Style.FILL
        paint.shader = null
        for (i in 0 until 44) {
            val r = density * (1.3f + 3.4f * ScenePolicy.scatter(i, 21) * ScenePolicy.scatter(i, 22))
            // A few heavy drops run down slowly.
            val slide = if (i % 9 == 0) time * .025f else 0f
            val x = clock.left + r + (clock.width() - 2f * r) * ScenePolicy.scatter(i, 23)
            val y = clock.top + r + (clock.height() - 2f * r) * ((ScenePolicy.scatter(i, 24) + slide) % 1f)
            paint.color = 0x4a1c2a38
            canvas.drawOval(x - r, y - r * 1.05f, x + r, y + r * 1.35f, paint)
            paint.color = 0x9cf4f9ff.toInt()
            canvas.drawOval(x - r * .86f, y - r * .95f, x + r * .86f, y + r * 1.08f, paint)
            paint.color = 0xf2ffffff.toInt()
            canvas.drawCircle(x - r * .32f, y - r * .38f, max(.6f, r * .26f), paint)
        }
        if (subject != null && !subject.isRecycled && place != null) canvas.drawBitmap(subject, null, place, cut)
        canvas.restoreToCount(layer)
    }

    companion object {
        private const val FRAME = 33L
        private const val MAX_DROPS = 110

        /** Large percentage above the fingerprint while the light is showing. */
        fun chargeText(context: Context, percent: Int): Pair<String, String> {
            val ms = StudioLocale.ms(context)
            if (percent >= 100) return "100%" to if (ms) "Penuh" else "Full"
            val left = context.getSystemService(android.os.BatteryManager::class.java)?.computeChargeTimeRemaining() ?: -1L
            val minutes = (left / 60_000L).toInt()
            val time = if (minutes >= 60) "${minutes / 60} ${if (ms) "jam" else "h"} ${minutes % 60} min" else "$minutes min"
            return "$percent%" to if (left < 60_000L) (if (ms) "Mengecas" else "Charging")
                else if (ms) "Penuh dalam $time" else "Full in $time"
        }
    }
}
