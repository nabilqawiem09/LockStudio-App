package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.Log
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** How much tint keeps text on the glass readable, free of Android APIs for JVM tests. */
internal object LiquidGlassPolicy {
    /** Brightest (dark theme) or darkest (light theme) grey that may remain behind the text. */
    const val DARK_LIMIT = .39f
    const val LIGHT_LIMIT = .64f
    private const val DARK_FLOOR = .30f
    private const val LIGHT_FLOOR = .34f
    private const val CEILING = .80f

    /**
     * Opacity of a tint of grey level [tint] over a backdrop whose grey levels run from [darkest] to [brightest].
     * All levels are sRGB values from 0 to 1.
     */
    fun tintAlpha(darkest: Float, brightest: Float, tint: Float, light: Boolean): Float {
        val needed = if (light) (LIGHT_LIMIT - darkest) / (tint - darkest).coerceAtLeast(.01f)
        else (brightest - DARK_LIMIT) / (brightest - tint).coerceAtLeast(.01f)
        return needed.coerceIn(if (light) LIGHT_FLOOR else DARK_FLOOR, CEILING)
    }

    /** Calms bright areas under the dark theme, so a clearer tint is enough. The lens applies the same curve. */
    fun soften(level: Float) = level / (1f + SOFTEN * level)
    const val SOFTEN = .7f

    /** Width of the bent edge; it never reaches the text in the middle of a low card. */
    fun band(width: Float, height: Float, radius: Float, density: Float) =
        min(20f * density, min(radius * .7f, min(width, height) * .3f)).coerceAtLeast(0f)

    fun grey(colour: Int) = ((colour shr 16 and 255) * .2126f + (colour shr 8 and 255) * .7152f + (colour and 255) * .0722f) / 255f

    /** WCAG contrast of two sRGB grey levels. */
    fun contrast(a: Float, b: Float): Float {
        fun linear(v: Float) = if (v <= .04045f) v / 12.92f else ((v + .055f) / 1.055f).pow(2.4f)
        val x = linear(a)
        val y = linear(b)
        return (max(x, y) + .05f) / (min(x, y) + .05f)
    }
}

/** Darkest and brightest areas of the wallpaper, read once per picture. Main thread only, except [grid]. */
internal object BackdropLevels {
    private val grids = PictureCache<FloatArray?>()
    private const val COLUMNS = 24
    private const val ROWS = 48
    private var source: Bitmap? = null
    private var generation = -1
    private var levels: FloatArray? = null

    /** Grey range under [box], where [dest] is the wallpaper's place on screen. */
    fun range(image: Bitmap, dest: RectF, box: RectF): Pair<Float, Float> {
        var low = 1f
        var high = 0f
        // Without a reading, assume the worst case for both themes.
        if (!each(image, dest, box) { low = min(low, it); high = max(high, it) }) return 0f to 1f
        return low to high
    }

    /** Average grey under [box]; a middle grey without a reading. */
    fun average(image: Bitmap, dest: RectF, box: RectF): Float {
        var sum = 0f
        var count = 0
        return if (each(image, dest, box) { sum += it; count++ }) sum / count else .5f
    }

    private fun cell(at: Float, start: Float, size: Float, count: Int) = ((at - start) / size * count).toInt().coerceIn(0, count - 1)

    private inline fun each(image: Bitmap, dest: RectF, box: RectF, visit: (Float) -> Unit): Boolean {
        if (image !== source || image.generationId != generation) {
            source = image
            generation = image.generationId
            levels = grid(image)
        }
        val grid = levels ?: return false
        for (y in cell(box.top, dest.top, dest.height(), ROWS)..cell(box.bottom, dest.top, dest.height(), ROWS))
            for (x in cell(box.left, dest.left, dest.width(), COLUMNS)..cell(box.right, dest.left, dest.width(), COLUMNS))
                visit(grid[y * COLUMNS + x])
        return true
    }

    /** Any thread. */
    fun grid(image: Bitmap): FloatArray? = grids.get(image) { runCatching { read(image) }.getOrNull() }

    private fun read(image: Bitmap): FloatArray {
        // Halving steps average every pixel, where one large step would skip most of them.
        var small = image
        while (small.width > COLUMNS * 2 || small.height > ROWS * 2) {
            val next = Bitmap.createScaledBitmap(small, max(COLUMNS, ceil(small.width / 2f).toInt()), max(ROWS, ceil(small.height / 2f).toInt()), true)
            if (small !== image) small.recycle()
            small = next
        }
        val cells = Bitmap.createScaledBitmap(small, COLUMNS, ROWS, true)
        val cpu = if (cells.config == Bitmap.Config.HARDWARE) cells.copy(Bitmap.Config.ARGB_8888, false) else cells
        val pixels = IntArray(COLUMNS * ROWS)
        cpu.getPixels(pixels, 0, COLUMNS, 0, 0, COLUMNS, ROWS)
        return FloatArray(pixels.size) { LiquidGlassPolicy.grey(pixels[it]) }
    }
}

/** Clear glass for the notification cards: the wallpaper bends at the edge, under a light rim. */
internal object LiquidCardGlass {
    const val KEY = "notification_liquid_glass"
    private const val SATURATION = 1.45f

    // The bend follows a circular lens profile. Red and blue bend a little less and more than green.
    private const val LENS = """
        uniform shader photo;
        uniform float2 center;
        uniform float2 halfBox;
        uniform float radius;
        uniform float band;
        uniform float bend;
        uniform float saturation;
        uniform float soften;
        float edge(float2 q) {
            float2 d = abs(q) - halfBox + float2(radius);
            return length(max(d, float2(0.0))) + min(max(d.x, d.y), 0.0) - radius;
        }
        half4 main(float2 p) {
            float2 q = p - center;
            float x = clamp(1.0 + edge(q) / max(band, 1.0), 0.0, 1.0);
            float2 n = float2(edge(q + float2(0.75, 0.0)) - edge(q - float2(0.75, 0.0)),
                              edge(q + float2(0.0, 0.75)) - edge(q - float2(0.0, 0.75)));
            n = n / max(length(n), 0.001);
            float2 shift = n * bend * (1.0 - sqrt(max(0.0, 1.0 - x * x)));
            half3 rgb = half3(photo.eval(p - shift * 0.86).r, photo.eval(p - shift).g, photo.eval(p - shift * 1.14).b);
            half gray = dot(rgb, half3(0.2126, 0.7152, 0.0722));
            rgb = mix(half3(gray), rgb, half(saturation)) / (1.0 + half(soften) * gray);
            return half4(clamp(rgb, 0.0, 1.0), 1.0);
        }
    """

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val place = Matrix()
    private val dest = RectF()
    private val shape = Path()
    private var lens: RuntimeShader? = null
    private var lensFailed = false

    fun on(context: Context) = !SafeMode.reduced && DepthStore.prefs(context).getBoolean(KEY, true)

    /** The notification cards are glass: clear like the rest of the screen, or frosted by their own switch. */
    fun cards(context: Context) = on(context) || !SafeMode.reduced && NotificationFrost.on(context)

    /** A notification card, a list or an open message in the chosen glass. */
    fun card(context: Context, canvas: Canvas, image: Bitmap?, screenW: Float, screenH: Float, box: RectF, radius: Float, expanded: Boolean, light: Boolean) =
        draw(context, canvas, image, screenW, screenH, box, radius, expanded, light, frost = NotificationFrost.on(context))

    /** Prepares the wallpaper for the glass of the closed cards, the buttons and the Now Bar. Any thread. */
    fun read(context: Context, image: Bitmap, screenW: Float, screenH: Float) {
        if (!cards(context) || image.isRecycled) return
        BackdropLevels.grid(image)
        val place = RectF()
        WallpaperFrame.place(place, image, WallpaperFrame.of(image), screenW, screenH)
        for (frost in listOf(false, true)) if (if (frost) NotificationFrost.on(context) else on(context))
            OpticalTextureCache.get(image, place.width() / image.width, blur(frost, false) * context.resources.displayMetrics.density)
    }

    private fun blur(frost: Boolean, expanded: Boolean) = if (frost) NotificationFrost.BLUR_DP else if (expanded) 7f else 4.5f

    /** Quiet text on the glass. The usual greys are too faint without a dense card behind them. */
    fun quiet(light: Boolean) = IosNotificationCard.primary(light) and 0xffffff or (0xd9 shl 24)

    /** Buttons, the Now Bar and small labels, in the theme of their icons. False when the solid shape is needed. */
    fun control(context: Context, canvas: Canvas, image: Bitmap?, screenW: Float, screenH: Float, box: RectF, radius: Float) =
        on(context) && draw(context, canvas, image, screenW, screenH, box, radius, false, WallpaperPalette.now?.light ?: false)

    /** False when there is no wallpaper to show through; the caller then draws its solid card. */
    fun draw(context: Context, canvas: Canvas, image: Bitmap?, screenW: Float, screenH: Float, box: RectF, radius: Float,
             expanded: Boolean, light: Boolean, denser: Float = 0f, frost: Boolean = false): Boolean {
        if (image == null || image.isRecycled || box.isEmpty || screenW <= 0f || screenH <= 0f) return false
        val density = context.resources.displayMetrics.density
        WallpaperFrame.place(dest, image, WallpaperFrame.of(image), screenW, screenH)
        val width = dest.width()
        val height = dest.height()
        val texture = OpticalTextureCache.get(image, width / image.width, blur(frost, expanded) * density) ?: return false
        val photo = BitmapShader(texture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        place.setScale(width / texture.width, height / texture.height)
        place.postTranslate(dest.left, dest.top)
        photo.setLocalMatrix(place)
        val corner = radius.coerceIn(0f, min(box.width(), box.height()) / 2f)
        val (darkest, brightest) = BackdropLevels.range(image, dest, box)

        val saved = canvas.save()
        shape.rewind()
        shape.addRoundRect(box, corner, corner, Path.Direction.CW)
        canvas.clipPath(shape)
        val bright = if (frost) NotificationLooks.chosen(context) else light
        if (frost) {
            val look = FrostPolicy.look(bright, light)
            val shader = NotificationFrost.shader(canvas, photo, look)
            if (shader == null) flat(canvas, photo, box, NotificationFrost.colours(look, darkest, brightest)) else {
                paint.reset()
                paint.isAntiAlias = true
                paint.shader = shader
                canvas.drawRect(box, paint)
            }
            paint.reset()
            paint.shader = NotificationFrost.grain
            canvas.drawRect(box, paint)
        } else {
            val tint = WallpaperPalette.now?.card(light) ?: if (light) 0xfff4f6fb.toInt() else 0xff141a26.toInt()
            val peak = if (backdrop(context, canvas, photo, box, corner, density, light)) LiquidGlassPolicy.soften(brightest) else brightest
            val readable = LiquidGlassPolicy.tintAlpha(darkest, peak, LiquidGlassPolicy.grey(tint), light)
            paint.reset()
            paint.color = tint and 0xffffff or (((readable + denser.coerceAtLeast(0f)).coerceAtMost(1f) * 255f).toInt() shl 24)
            canvas.drawRect(box, paint)
        }
        // Light from above, gone before it reaches the text of a compact card.
        val sheen = min(box.height() * .45f, 46f * density)
        paint.shader = LinearGradient(0f, box.top, 0f, box.top + sheen, if (light) 0x55ffffff else if (bright) 0x33ffffff else 0x1fffffff, 0x00ffffff, Shader.TileMode.CLAMP)
        canvas.drawRect(box.left, box.top, box.right, box.top + sheen, paint)
        canvas.restoreToCount(saved)
        rim(canvas, box, corner, density, 1.2f, 1f)
        return true
    }

    /** True when bright areas were calmed, which only the lens can do. */
    private fun backdrop(context: Context, canvas: Canvas, photo: BitmapShader, box: RectF, radius: Float, density: Float, light: Boolean): Boolean {
        paint.reset()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && !lensFailed && !LockPerformance.constrained(context)) try {
            val shader = lens ?: RuntimeShader(LENS).also { lens = it }
            val band = LiquidGlassPolicy.band(box.width(), box.height(), radius, density)
            shader.setInputShader("photo", photo)
            shader.setFloatUniform("center", box.centerX(), box.centerY())
            shader.setFloatUniform("halfBox", box.width() / 2f, box.height() / 2f)
            shader.setFloatUniform("radius", radius)
            shader.setFloatUniform("band", band)
            shader.setFloatUniform("bend", band * 2.4f)
            shader.setFloatUniform("saturation", SATURATION)
            shader.setFloatUniform("soften", if (light) 0f else LiquidGlassPolicy.SOFTEN)
            paint.shader = shader
            canvas.drawRect(box, paint)
            return !light
        } catch (e: Exception) {
            lensFailed = true
            lens = null
            Log.w("LockStudioOptics", "Lens unavailable; cards stay flat", e)
        }
        // Android 12 and older, software canvases and power saving: the same glass without the bend.
        flat(canvas, photo, box, ColorMatrix().apply { setSaturation(SATURATION) })
        return false
    }

    /** The blurred wallpaper without a bend. */
    private fun flat(canvas: Canvas, photo: BitmapShader, box: RectF, colours: ColorMatrix) {
        paint.reset()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        paint.shader = photo
        paint.colorFilter = ColorMatrixColorFilter(colours)
        canvas.drawRect(box, paint)
        paint.colorFilter = null
    }

    /** A bright line on the lit corner that fades along the sides and returns opposite. */
    private fun rim(canvas: Canvas, box: RectF, radius: Float, density: Float, widthDp: Float, strength: Float) {
        val line = widthDp * density
        if (box.width() <= line || box.height() <= line) return
        fun white(alpha: Float) = Color.argb((alpha * strength * 255f).toInt(), 255, 255, 255)
        paint.reset()
        paint.isAntiAlias = true
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = line
        paint.shader = LinearGradient(box.left, box.top, box.right, box.bottom,
            intArrayOf(white(.72f), white(.16f), white(.12f), white(.46f)), floatArrayOf(0f, .35f, .68f, 1f), Shader.TileMode.CLAMP)
        val inset = line / 2f
        val corner = (radius - inset).coerceAtLeast(0f)
        canvas.drawRoundRect(box.left + inset, box.top + inset, box.right - inset, box.bottom - inset, corner, corner, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
    }

    /** A row, bubble or button lying on an open card. It lightens the glass instead of blurring it twice. */
    fun row(context: Context, canvas: Canvas, box: RectF, radius: Float, light: Boolean, fill: Int = if (light) 0x4dffffff else 0x12ffffff) {
        paint.reset()
        paint.isAntiAlias = true
        paint.color = fill
        canvas.drawRoundRect(box, radius, radius, paint)
        rim(canvas, box, radius, context.resources.displayMetrics.density, .8f, .45f)
    }
}
