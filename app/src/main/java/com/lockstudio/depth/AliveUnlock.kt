package com.lockstudio.depth

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.WallpaperManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Timing and framing of the effect, free of Android APIs for JVM tests. */
internal object AlivePolicy {
    const val DURATION = 700L
    /** Then the lock screen fades into the Home screen wallpaper. */
    const val FADE = 200L
    /** How long the second picture stays at most for Android to report that its own lock screen is gone. */
    const val PATIENCE = 1500L
    /** What the Home screen wallpaper gets to appear behind the picture before it fades. */
    const val SETTLE = 250L

    /** When to fade, counted from the start: after the effect, and not before the wallpaper is ready. */
    fun fadeAt(opened: Long) = max(DURATION + 60L, opened + SETTLE)

    /** How much of the second picture shows: a soft start, like a lamp warming up, and a soft end. */
    fun glow(elapsed: Long): Float {
        val t = (elapsed.toFloat() / DURATION).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** The centred part of a picture that has the wanted shape: left, top, right, bottom. */
    fun crop(width: Int, height: Int, shapeWidth: Int, shapeHeight: Int): IntArray {
        val scale = min(width.toDouble() / shapeWidth, height.toDouble() / shapeHeight)
        val w = (shapeWidth * scale).roundToInt().coerceIn(1, width)
        val h = (shapeHeight * scale).roundToInt().coerceIn(1, height)
        val left = (width - w) / 2
        val top = (height - h) / 2
        return intArrayOf(left, top, left + w, top + h)
    }
}

/**
 * A second picture of the same scene, such as a car with its lights on, that the lock screen blends into
 * once Android has unlocked the phone. It is stored next to the wallpaper it belongs to.
 */
internal object AliveUnlock {
    const val REQUEST = 9281
    /** A new wallpaper starts without one, because it would show another scene. */
    const val FILE = "lit.jpg"

    private fun t(c: Context, ms: String, en: String) = if (StudioLocale.ms(c)) ms else en
    private fun say(c: Context, ms: String, en: String) = Toast.makeText(c, t(c, ms, en), Toast.LENGTH_LONG).show()

    private fun file(c: Context) = DepthStore.activeDirectory(c)?.let { File(it, FILE) }?.takeIf { it.isFile }
    fun has(c: Context) = runCatching { file(c) != null }.getOrDefault(false)
    fun wanted(c: Context) = LockEffects.on(c, LockEffects.ALIVE) && has(c)
    fun allowed(c: Context) = LockEffects.on(c, LockEffects.ALIVE) && IntelligentStudio.motion(c) && !LockPerformance.constrained(c)

    // ---- Pictures ----

    /** Off the main thread. No larger than the screen needs. */
    fun load(c: Context, software: Boolean = false): Bitmap? = try {
        DepthStore.withActiveLayers(c) { directory ->
            val file = directory?.let { File(it, FILE) }?.takeIf { it.isFile } ?: return@withActiveLayers null
            val screen = studioScreenSize(c)
            val frame = WallpaperFrame.read(DepthStore.prefs(c))
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                if (software) decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = frame.scale(info.size.width, info.size.height, screen.x.toFloat(), screen.y.toFloat())
                if (scale < 1f) decoder.setTargetSize(max(1, (info.size.width * scale).roundToInt()), max(1, (info.size.height * scale).roundToInt()))
            }.also { WallpaperFrame.set(it, frame) }
        }
    } catch (error: Throwable) {
        Log.w("AliveUnlock", "Second picture unavailable", error)
        null
    }

    enum class Saved { SAME_SHAPE, CROPPED, NO_WALLPAPER }

    /** Off the main thread. The picture gets the shape of the wallpaper, so that both are framed alike. */
    fun save(c: Context, uri: Uri): Saved {
        val edge = PhotoQuality.level(c).edge
        val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            if (max(info.size.width, info.size.height) > edge) {
                val (width, height) = PhotoQuality.target(info.size.width, info.size.height, edge)
                decoder.setTargetSize(width, height)
            }
        }
        if (DepthStore.activeDirectory(c) == null) DepthStore.load(c)?.let { DepthStore.ensurePngLayers(c, it) }
        return DepthStore.withActiveLayers(c) { directory ->
            if (directory == null) return@withActiveLayers Saved.NO_WALLPAPER
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(File(directory, "background.png").path, size)
            check(size.outWidth > 0 && size.outHeight > 0)
            val same = PhotoQuality.sameShape(picture.width, picture.height, size.outWidth, size.outHeight)
            val part = File(directory, "lit-" + UUID.randomUUID() + ".part")
            try {
                val (left, top, right, bottom) = AlivePolicy.crop(picture.width, picture.height, size.outWidth, size.outHeight)
                val framed = PhotoQuality.opaque(Bitmap.createBitmap(picture, left, top, right - left, bottom - top))
                FileOutputStream(part).use {
                    check(framed.compress(Bitmap.CompressFormat.JPEG, 95, it))
                    it.fd.sync()
                }
                check(part.renameTo(File(directory, FILE)))
            } finally {
                part.delete()
            }
            if (same) Saved.SAME_SHAPE else Saved.CROPPED
        }
    }

    /** Off the main thread. Cut to the screen, so that a launcher does not move or enlarge it. */
    fun setHome(c: Context) {
        val picture = checkNotNull(load(c, software = true))
        val screen = studioScreenSize(c)
        val home = Bitmap.createBitmap(min(screen.x, screen.y), max(screen.x, screen.y), Bitmap.Config.ARGB_8888)
        LitView.paint(Canvas(home), picture, home.width, home.height, 255)
        WallpaperManager.getInstance(c).setBitmap(home, null, true, WallpaperManager.FLAG_SYSTEM)
    }

    // ---- Settings ----

    fun status(c: Context) = when {
        !has(c) -> t(c, "Belum pilih gambar", "No picture chosen yet")
        !LockEffects.on(c, LockEffects.ALIVE) -> t(c, "Gambar ada, efek dimatikan", "Picture ready, effect is off")
        else -> t(c, "Gambar dah sedia", "Picture ready")
    }

    fun show(a: Activity, changed: () -> Unit) {
        if (!DepthStore.hasArtwork(a)) {
            say(a, "Pilih wallpaper lockscreen dahulu", "Choose a lock screen wallpaper first")
            return
        }
        if (!has(a)) {
            pick(a)
            return
        }
        AlertDialog.Builder(a).setTitle(t(a, "Gambar selepas unlock", "Picture after unlocking")).setItems(arrayOf(
            t(a, "Cuba efek", "Try the effect"),
            t(a, "Tukar gambar", "Change picture"),
            t(a, "Pasang di Home screen", "Set on the Home screen"),
            t(a, "Buang gambar", "Remove picture"))) { _, i ->
            when (i) {
                0 -> preview(a)
                1 -> pick(a)
                2 -> applyHome(a)
                3 -> {
                    DepthStore.withActiveLayers(a) { directory -> directory?.let { File(it, FILE).delete() } }
                    changed()
                }
            }
        }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun pick(a: Activity) {
        if (!PhotoPicker.open(a, PhotoPicker.IMAGE, REQUEST)) say(a, "Galeri tidak tersedia", "Gallery unavailable")
    }

    fun result(a: Activity, request: Int, result: Int, data: Intent?, changed: () -> Unit): Boolean {
        if (request != REQUEST) return false
        val uri = data?.data
        if (result != Activity.RESULT_OK || uri == null) return true
        val app = a.applicationContext
        Thread {
            val saved = try { save(app, uri) } catch (error: Throwable) {
                Log.w("AliveUnlock", "Second picture was not saved", error)
                null
            }
            if (saved == Saved.SAME_SHAPE || saved == Saved.CROPPED) DepthStore.prefs(app).edit().putBoolean(LockEffects.ALIVE, true).apply()
            a.runOnUiThread {
                if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                changed()
                when (saved) {
                    null -> say(a, "Gagal baca gambar", "Cannot read image")
                    Saved.NO_WALLPAPER -> say(a, "Pilih wallpaper lockscreen dahulu", "Choose a lock screen wallpaper first")
                    else -> offerHome(a, saved == Saved.CROPPED)
                }
            }
        }.start()
        return true
    }

    private fun offerHome(a: Activity, cropped: Boolean) {
        val shape = if (cropped) t(a,
            "Bentuk gambar ini tak sama dengan wallpaper lockscreen, jadi tepinya dipotong. Tekan Cuba efek untuk tengok sama ada kedudukannya sepadan.\n\n",
            "This picture has another shape than the lock screen wallpaper, so its edges were cut. Use Try the effect to see whether they line up.\n\n") else ""
        AlertDialog.Builder(a).setTitle(t(a, "Pasang di Home screen juga?", "Set it on the Home screen too?"))
            .setMessage(shape + t(a, "Efek nampak paling bagus bila Home screen guna gambar yang sama. Wallpaper Home screen sekarang akan diganti.",
                "The effect looks best when the Home screen has the same picture. This replaces your current Home screen wallpaper."))
            .setPositiveButton(t(a, "Pasang", "Set")) { _, _ -> applyHome(a) }
            .setNeutralButton(t(a, "Cuba efek", "Try the effect")) { _, _ -> preview(a) }
            .setNegativeButton(t(a, "Tak payah", "Not now"), null).show()
    }

    /** The lock screen picture was moved; the second one moves with it, but the Home screen has its own copy. */
    fun reframed(a: Activity) {
        if (!wanted(a)) return
        AlertDialog.Builder(a).setTitle(t(a, "Laras Home screen juga?", "Adjust the Home screen too?"))
            .setMessage(t(a, "Gambar selepas unlock dah ikut kedudukan baru. Pasang semula di Home screen supaya kedua-duanya sepadan. Wallpaper Home screen sekarang akan diganti.",
                "The picture after unlocking follows the new position. Set it on the Home screen again so that both line up. This replaces your current Home screen wallpaper."))
            .setPositiveButton(t(a, "Pasang", "Set")) { _, _ -> applyHome(a) }
            .setNegativeButton(t(a, "Tak payah", "Not now"), null).show()
    }

    private fun applyHome(a: Activity) {
        val app = a.applicationContext
        Thread {
            val done = try { setHome(app); true } catch (error: Throwable) {
                Log.w("AliveUnlock", "Home screen wallpaper was not changed", error)
                false
            }
            a.runOnUiThread {
                if (done) say(app, "Wallpaper Home screen dah dipasang", "Home screen wallpaper set")
                else say(app, "Android tak benarkan tukar wallpaper Home screen", "Android did not allow changing the Home screen wallpaper")
            }
        }.start()
    }

    /** The lock screen as it is, then the second picture, over and over until closed. */
    private fun preview(a: Activity) {
        val app = a.applicationContext
        Thread {
            val layers = DepthStore.load(app)
            val picture = load(app)
            a.runOnUiThread {
                if (a.isDestroyed || a.isFinishing) return@runOnUiThread
                if (layers == null || picture == null) {
                    say(a, "Gagal baca gambar", "Cannot read image")
                    return@runOnUiThread
                }
                val lit = LitView(a, picture)
                val dialog = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
                val again = object : Runnable {
                    override fun run() {
                        lit.start()
                        lit.postDelayed({ lit.reset() }, AlivePolicy.DURATION + 1500L)
                        lit.postDelayed(this, AlivePolicy.DURATION + 2700L)
                    }
                }
                dialog.setContentView(FrameLayout(a).apply {
                    addView(MultiStyleDepthClockView(a).apply { layerProvider = { layers } }, FrameLayout.LayoutParams(-1, -1))
                    addView(lit, FrameLayout.LayoutParams(-1, -1))
                    contentDescription = t(a, "Tekan untuk tutup", "Tap to close")
                    setOnClickListener { dialog.dismiss() }
                })
                dialog.window?.attributes = dialog.window?.attributes?.apply {
                    layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
                dialog.show()
                lit.postDelayed(again, 1200L)
                say(a, "Tekan skrin untuk tutup", "Tap the screen to close")
            }
        }.start()
    }
}

/** The second picture above the lock screen, framed like the wallpaper below it. Invisible until [start]. */
internal class LitView(context: Context, private val picture: Bitmap) : View(context) {
    private var from = -1L

    fun start() {
        from = SystemClock.uptimeMillis()
        invalidate()
    }

    fun reset() {
        from = -1L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (from < 0L) return
        val elapsed = SystemClock.uptimeMillis() - from
        paint(canvas, picture, width, height, (AlivePolicy.glow(elapsed) * 255f).roundToInt())
        if (elapsed < AlivePolicy.DURATION) postInvalidateOnAnimation()
    }

    companion object {
        fun paint(canvas: Canvas, picture: Bitmap, width: Int, height: Int, alpha: Int) {
            if (width <= 0 || height <= 0 || alpha <= 0) return
            val place = RectF()
            WallpaperFrame.place(place, picture, WallpaperFrame.of(picture), width.toFloat(), height.toFloat())
            canvas.drawBitmap(picture, null, place,
                Paint(Paint.FILTER_BITMAP_FLAG).apply { this.alpha = alpha })
        }
    }
}
