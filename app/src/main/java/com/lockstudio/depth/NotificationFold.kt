package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.max
import kotlin.math.min

/** When the notification cards fold into one, free of Android APIs for JVM tests. */
internal object NotificationFoldPolicy {
    /** Share of the visible subject, from its top, that holds the faces. */
    const val HEAD = .42f
    const val CARD_DP = 58f
    const val EDGES_DP = 12f
    private val scenery = setOf("building", "tree", "landscape")

    /** First and last row of the subject; a row counts from 4% covered. Null without a clear subject. */
    fun rows(alpha: IntArray, width: Int): Pair<Int, Int>? {
        if (width <= 0) return null
        val least = max(1, width / 25)
        val filled = (0 until alpha.size / width).filter { y -> (0 until width).count { alpha[y * width + it] > 96 } >= least }
        return if (filled.isEmpty()) null else filled.first() to filled.last()
    }

    fun faces(kind: String, human: Boolean) = human || kind !in scenery

    /** Lower edge of the faces when the subject runs from [top] to [bottom] on a screen of [height]. */
    fun headBottom(top: Float, bottom: Float, height: Float): Float {
        val from = top.coerceIn(0f, height)
        val to = bottom.coerceIn(0f, height)
        return if (to - from < height * .08f) 0f else from + (to - from) * HEAD
    }

    /** An open list needs its header and about two and a half rows. */
    const val READER_DP = 244f

    /** Top of an open list: below the faces, unless that leaves too little room to read. */
    fun readerTop(usual: Float, headBottom: Float, bottom: Float, density: Float) =
        if (headBottom <= 0f) usual else max(usual, min(headBottom, bottom - READER_DP * density))

    fun folds(cards: Int, cardsTop: Float, headBottom: Float) = cards > 1 && cardsTop < headBottom
}

internal object NotificationFold {
    private const val GRID = 48
    private var mask: Bitmap? = null
    private var generation = -1
    private var rows: Pair<Float, Float>? = null

    /** Lower edge of the faces on screen, or 0 when nothing has to stay clear. Main thread only. */
    fun headBottom(context: Context, layers: DepthStore.Layers?, w: Float, h: Float) = faces(context, layers, w, h)?.second ?: 0f

    /** Upper and lower edge of the faces on screen, or null when nothing has to stay clear. Main thread only. */
    fun faces(context: Context, layers: DepthStore.Layers?, w: Float, h: Float): Pair<Float, Float>? {
        if (!LockEffects.on(context, LockEffects.FOLD) || layers == null || w <= 0f || h <= 0f) return null
        val kind = DepthStore.prefs(context).getString("portrait_subject_kind", "unknown").orEmpty()
        if (!NotificationFoldPolicy.faces(kind, layers.human != null)) return null
        val subject = layers.human ?: layers.foreground
        if (subject.isRecycled) return null
        if (subject !== mask || subject.generationId != generation) {
            mask = subject
            generation = subject.generationId
            rows = runCatching { scan(subject) }.getOrNull()
        }
        val (top, bottom) = rows ?: return null
        val frame = WallpaperFrame.of(layers.background)
        val height = subject.height * frame.scale(subject.width, subject.height, w, h)
        val offset = Framing.start(h, height, frame.y)
        val head = NotificationFoldPolicy.headBottom(offset + top * height, offset + bottom * height, h)
        return if (head <= 0f) null else (offset + top * height).coerceAtLeast(0f) to head
    }

    private fun scan(subject: Bitmap): Pair<Float, Float>? {
        val lines = GRID * 2
        val small = Bitmap.createScaledBitmap(subject, GRID, lines, true)
        val cpu = if (small.config == Bitmap.Config.HARDWARE) small.copy(Bitmap.Config.ARGB_8888, false) else small
        val pixels = IntArray(GRID * lines)
        cpu.getPixels(pixels, 0, GRID, 0, 0, GRID, lines)
        for (i in pixels.indices) pixels[i] = Color.alpha(pixels[i])
        return NotificationFoldPolicy.rows(pixels, GRID)?.let { it.first / lines.toFloat() to (it.second + 1) / lines.toFloat() }
    }

    fun card(left: Float, right: Float, bottom: Float, density: Float): RectF {
        val end = bottom - NotificationFoldPolicy.EDGES_DP * density
        return RectF(left, end - NotificationFoldPolicy.CARD_DP * density, right, end)
    }

    /** The newest notification on top, the edges of the others under it. */
    fun draw(context: Context, canvas: Canvas, card: RectF, shift: Float, title: String, body: String, icons: List<Pair<Bitmap?, String>>,
             count: Int, transparent: Boolean, optics: OpticalBackdrop?, wallpaper: Bitmap?, w: Float, h: Float, tint: Int? = null) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Float) = v * density
        val light = !transparent && NotificationLooks.light(context)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (!transparent) for (level in min(2, count - 1) downTo 1) {
            val edge = RectF(card.left + dp(11f * level), card.top, card.right - dp(11f * level), card.bottom + dp(5.5f * level))
            canvas.save()
            canvas.clipRect(edge.left, card.bottom + dp(5.5f * (level - 1)) - dp(if (level == 1) 14f else 0f), edge.right, edge.bottom)
            if (!LiquidCardGlass.cards(context) || !LiquidCardGlass.card(context, canvas, wallpaper, w, h, edge, dp(29f), false, light)) {
                paint.color = IosNotificationCard.capsuleFill(light) and 0xffffff or ((if (level == 1) 150 else 90) shl 24)
                canvas.drawRoundRect(edge, dp(29f), dp(29f), paint)
            }
            canvas.restore()
        }
        val top = RectF(card).apply { offset(shift, 0f) }
        if (!transparent) IosNotificationCard.surface(context, canvas, top, false, optics, wallpaper, w, h)
        if (tint != null) NotificationStyles.tint(context, canvas, top, dp(29f), tint, light)

        fun line(value: String, x: Float, y: Float, size: Float, colour: Int, width: Float, bold: Boolean) {
            paint.reset()
            paint.isAntiAlias = true
            paint.textAlign = Paint.Align.LEFT
            paint.textSize = dp(size)
            paint.color = colour
            paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            if (transparent) paint.setShadowLayer(dp(2f), 0f, dp(.5f), 0xee000000.toInt())
            canvas.drawText(TextUtils.ellipsize(value, paint, width.coerceAtLeast(1f), TextUtils.TruncateAt.END).toString(), x, y, paint)
            paint.clearShadowLayer()
        }

        val size = dp(32f)
        val step = dp(19f)
        val shown = icons.take(3)
        // The newest app lies on top, so the row is drawn from the back.
        for (i in shown.indices.reversed()) {
            val (icon, name) = shown[i]
            val x = top.left + dp(14f) + i * step
            val box = RectF(x, top.centerY() - size / 2f, x + size, top.centerY() + size / 2f)
            paint.reset()
            paint.isAntiAlias = true
            paint.isFilterBitmap = true
            if (icon != null && !icon.isRecycled) {
                canvas.save()
                canvas.clipPath(Path().apply { addRoundRect(box, dp(10f), dp(10f), Path.Direction.CW) })
                canvas.drawBitmap(icon, null, box, paint)
                canvas.restore()
            } else {
                paint.color = if (light) 0xffd9dde3.toInt() else 0xff45454d.toInt()
                canvas.drawRoundRect(box, dp(10f), dp(10f), paint)
                paint.color = if (light) 0xff17171b.toInt() else Color.WHITE
                paint.textSize = dp(15f)
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText(name.take(1).uppercase(java.util.Locale.getDefault()), box.centerX(), box.centerY() - (paint.ascent() + paint.descent()) / 2f, paint)
            }
        }

        val label = if (count > 99) "99+" else count.toString()
        paint.reset()
        paint.isAntiAlias = true
        paint.textSize = dp(13f)
        paint.typeface = Typeface.DEFAULT_BOLD
        val badgeWidth = max(dp(34f), paint.measureText(label) + dp(20f))
        val badge = RectF(top.right - dp(14f) - badgeWidth, top.centerY() - dp(12f), top.right - dp(14f), top.centerY() + dp(12f))
        val palette = WallpaperPalette.now
        paint.color = palette?.accent(light) ?: if (light) 0x1f17181c else 0x33ffffff
        canvas.drawRoundRect(badge, dp(12f), dp(12f), paint)
        paint.color = palette?.card(light) ?: IosNotificationCard.primary(light)
        paint.textAlign = Paint.Align.CENTER
        canvas.drawText(label, badge.centerX(), badge.centerY() - (paint.ascent() + paint.descent()) / 2f, paint)

        val x = top.left + dp(14f) + size + (shown.size - 1).coerceAtLeast(0) * step + dp(11f)
        val room = badge.left - dp(10f) - x
        line(title, x, top.centerY() - dp(3f), 14f, IosNotificationCard.primary(light), room, true)
        line(body, x, top.centerY() + dp(14f), 12.5f, IosNotificationCard.bodyColor(light), room, false)
    }
}
