package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color
import android.graphics.Shader

/** Milky glass for the notification cards and everything that opens from them. Light or dark follows their theme. */
internal object NotificationFrost {
    const val KEY = "notification_frost_glass"

    /** Blur of the wallpaper behind the card; it leaves colours but no shapes. */
    const val BLUR_DP = 22f
    const val SATURATION = 1.35f
    private const val LIGHT_TINT = .56f
    private const val DARK_TINT = .54f
    private const val GRAIN = 96

    fun on(context: Context) = DepthStore.prefs(context).getBoolean(KEY, false)

    /** Never clearer than frost should be, and denser where the text needs it. */
    fun tintAlpha(readable: Float, light: Boolean) = maxOf(readable, if (light) LIGHT_TINT else DARK_TINT)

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
