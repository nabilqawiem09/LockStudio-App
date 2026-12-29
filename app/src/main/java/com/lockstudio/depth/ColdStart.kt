package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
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
    /** How far the background thread is with reading the wallpaper. */
    const val NOT_STARTED = 0
    const val READING = 1
    const val CLOCK_READ = 2
    const val ALL_READ = 3
    /** Waits this long for the reading to begin, and longer for it to end: a frame that needs it earlier would hang. */
    const val PATIENCE_MS = 1500L
    const val READING_MS = 10_000L

    /** Drawing calls that a frame may add. A graphics card that keeps up gets more at a time. */
    const val ROOM = 3
    const val QUICK_MS = 60L
    fun room(last: Int, tookMs: Long) = (if (tookMs < QUICK_MS) last * 4 else last + last / 2).coerceAtMost(10_000)

    fun next(step: Int, read: Int, waitedMs: Long): Int {
        val needed = when (step) { PICTURE -> CLOCK_READ; CLOCK -> ALL_READ; else -> NOT_STARTED }
        val patience = if (read == NOT_STARTED) PATIENCE_MS else READING_MS
        return if (read < needed && waitedMs < patience) step else (step + 1).coerceAtMost(ALL)
    }
}

/**
 * A new process has to build every drawing program of the graphics card. Doing so for the whole lock screen in one frame
 * holds the main thread until all are ready, and touches wait. So the first lock screen of a process is drawn in a few
 * frames: the wallpaper at once, then the clock, then the controls, each a few drawing calls at a time. Each frame waits until the one before it is on the
 * screen, because the main thread hangs when it hands over a frame while the last one is still being drawn.
 * All later lock screens are drawn whole.
 */
internal object ColdStart {
    @Volatile private var step = ColdStartPolicy.PICTURE
    /** This process has not shown a whole lock screen yet. */
    val pending get() = step < ColdStartPolicy.ALL
    private var firstAt = 0L
    @Volatile private var read = ColdStartPolicy.NOT_STARTED
    private const val COMMIT_MS = 3000L
    private var asked = WeakReference<View>(null)
    private var ask = 0
    private var asking = false
    private var drawn = false
    // Drawing calls that the last whole part had, how many may be added to them, and whether that was too few.
    private var calls = 0
    private var room = ColdStartPolicy.ROOM
    private var cut = false
    private val place = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    /** Main thread. [controls] gets the last part that may be drawn. */
    fun draw(canvas: Canvas, view: View, layers: DepthStore.Layers?, clock: (Canvas) -> Unit, controls: (Canvas, Int) -> Unit) {
        if (step >= ColdStartPolicy.ALL || !canvas.isHardwareAccelerated || view.width <= 0 || view.height <= 0) {
            clock(canvas)
            controls(canvas, ColdStartPolicy.ALL)
            return
        }
        drawn = true
        val now = SystemClock.uptimeMillis()
        if (firstAt == 0L) firstAt = now
        if (step == ColdStartPolicy.PICTURE) picture(canvas, view, layers) else {
            val staged = StagedCanvas(canvas, calls + room)
            clock(staged)
            if (step >= ColdStartPolicy.BUTTONS) controls(staged, step)
            cut = staged.cut
            if (!cut) calls = staged.calls
        }
        if (asked.get() !== view) {
            asked = WeakReference(view)
            next(view, layers == null)
        }
    }

    /** True while [view] waits for its last frame: one drawn meanwhile would only hang the main thread behind it. */
    fun holds(view: View) = step < ColdStartPolicy.ALL && !asking && asked.get() === view

    /** Draws once more, and goes on to the next part when that frame is on the screen. */
    private fun next(view: View, empty: Boolean) {
        val number = ++ask
        val began = SystemClock.uptimeMillis()
        drawn = false
        val done = Runnable {
            if (number == ask && !drawn) {
                // Nothing is drawn while the screen is off. The next frame starts the waiting again.
                asked = WeakReference(null)
                view.invalidate()
            } else if (number == ask && step < ColdStartPolicy.ALL) {
                val now = SystemClock.uptimeMillis()
                room = ColdStartPolicy.room(room, now - began)
                if (!cut) step = ColdStartPolicy.next(step, if (empty) ColdStartPolicy.ALL_READ else read, now - firstAt)
                if (step < ColdStartPolicy.ALL) next(view, empty) else {
                    view.invalidate()
                    if (!empty && view.context is NativeLockActivity) Measured.coldStart(view.context, now - firstAt) // [BARU]
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            view.viewTreeObserver.registerFrameCommitCallback { view.post(done) }
            view.postDelayed(done, COMMIT_MS) // A frame can be dropped without a word.
        } else view.postDelayed(done, 32L)
        asking = true
        view.invalidate()
        asking = false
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
        if (read == ColdStartPolicy.NOT_STARTED) read = ColdStartPolicy.READING
        try {
            if (SafeMode.reduced) return
            val prefs = DepthStore.prefs(context)
            val reader = DepthReadability()
            if (MultiStyleDepthClockView.depthMode(prefs) == MultiStyleDepthClockView.DepthMode.AQUATIC) AquaticRenderer.read(layers.background)
            if (prefs.getBoolean("depth", true)) {
                val source = if (MultiStyleDepthClockView.depthMode(prefs) == MultiStyleDepthClockView.DepthMode.AQUATIC) "auto" else DepthMaskStudio.mode(prefs, layers)
                DepthMaskStudio.prepare(DepthMaskStudio.resolve(prefs, layers, reader, source), reader, source, prefs.getBoolean("smart_depth_protection", true))
            }
            read = maxOf(read, ColdStartPolicy.CLOCK_READ)
            val metrics = context.resources.displayMetrics
            LiquidCardGlass.read(context, shown(context, layers), metrics.widthPixels.toFloat(), metrics.heightPixels.toFloat())
        } catch (error: Throwable) {
            // The frame that needs it reads it again.
            Log.w("LockStudioNative", "Wallpaper could not be read early", error)
        } finally {
            read = ColdStartPolicy.ALL_READ
            Log.i("LockStudioNative", "Wallpaper read in ${SystemClock.uptimeMillis() - started} ms")
        }
    }
}
