package com.lockstudio.depth

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Which part of a wallpaper fills the screen. [x] and [y] run from -1 to 1: the picture as far left or up as it
 * goes, centred, and as far right or down as it goes. The screen is always covered.
 */
internal data class Framing(val zoom: Float = 1f, val x: Float = 0f, val y: Float = 0f) {
    /** Screen pixels per picture pixel. */
    fun scale(imageWidth: Int, imageHeight: Int, width: Float, height: Float) = max(width / imageWidth, height / imageHeight) * zoom

    companion object {
        const val MAX_ZOOM = 4f
        val CENTRED = Framing()

        /** Left or top edge of a picture of [size] on a screen of [screen], keeping [margin] covered beyond both ends. */
        fun start(screen: Float, size: Float, pan: Float, margin: Float = 0f) =
            (screen - size) / 2f + pan * room(screen, size, margin)

        /** How far the picture can move to either side of the centre. */
        fun room(screen: Float, size: Float, margin: Float = 0f) = max(0f, (size - screen) / 2f - margin)

        /** The opposite of [start]. */
        fun pan(screen: Float, size: Float, start: Float): Float {
            val room = room(screen, size)
            return if (room < .5f) 0f else ((start - (screen - size) / 2f) / room).coerceIn(-1f, 1f)
        }
    }
}

/** Remembers how each loaded wallpaper is framed, so that everything drawn from it lines up. */
internal object WallpaperFrame {
    private const val ZOOM = "wallpaper_frame_zoom"
    private const val X = "wallpaper_frame_x"
    private const val Y = "wallpaper_frame_y"
    /** Wallpaper profiles carry these. */
    val keys = listOf(ZOOM, X, Y)

    // Album covers, video frames and samples are never listed here, so they stay centred.
    private val framed = WeakHashMap<Bitmap, Framing>()

    fun read(p: SharedPreferences) = Framing(
        (p.getInt(ZOOM, 1000) / 1000f).coerceIn(1f, Framing.MAX_ZOOM),
        (p.getInt(X, 0) / 1000f).coerceIn(-1f, 1f),
        (p.getInt(Y, 0) / 1000f).coerceIn(-1f, 1f))

    fun write(edit: SharedPreferences.Editor, frame: Framing): SharedPreferences.Editor =
        edit.putInt(ZOOM, (frame.zoom * 1000).roundToInt()).putInt(X, (frame.x * 1000).roundToInt()).putInt(Y, (frame.y * 1000).roundToInt())

    fun clear(p: SharedPreferences) = p.edit().apply { keys.forEach { remove(it) } }.apply()

    fun of(image: Bitmap?): Framing = if (image == null) Framing.CENTRED else synchronized(framed) { framed[image] } ?: Framing.CENTRED

    fun set(image: Bitmap, frame: Framing) {
        synchronized(framed) { framed[image] = frame }
    }

    fun set(layers: DepthStore.Layers, frame: Framing) {
        for (image in listOfNotNull(layers.background, layers.foreground, layers.scene, layers.portrait, layers.spatial,
            layers.focus, layers.human, layers.editedMask, layers.sharp)) set(image, frame)
    }

    /** Where the whole picture lies on the screen; most of it may be outside. */
    fun place(out: RectF, image: Bitmap, frame: Framing, width: Float, height: Float, margin: Float = 0f, wake: Float = 1f) {
        val scale = max((width + margin * 2f) / image.width, (height + margin * 2f) / image.height) * frame.zoom
        val w = image.width * scale
        val h = image.height * scale
        val left = Framing.start(width, w, frame.x, margin)
        val top = Framing.start(height, h, frame.y, margin)
        // The wake zoom grows from the middle of the screen, whatever part of the picture is there.
        out.set(width / 2f + (left - width / 2f) * wake, height / 2f + (top - height / 2f) * wake,
            width / 2f + (left + w - width / 2f) * wake, height / 2f + (top + h - height / 2f) * wake)
    }

    /** Saves the frame and lets every loaded copy of the wallpaper pick it up. Returns the new revision. */
    fun save(p: SharedPreferences, frame: Framing): Long {
        val old = p.getLong("revision", 0L)
        val now = max(System.currentTimeMillis(), old + 1)
        val edit = write(p.edit(), frame).putLong("revision", now)
        // A contour painted by hand belongs to the picture, which has not changed.
        if (p.getLong("scenic_depth_revision", -1L) == old) edit.putLong("scenic_depth_revision", now)
        edit.apply()
        return now
    }

    private fun t(c: Context, ms: String, en: String) = if (StudioLocale.ms(c)) ms else en

    fun title(c: Context) = t(c, "Laras kedudukan wallpaper", "Adjust wallpaper position")

    fun status(c: Context): String {
        val frame = read(DepthStore.prefs(c))
        return if (frame == Framing.CENTRED) t(c, "Crop, zoom, gerak kiri dan kanan", "Crop, zoom, move left and right")
        else "Zoom " + (frame.zoom * 100).roundToInt() + "%" + when {
            frame.x < -.02f -> t(c, " · gambar ke kiri", " · picture to the left")
            frame.x > .02f -> t(c, " · gambar ke kanan", " · picture to the right")
            else -> t(c, " · tengah", " · centred")
        }
    }

    /** Drag, pinch or use the sliders on the real lock screen. [saved] gets the new wallpaper revision. */
    fun show(a: Activity, layers: DepthStore.Layers?, saved: (Long) -> Unit): Dialog? {
        if (layers == null) {
            Toast.makeText(a, t(a, "Pilih wallpaper dahulu", "Choose a wallpaper first"), Toast.LENGTH_SHORT).show()
            return null
        }
        val p = DepthStore.prefs(a)
        val original = read(p)
        val dialog = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val screen = studioScreenSize(a)
        val lock = StudioScreenPreview(a) { layers }
        val surface = FrameSurface(a, layers, original)

        val hint = TextView(a).apply { textSize = 13f; gravity = Gravity.CENTER; setTextColor(FlowUi.muted(a)) }
        val panel = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = FlowUi.shape(a, FlowUi.sheet(a), 24)
            setPadding(FlowUi.dp(a, 16), FlowUi.dp(a, 12), FlowUi.dp(a, 16), FlowUi.dp(a, 12))
            addView(hint, LinearLayout.LayoutParams(-1, -2))
        }
        fun slider(title: String, steps: Int, change: (Int) -> Unit): SeekBar {
            val bar = SeekBar(a).apply {
                max = steps
                contentDescription = title
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) { if (fromUser) change(value) }
                    override fun onStartTrackingTouch(bar: SeekBar?) { surface.moving = true }
                    override fun onStopTrackingTouch(bar: SeekBar?) { surface.moving = false }
                })
            }
            panel.addView(LinearLayout(a).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(a).apply { text = title; textSize = 13f; setTextColor(FlowUi.ink(a)) }, LinearLayout.LayoutParams(FlowUi.dp(a, 96), -2))
                addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, FlowUi.dp(a, 46)))
            return bar
        }
        val zoom = slider("Zoom", ZOOM_STEPS) { surface.zoomTo(1f + it / 100f, screen.x / 2f, screen.y / 2f) }
        val across = slider(t(a, "Kiri / kanan", "Left / right"), 200) { surface.change(surface.frame.copy(x = snap(it))) }
        val down = slider(t(a, "Atas / bawah", "Up / down"), 200) { surface.change(surface.frame.copy(y = snap(it))) }

        surface.changed = {
            val frame = surface.frame
            set(layers, frame)
            zoom.progress = ((frame.zoom - 1f) * 100).roundToInt()
            across.progress = ((frame.x + 1f) * 100).roundToInt()
            down.progress = ((frame.y + 1f) * 100).roundToInt()
            for ((bar, room) in listOf(across to surface.roomAcross, down to surface.roomDown)) {
                bar.isEnabled = room
                (bar.parent as View).alpha = if (room) 1f else .4f
            }
            hint.text = if (surface.roomAcross) t(a, "Seret gambar untuk gerakkan, cubit untuk zoom.", "Drag the picture to move it, pinch to zoom.")
                else t(a, "Lebar gambar ni sama dengan skrin. Zoom dulu, baru boleh gerak kiri dan kanan.",
                    "This picture is exactly as wide as the screen. Zoom in first to move it left and right.")
            lock.invalidate()
        }
        // Only the picture follows the finger; fitting the clock to it again on every step would stutter.
        surface.held = { moving -> lock.visibility = if (moving) View.INVISIBLE else View.VISIBLE }

        var done = false
        fun button(title: String, accent: Boolean, action: () -> Unit) = Button(a).apply {
            text = title
            isAllCaps = false
            maxLines = 1
            background = a.getDrawable(if (accent) R.drawable.flow_button_accent else R.drawable.flow_button_quiet)
            if (accent) setTextColor(FlowUi.onAccent(a))
            setOnClickListener { action() }
        }
        panel.addView(LinearLayout(a).apply {
            fun add(view: View) = addView(view, LinearLayout.LayoutParams(0, FlowUi.dp(a, 48), 1f).apply { setMargins(FlowUi.dp(a, 4), 0, FlowUi.dp(a, 4), 0) })
            add(button(t(a, "Batal", "Cancel"), false) { dialog.dismiss() })
            add(button(t(a, "Tengah", "Centre"), false) { surface.change(Framing.CENTRED) })
            add(button(t(a, "Simpan", "Save"), true) {
                done = true
                if (surface.frame != original) {
                    val revision = save(p, surface.frame)
                    saved(revision)
                    AliveUnlock.reframed(a)
                }
                dialog.dismiss()
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = FlowUi.dp(a, 8) })

        val stage = StudioScreenFrame(a).apply {
            addView(FrameLayout(a).apply {
                addView(surface, FrameLayout.LayoutParams(-1, -1))
                addView(lock, FrameLayout.LayoutParams(-1, -1))
            })
        }
        dialog.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(FlowUi.background(a))
            val gap = FlowUi.dp(a, 12)
            setPadding(gap, gap, gap, gap)
            addView(stage, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = gap })
            addView(panel, LinearLayout.LayoutParams(-1, -2))
        }, ViewGroup.LayoutParams(-1, -1))
        // Back and Cancel: the loaded pictures return to the saved frame.
        dialog.setOnDismissListener { if (!done) { set(layers, original); a.window.decorView.invalidate() } }
        surface.changed()
        dialog.show()
        return dialog
    }

    private const val ZOOM_STEPS = ((Framing.MAX_ZOOM - 1f) * 100).toInt()
    /** The middle is easy to hit again. */
    private fun snap(step: Int) = if (step in 96..104) 0f else step / 100f - 1f
}

/** The plain picture at the size of the screen, moved by touch. The lock screen above it lets touches through. */
@SuppressLint("ViewConstructor")
internal class FrameSurface(context: Context, layers: DepthStore.Layers, frame: Framing) : View(context) {
    private val basic = if (DepthStore.prefs(context).getBoolean("portrait_enabled", false)) layers.portrait ?: layers.background else layers.background
    private val sharp = layers.sharp?.takeIf { basic === layers.background }
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = WallpaperFilterStudio.filter(DepthStore.prefs(context)) }
    private val lines = Paint().apply { color = 0x66ffffff; strokeWidth = resources.displayMetrics.density }
    private val dest = RectF()
    private val screen = studioScreenSize(context)

    var frame = frame
        private set
    var changed: () -> Unit = {}
    var held: (Boolean) -> Unit = {}
    var moving = false
        set(value) {
            if (field == value) return
            field = value
            held(value)
            invalidate()
        }

    private fun size(zoom: Float): Pair<Float, Float> {
        val scale = Framing(zoom).scale(basic.width, basic.height, screen.x.toFloat(), screen.y.toFloat())
        return basic.width * scale to basic.height * scale
    }
    val roomAcross get() = Framing.room(screen.x.toFloat(), size(frame.zoom).first) >= 1f
    val roomDown get() = Framing.room(screen.y.toFloat(), size(frame.zoom).second) >= 1f

    fun change(next: Framing) {
        frame = next
        changed()
        invalidate()
    }

    /** Keeps the part of the picture under ([focusX], [focusY]) where it is, as far as the edges allow. */
    fun zoomTo(zoom: Float, focusX: Float, focusY: Float) {
        val next = zoom.coerceIn(1f, Framing.MAX_ZOOM)
        val ratio = next / frame.zoom
        val (oldWidth, oldHeight) = size(frame.zoom)
        val (width, height) = size(next)
        val left = Framing.start(screen.x.toFloat(), oldWidth, frame.x)
        val top = Framing.start(screen.y.toFloat(), oldHeight, frame.y)
        change(Framing(next, Framing.pan(screen.x.toFloat(), width, focusX - (focusX - left) * ratio),
            Framing.pan(screen.y.toFloat(), height, focusY - (focusY - top) * ratio)))
    }

    private fun move(dx: Float, dy: Float) {
        val (width, height) = size(frame.zoom)
        change(frame.copy(x = Framing.pan(screen.x.toFloat(), width, Framing.start(screen.x.toFloat(), width, frame.x) + dx),
            y = Framing.pan(screen.y.toFloat(), height, Framing.start(screen.y.toFloat(), height, frame.y) + dy)))
    }

    private val pinch = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            zoomTo(frame.zoom * detector.scaleFactor, detector.focusX, detector.focusY)
            return true
        }
    })
    private var fingers = 0
    private var lastX = 0f
    private var lastY = 0f

    @SuppressLint("ClickableViewAccessibility") // The sliders below do the same without touch gestures.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        pinch.onTouchEvent(event)
        // The middle of the fingers that stay down. A finger more or less must not make the picture jump.
        var x = 0f
        var y = 0f
        var count = 0
        for (i in 0 until event.pointerCount) {
            if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && i == event.actionIndex) continue
            x += event.getX(i)
            y += event.getY(i)
            count++
        }
        x /= count
        y /= count
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> moving = true
            MotionEvent.ACTION_MOVE -> if (count == fingers) move(x - lastX, y - lastY)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> moving = false
        }
        fingers = count
        lastX = x
        lastY = y
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        WallpaperFrame.place(dest, basic, frame, w, h)
        canvas.save()
        canvas.clipRect(0f, 0f, w, h)
        canvas.drawBitmap(sharp?.takeIf { !it.isRecycled && (canvas.isHardwareAccelerated || it.config != Bitmap.Config.HARDWARE) } ?: basic, null, dest, paint)
        if (moving) for (i in 1..2) {
            canvas.drawLine(w * i / 3f, 0f, w * i / 3f, h, lines)
            canvas.drawLine(0f, h * i / 3f, w, h * i / 3f, lines)
        }
        canvas.restore()
    }
}
