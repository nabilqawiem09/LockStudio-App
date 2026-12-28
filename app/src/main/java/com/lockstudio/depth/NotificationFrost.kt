package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import kotlin.math.sqrt

/** How frost changes the grey levels behind it, free of Android APIs for JVM tests. */
internal object FrostPolicy {
    /** Average level of the wallpaper from which light frost carries dark text. */
    const val DARK_TEXT_FROM = .55f

    /**
     * Grey levels behind the text end at [limit]: the brightest for white text, the darkest for dark text.
     * [dim] applies to the whole picture first and [lift] is a little light added at the end.
     */
    enum class Look(val limit: Float, val dim: Float, val lift: Float, val darkText: Boolean) {
        LIGHT(.42f, 1f, .05f, false),
        LIGHT_DARK_TEXT(.57f, 1f, 0f, true),
        DARK(.27f, .58f, .02f, false);

        /**
         * The level that wallpaper of [level] gets behind the glass. Levels that suit the text pass almost
         * unchanged, so the glass stays clear; only those that would hide it are eased towards the limit.
         * The shader in [NotificationFrost] applies the same curve.
         */
        fun of(level: Float) = if (darkText) 1f - ease(1f - level, 1f - limit) else ease(level * dim, limit - lift) + lift
    }

    private fun ease(level: Float, limit: Float): Float {
        val x = level / limit
        return level / sqrt(sqrt(1f + x * x * x * x))
    }

    fun look(light: Boolean, darkText: Boolean) = if (!light) Look.DARK else if (darkText) Look.LIGHT_DARK_TEXT else Look.LIGHT

    /** Without shaders the whole card is dimmed or raised evenly: a level c becomes c * first + second. */
    fun even(look: Look, darkest: Float, brightest: Float): Pair<Float, Float> {
        if (look.darkText) {
            val scale = ((1f - look.limit) / (1f - darkest).coerceAtLeast(.01f)).coerceAtMost(1f)
            return scale to 1f - scale
        }
        return ((look.limit - look.lift) / brightest.coerceAtLeast(.01f)).coerceAtMost(look.dim) to look.lift
    }
}

/** Clear frosted glass for the notification cards and everything that opens from them. Light or dark follows their theme. */
internal object NotificationFrost {
    const val KEY = "notification_frost_glass"

    /** Blur of the wallpaper behind the card; it leaves colours and soft shapes. */
    const val BLUR_DP = 15f
    private const val SATURATION = 1.25f
    private const val GRAIN = 96

    /** Whether the wallpaper last drawn is bright enough for dark text. Main thread only. */
    private var bright = true

    fun on(context: Context) = DepthStore.prefs(context).getBoolean(KEY, false)

    /** Reads the wallpaper behind the cards. Without one the cards are solid and keep the text of their theme. */
    fun backdrop(context: Context, image: Bitmap?, screenW: Float, screenH: Float) {
        if (!on(context)) return
        bright = if (image == null || image.isRecycled || screenW <= 0f || screenH <= 0f) true else {
            val dest = RectF()
            WallpaperFrame.place(dest, image, WallpaperFrame.of(image), screenW, screenH)
            BackdropLevels.average(image, dest, RectF(0f, screenH * .35f, screenW, screenH * .85f)) >= FrostPolicy.DARK_TEXT_FROM
        }
    }

    /** Light frost is clear, so its text follows the wallpaper: dark on a bright picture, otherwise white. */
    fun darkText(light: Boolean) = light && bright

    // Colours keep their hue: they are scaled to the new level, and only dark areas under dark text also need added light.
    private const val GLASS = """
        uniform shader photo;
        uniform float limit;
        uniform float dim;
        uniform float lift;
        uniform float darkText;
        uniform float saturation;
        float ease(float level, float top) {
            float x = level / top;
            return level / sqrt(sqrt(1.0 + x * x * x * x));
        }
        half4 main(float2 p) {
            const float3 weights = float3(0.2126, 0.7152, 0.0722);
            float3 rgb = float3(photo.eval(p).rgb);
            float gray = dot(rgb, weights);
            float level = darkText > 0.5 ? 1.0 - ease(1.0 - gray, 1.0 - limit) : ease(gray * dim, limit - lift) + lift;
            rgb = max(mix(float3(gray), rgb, saturation), 0.0) * min(level / max(gray, 0.01), 1.25);
            rgb = min(rgb, 1.0);
            rgb += level - dot(rgb, weights);
            return half4(half3(clamp(rgb, 0.0, 1.0)), 1.0);
        }
    """
    private var glass: RuntimeShader? = null
    private var glassFailed = false

    /** The blurred [photo] in this look, or null where only [colours] can be used. */
    fun shader(canvas: Canvas, photo: Shader, look: FrostPolicy.Look): Shader? {
        if (Build.VERSION.SDK_INT < 33 || !canvas.isHardwareAccelerated || glassFailed) return null
        return try {
            val shader = glass ?: RuntimeShader(GLASS).also { glass = it }
            shader.setInputShader("photo", photo)
            shader.setFloatUniform("limit", look.limit)
            shader.setFloatUniform("dim", look.dim)
            shader.setFloatUniform("lift", look.lift)
            shader.setFloatUniform("darkText", if (look.darkText) 1f else 0f)
            shader.setFloatUniform("saturation", SATURATION)
            shader
        } catch (e: Exception) {
            glassFailed = true
            glass = null
            Log.w("LockStudioOptics", "Frost shader unavailable; cards are toned evenly", e)
            null
        }
    }

    fun colours(look: FrostPolicy.Look, darkest: Float, brightest: Float) = ColorMatrix().apply {
        setSaturation(SATURATION)
        val (scale, added) = FrostPolicy.even(look, darkest, brightest)
        val lift = added * 255f
        postConcat(ColorMatrix(floatArrayOf(
            scale, 0f, 0f, 0f, lift,
            0f, scale, 0f, 0f, lift,
            0f, 0f, scale, 0f, lift,
            0f, 0f, 0f, 1f, 0f)))
    }

    /** Fine grain, like etched glass. It also hides colour steps in the wide blur. */
    val grain: BitmapShader by lazy {
        val random = java.util.Random(7)
        val pixels = IntArray(GRAIN * GRAIN) {
            val strength = random.nextInt(13)
            if (random.nextBoolean()) Color.argb(strength, 255, 255, 255) else Color.argb(strength, 0, 0, 0)
        }
        BitmapShader(Bitmap.createBitmap(pixels, GRAIN, GRAIN, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }
}
