package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.util.Log
import android.view.View
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Remembers what was read from a picture for as long as the picture lives. Several renderers show the same wallpaper,
 * and a background thread can read it before the first of them draws. Whoever asks meanwhile waits for that result.
 */
internal class PictureCache<T> {
    // A result that is the picture itself would keep its own key alive, so only that fact is kept.
    private class Entry(val generation: Int, val other: WeakReference<Bitmap>?, val value: Any?, val itself: Boolean)
    private val entries = WeakHashMap<Bitmap, Entry>()

    /** [other] is a second picture that the result depends on. */
    @Suppress("UNCHECKED_CAST")
    @Synchronized
    fun get(picture: Bitmap, other: Bitmap? = null, read: () -> T): T {
        entries[picture]?.takeIf { it.generation == picture.generationId && it.other?.get() === other }
            ?.let { return (if (it.itself) picture else it.value) as T }
        val value = read()
        entries[picture] = Entry(picture.generationId, other?.let { WeakReference(it) }, value.takeIf { it !== picture }, value === picture)
        return value
    }
}

/** The order in which a new process draws its first lock screen, free of Android APIs for JVM tests. */
internal object ColdStartPolicy {
    const val PICTURE = 0
    const val CLOCK = 1
    const val BUTTONS = 2
    const val WIDGETS = 3
    const val CARDS = 4
    const val ALL = 5
    /** The clock does not wait longer than this for the wallpaper to be read. */
    const val PATIENCE_MS = 1500L

    fun next(step: Int, ready: Boolean, waitedMs: Long) = when {
        step == PICTURE && !ready && waitedMs < PATIENCE_MS -> PICTURE
        else -> (step + 1).coerceAtMost(ALL)
    }
}

/**
 * A new process has to build every drawing program of the graphics card. Doing so for the whole lock screen in one frame
 * holds the main thread until all are ready, and touches wait. So the first lock screen of a process is drawn in a few
 * frames: the wallpaper at once, then the clock, then the controls. All later ones are drawn whole.
 */
internal object ColdStart {
    @Volatile private var step = ColdStartPolicy.PICTURE
    /** This process has not shown a whole lock screen yet. */
    val pending get() = step < ColdStartPolicy.ALL
    private var firstAt = 0L
    @Volatile private var read = false
    private val place = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** Main thread. [controls] gets the last part that may be drawn. */
    fun draw(canvas: Canvas, view: View, layers: DepthStore.Layers?, clock: () -> Unit, controls: (Int) -> Unit) {
        if (step >= ColdStartPolicy.ALL || !canvas.isHardwareAccelerated || view.width <= 0 || view.height <= 0) {
            clock()
            controls(ColdStartPolicy.ALL)
            return
        }
        val now = SystemClock.uptimeMillis()
        if (firstAt == 0L) firstAt = now
        if (step == ColdStartPolicy.PICTURE) picture(canvas, view, layers) else {
            clock()
            if (step >= ColdStartPolicy.BUTTONS) controls(step)
        }
        step = ColdStartPolicy.next(step, read || layers == null, now - firstAt)
        view.postInvalidateOnAnimation()
    }

    private fun picture(canvas: Canvas, view: View, layers: DepthStore.Layers?) {
        canvas.drawColor(Color.rgb(15, 24, 43))
        val image = layers?.let { shown(view.context, it) }?.takeUnless { it.isRecycled } ?: return
        WallpaperFrame.place(place, image, WallpaperFrame.of(layers.background), view.width.toFloat(), view.height.toFloat())
        paint.colorFilter = WallpaperFilterStudio.filter(DepthStore.prefs(view.context))
        canvas.drawBitmap(image, null, place, paint)
    }

    private fun shown(context: Context, layers: DepthStore.Layers) =
        if (DepthStore.prefs(context).getBoolean("portrait_enabled", false)) layers.portrait ?: layers.background else layers.background

    /** Reads the wallpaper for the water line, the subject and the glass, so that no frame has to. Any thread but main. */
    fun read(context: Context, layers: DepthStore.Layers) {
        val started = SystemClock.uptimeMillis()
        try {
            if (SafeMode.reduced) return
            val prefs = DepthStore.prefs(context)
            val reader = DepthReadability()
            if (MultiStyleDepthClockView.depthMode(prefs) == MultiStyleDepthClockView.DepthMode.AQUATIC) AquaticRenderer.read(layers.background)
            if (prefs.getBoolean("depth", true)) {
                val source = if (MultiStyleDepthClockView.depthMode(prefs) == MultiStyleDepthClockView.DepthMode.AQUATIC) "auto" else DepthMaskStudio.mode(prefs, layers)
                DepthMaskStudio.prepare(DepthMaskStudio.resolve(prefs, layers, reader, source), reader, source, prefs.getBoolean("smart_depth_protection", true))
            }
            val metrics = context.resources.displayMetrics
            LiquidCardGlass.read(context, shown(context, layers), metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
        } catch (error: Throwable) {
            // The frame that needs it reads it again.
            Log.w("LockStudioNative", "Wallpaper could not be read early", error)
        } finally {
            read = true
            Log.i("LockStudioNative", "Wallpaper read in ${SystemClock.uptimeMillis() - started} ms")
        }
    }
}
