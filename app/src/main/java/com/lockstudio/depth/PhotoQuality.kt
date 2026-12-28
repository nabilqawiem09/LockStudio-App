package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Log
import android.view.WindowManager
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.util.UUID
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The picture shown on the lock screen in Full HD, 2K or 4K.
 *
 * Subject detection and every mask keep working on the smaller background.png. Only the picture
 * itself is large, so a higher level costs one bitmap instead of one per layer.
 */
internal object PhotoQuality {
    enum class Level(val label: String, val edge: Int) { FHD("Full HD", 1920), QHD("2K", 2560), UHD("4K", 3840) }

    const val KEY = "wallpaper_quality"
    /** The chosen picture, never enlarged, kept so that the level can be changed later. */
    const val SOURCE = "photo.jpg"
    /** The same picture at the chosen level. */
    const val SHARP = "sharp.jpg"
    /** The JPEG files that belong to a wallpaper, next to its PNG layers. */
    val files = listOf(SOURCE, SHARP, AliveUnlock.FILE)
    val MAX_EDGE = Level.UHD.edge

    /** Picture files waiting to be saved with the layers made from the same picture. */
    class Import(val directory: File, val sharp: Bitmap?)

    fun recommended(screenEdge: Int) = when {
        screenEdge <= Level.FHD.edge -> Level.FHD
        screenEdge <= 2700 -> Level.QHD
        else -> Level.UHD
    }

    fun recommended(c: Context): Level {
        val metrics = android.util.DisplayMetrics()
        @Suppress("DEPRECATION")
        (c.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return recommended(max(metrics.widthPixels, metrics.heightPixels))
    }

    fun level(c: Context): Level {
        val saved = DepthStore.prefs(c).getString(KEY, null)
        return Level.entries.firstOrNull { it.name == saved } ?: recommended(c)
    }

    fun target(width: Int, height: Int, edge: Int): Pair<Int, Int> {
        val scale = edge.toDouble() / max(width, height)
        return max(1, (width * scale).roundToInt()) to max(1, (height * scale).roundToInt())
    }

    fun sameShape(width: Int, height: Int, otherWidth: Int, otherHeight: Int) =
        abs(width.toFloat() / height / (otherWidth.toFloat() / otherHeight) - 1f) < .02f

    // ---- Making the files ----

    /** Null leaves the wallpaper at its basic size, for example when the memory is not enough. */
    fun import(c: Context, uri: Uri): Import? {
        val directory = File(c.cacheDir, "photo-import")
        return try {
            directory.deleteRecursively()
            check(directory.mkdirs())
            val picture = opaque(ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                if (max(info.size.width, info.size.height) > MAX_EDGE) {
                    val (width, height) = target(info.size.width, info.size.height, MAX_EDGE)
                    decoder.setTargetSize(width, height)
                }
            })
            write(picture, File(directory, SOURCE))
            write(resize(picture, level(c).edge), File(directory, SHARP))
            Import(directory, decode(File(directory, SHARP)))
        } catch (error: Throwable) {
            Log.w("PhotoQuality", "Large picture unavailable", error)
            directory.deleteRecursively()
            null
        }
    }

    // JPEG has no transparency; use the colour the lock screen has behind the picture.
    internal fun opaque(picture: Bitmap): Bitmap {
        if (!picture.hasAlpha()) return picture
        val out = Bitmap.createBitmap(picture.width, picture.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(Color.rgb(15, 24, 43)); drawBitmap(picture, 0f, 0f, null) }
        return out
    }

    private fun write(picture: Bitmap, file: File) = FileOutputStream(file).use {
        check(picture.compress(Bitmap.CompressFormat.JPEG, 95, it))
        it.fd.sync()
    }

    private fun resize(picture: Bitmap, edge: Int): Bitmap {
        val (width, height) = target(picture.width, picture.height, edge)
        if (width == picture.width && height == picture.height) return picture
        if (max(picture.width, picture.height) > edge) return Bitmap.createScaledBitmap(picture, width, height, true)
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        PhotoEnlarger.enlarge(picture.width, picture.height, width, height,
            { y, row -> picture.getPixels(row, 0, picture.width, 0, y, picture.width, 1) },
            { y, row -> out.setPixels(row, 0, width, 0, y, width, 1) })
        out.setHasAlpha(false)
        return out
    }

    // ---- Showing the picture ----

    private var shownKey = ""
    private var shown: WeakReference<Bitmap>? = null

    /** The lock screen, the wallpaper and the studio share one copy, held by the graphics memory. */
    @Synchronized
    fun load(directory: File, background: Bitmap): Bitmap? {
        val file = File(directory, SHARP)
        if (!file.isFile) return null
        val key = file.path + ":" + file.lastModified() + ":" + file.length()
        shown?.get()?.takeIf { shownKey == key && !it.isRecycled }?.let { return it }
        val picture = decode(file)?.takeIf { sameShape(it.width, it.height, background.width, background.height) } ?: return null
        shownKey = key
        shown = WeakReference(picture)
        return picture
    }

    private fun decode(file: File): Bitmap? = try {
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.HARDWARE })
    } catch (error: Throwable) {
        Log.w("PhotoQuality", "Large picture could not be loaded", error)
        null
    }

    /** Small previews keep the basic picture: shrinking a 4K one that far would only make it flicker. */
    fun drawable(canvas: Canvas, layers: DepthStore.Layers, width: Float, height: Float): Bitmap? = layers.sharp?.takeIf {
        !it.isRecycled && (canvas.isHardwareAccelerated || it.config != Bitmap.Config.HARDWARE) &&
            max(width, height) > max(layers.background.width, layers.background.height) * 1.02f
    }

    /** Where the portrait effect left the photo as it was, and the large picture may show instead. */
    fun detail(background: Bitmap, portrait: Bitmap?): Bitmap? = try {
        if (portrait == null || portrait.width != background.width || portrait.height != background.height) null else {
            val width = background.width
            val before = IntArray(width)
            val after = IntArray(width)
            val columns = (width + BLOCK - 1) / BLOCK
            val lines = (background.height + BLOCK - 1) / BLOCK
            val same = IntArray(columns * lines) { 255 }
            for (y in 0 until background.height) {
                background.getPixels(before, 0, width, 0, y, width, 1)
                portrait.getPixels(after, 0, width, 0, y, width, 1)
                for (x in 0 until width) {
                    val block = y / BLOCK * columns + x / BLOCK
                    same[block] = min(same[block], unchanged(before[x], after[x]))
                }
            }
            val mask = lowestAround(same, columns, lines)
            for (i in mask.indices) mask[i] = mask[i] shl 24
            Bitmap.createBitmap(mask, columns, lines, Bitmap.Config.ARGB_8888)
        }
    } catch (error: OutOfMemoryError) {
        null
    }

    // Single pixels that match by chance inside the blur must not show up as sharp dots.
    internal fun lowestAround(values: IntArray, columns: Int, lines: Int) = IntArray(values.size) { i ->
        var lowest = 255
        for (y in max(0, i / columns - 1)..min(lines - 1, i / columns + 1))
            for (x in max(0, i % columns - 1)..min(columns - 1, i % columns + 1)) lowest = min(lowest, values[y * columns + x])
        lowest
    }

    private const val BLOCK = 4

    internal fun unchanged(a: Int, b: Int): Int {
        val difference = abs((a shr 16 and 255) - (b shr 16 and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255)) + abs((a and 255) - (b and 255))
        return ((30 - difference) * 255 / 24).coerceIn(0, 255)
    }

    // ---- Changing the level ----

    private val failed = mutableSetOf<String>()

    private fun size(file: File): Pair<Int, Int>? {
        if (!file.isFile) return null
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return if (options.outWidth > 0 && options.outHeight > 0) options.outWidth to options.outHeight else null
    }

    // Wallpapers from before this feature only have the basic picture to start from.
    private fun source(directory: File) = File(directory, SOURCE).takeIf { it.isFile } ?: File(directory, "background.png")

    private fun outdated(c: Context, directory: File): Boolean {
        val (width, height) = size(source(directory)) ?: return false
        return size(File(directory, SHARP)) != target(width, height, level(c).edge)
    }

    /** Off the main thread. True when [refresh] has something to do. */
    fun pending(c: Context) = (listOfNotNull(DepthStore.activeDirectory(c)) + WallpaperProfiles.directories(c))
        .any { it.path + level(c) !in failed && outdated(c, it) }

    /** Brings the wallpaper in use and all profiles to the chosen level. True when the one in use changed. */
    @Synchronized
    fun refresh(c: Context): Boolean {
        val active = DepthStore.activeDirectory(c)
        var changed = false
        for (directory in listOfNotNull(active) + WallpaperProfiles.directories(c)) {
            val attempt = directory.path + level(c)
            if (attempt in failed || !outdated(c, directory)) continue
            val part = File(directory, "sharp-" + UUID.randomUUID() + ".part")
            try {
                val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                val picture = opaque(requireNotNull(BitmapFactory.decodeFile(source(directory).path, options)))
                write(resize(picture, level(c).edge), part)
                check(part.renameTo(File(directory, SHARP)))
                if (directory == active) changed = true
            } catch (error: Throwable) {
                Log.w("PhotoQuality", "Level not applied", error)
                failed += attempt
            } finally {
                part.delete()
            }
        }
        if (changed) {
            val p = DepthStore.prefs(c)
            val old = p.getLong("revision", 0L)
            val now = max(System.currentTimeMillis(), old + 1)
            val edit = p.edit().putLong("revision", now)
            if (p.getLong("scenic_depth_revision", -1L) == old) edit.putLong("scenic_depth_revision", now)
            edit.apply()
        }
        return changed
    }
}

/** Enlarges a picture row by row, so that a 4K result needs no second full copy in memory. */
internal object PhotoEnlarger {
    fun enlarge(width: Int, height: Int, outWidth: Int, outHeight: Int, read: (Int, IntArray) -> Unit, write: (Int, IntArray) -> Unit) {
        val columns = Taps(width, outWidth)
        val lines = Taps(height, outHeight)
        val pixels = IntArray(width)
        // Source rows around the one being sharpened, then enlarged rows around the one being written.
        val source = Rows(3, width * 3) { y, row ->
            read(y, pixels)
            for (x in 0 until width) {
                row[x * 3] = (pixels[x] shr 16 and 255).toFloat()
                row[x * 3 + 1] = (pixels[x] shr 8 and 255).toFloat()
                row[x * 3 + 2] = (pixels[x] and 255).toFloat()
            }
        }
        val crisp = FloatArray(width * 3)
        val wide = Rows(4, outWidth * 3) { y, row ->
            sharpen(source[max(0, y - 1)], source[y], source[min(height - 1, y + 1)], width, crisp)
            for (x in 0 until outWidth) for (channel in 0..2) {
                var sum = 0f
                for (tap in 0..3) sum += crisp[columns.index[x * 4 + tap] * 3 + channel] * columns.weight[x * 4 + tap]
                row[x * 3 + channel] = sum
            }
        }
        val out = IntArray(outWidth)
        for (y in 0 until outHeight) {
            val a = wide[lines.index[y * 4]]
            val b = wide[lines.index[y * 4 + 1]]
            val c = wide[lines.index[y * 4 + 2]]
            val d = wide[lines.index[y * 4 + 3]]
            val wa = lines.weight[y * 4]
            val wb = lines.weight[y * 4 + 1]
            val wc = lines.weight[y * 4 + 2]
            val wd = lines.weight[y * 4 + 3]
            fun value(i: Int) = (a[i] * wa + b[i] * wb + c[i] * wc + d[i] * wd + .5f).toInt().coerceIn(0, 255)
            for (x in 0 until outWidth) out[x] = (255 shl 24) or (value(x * 3) shl 16) or (value(x * 3 + 1) shl 8) or value(x * 3 + 2)
            write(y, out)
        }
    }

    // Edges get steeper but stay close to the brightness of their neighbours, so there are no bright outlines.
    private fun sharpen(above: FloatArray, row: FloatArray, below: FloatArray, width: Int, out: FloatArray) {
        fun light(line: FloatArray, x: Int) = line[x * 3] * .299f + line[x * 3 + 1] * .587f + line[x * 3 + 2] * .114f
        for (x in 0 until width) {
            val here = light(row, x)
            val left = light(row, max(0, x - 1))
            val right = light(row, min(width - 1, x + 1))
            val up = light(above, x)
            val down = light(below, x)
            val difference = here - (left + right + up + down) / 4f
            val strength = max(0f, abs(difference) - 1.5f) // Leaves grain and flat skies alone.
            val wanted = here + (if (difference < 0f) -strength else strength) * STRENGTH
            val low = min(here, min(min(left, right), min(up, down))) - OVERSHOOT
            val high = max(here, max(max(left, right), max(up, down))) + OVERSHOOT
            val change = wanted.coerceIn(low, high) - here
            for (channel in 0..2) out[x * 3 + channel] = row[x * 3 + channel] + change
        }
    }

    private const val STRENGTH = .7f
    private const val OVERSHOOT = 5f

    /** Catmull-Rom: the four source positions and weights behind each output position. */
    private class Taps(from: Int, to: Int) {
        val index = IntArray(to * 4)
        val weight = FloatArray(to * 4)

        init {
            for (i in 0 until to) {
                val position = (i + .5) * from / to - .5
                val base = floor(position).toInt()
                val t = (position - base).toFloat()
                for (tap in 0..3) index[i * 4 + tap] = (base - 1 + tap).coerceIn(0, from - 1)
                weight[i * 4] = ((-.5f * t + 1f) * t - .5f) * t
                weight[i * 4 + 1] = (1.5f * t - 2.5f) * t * t + 1f
                weight[i * 4 + 2] = ((-1.5f * t + 2f) * t + .5f) * t
                weight[i * 4 + 3] = (.5f * t - .5f) * t * t
            }
        }
    }

    /** The last few rows. Neighbouring rows never share a place, so asking for one keeps the others. */
    private class Rows(private val count: Int, size: Int, private val fill: (Int, FloatArray) -> Unit) {
        private val rows = Array(count) { FloatArray(size) }
        private val held = IntArray(count) { -1 }

        operator fun get(y: Int): FloatArray {
            val place = y % count
            if (held[place] != y) {
                fill(y, rows[place])
                held[place] = y
            }
            return rows[place]
        }
    }
}
