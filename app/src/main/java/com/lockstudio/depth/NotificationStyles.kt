package com.lockstudio.depth

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.LruCache
import kotlin.math.max
import kotlin.math.min

/** How closed notifications look on the lock screen. Opened lists and messages are the same for all. */
internal enum class NotificationStyle(val id: String) {
    CLASSIC("classic"), TINT("tint"), PILLS("pills"), TIMELINE("timeline");

    companion object {
        const val KEY = "notification_style"
        fun parse(value: String?) = entries.firstOrNull { it.id == value } ?: CLASSIC
        fun current(context: Context) = parse(DepthStore.prefs(context).getString(KEY, CLASSIC.id))

        /** Bare text without a card belongs to the usual cards; the other styles and frosted glass need their surface. */
        fun transparent(context: Context) =
            current(context) == CLASSIC && !NotificationFrost.on(context) && DepthStore.prefs(context).getBoolean("notifications_transparent", false)
    }
}

/** Sizes of the pills and the timeline, free of Android APIs for JVM tests. */
internal object NotificationStylePolicy {
    const val PILL_DP = 46f
    const val CHIP_DP = 38f
    const val PILL_GAP_DP = 8f
    const val PILLS_DP = PILL_DP + PILL_GAP_DP + CHIP_DP
    const val ROW_DP = 52f
    const val LEAST_ROW_DP = 44f
    const val PADDING_DP = 14f
    const val FOOTER_DP = 28f

    data class Timeline(val rows: Int, val rowDp: Float, val footerDp: Float) {
        val heightDp get() = if (rows == 0) 0f else PADDING_DP + rows * rowDp + footerDp
    }

    /** Space from the lower edge up to [top], kept below the faces when there are any. */
    fun room(top: Float, headBottom: Float, bottom: Float) = (bottom - max(top, headBottom)).coerceAtLeast(0f)

    /** Rows of pills: the newest message, and under it one pill per app. */
    fun pillRows(roomDp: Float, cards: Int) = when {
        !roomDp.isFinite() || cards <= 0 || roomDp < PILL_DP -> 0
        cards > 1 && roomDp >= PILLS_DP -> 2
        else -> 1
    }

    /** As many rows as fit below the faces, which [clearDp] keeps free. One row always shows when [roomDp] holds it. */
    fun timeline(roomDp: Float, clearDp: Float, cards: Int): Timeline {
        val clear = timeline(min(roomDp, clearDp), cards)
        return if (clear.rows > 0) clear else timeline(min(roomDp, PADDING_DP + ROW_DP + FOOTER_DP), cards)
    }

    /** As many rows as fit; the footer names the rest. */
    fun timeline(roomDp: Float, cards: Int): Timeline {
        if (roomDp.isFinite()) for (rows in min(cards, NotificationStackPolicy.previewCount) downTo 1) {
            val footer = if (cards > rows) FOOTER_DP else 0f
            val row = (roomDp - PADDING_DP - footer) / rows
            if (row >= LEAST_ROW_DP) return Timeline(rows, min(row, ROW_DP), footer)
        }
        return Timeline(0, 0f, 0f)
    }

    /** Height to keep free above the fingerprint, or null for the usual cards. */
    fun reserveDp(style: NotificationStyle, cards: Int): Float? = when (style) {
        NotificationStyle.PILLS -> if (cards <= 0) 0f else if (cards == 1) PILL_DP else PILLS_DP
        NotificationStyle.TIMELINE -> if (cards <= 0) 0f else timeline(1000f, cards).heightDp
        else -> null
    }

    /** How many of [widths] fit in [room], leaving space for a last pill of [more] when some do not. */
    fun chips(widths: List<Float>, gap: Float, more: Float, room: Float): Int {
        if (widths.sum() + gap * (widths.size - 1).coerceAtLeast(0) <= room) return widths.size
        var used = more
        var count = 0
        for (width in widths) {
            used += width + gap
            if (used > room) break
            count++
        }
        return count
    }
}

/** The colour people know an app by. */
internal object AppColours {
    private const val NEUTRAL = 0xff8a93a3.toInt()
    private const val SIDE = 24
    private val cache = LruCache<String, Pair<Bitmap?, Int>>(64)

    fun known(packageName: String): Int? = when (packageName) {
        "com.whatsapp", "com.whatsapp.w4b" -> 0xff42e579.toInt()
        "org.telegram.messenger", "org.telegram.messenger.web" -> 0xff40b9f6.toInt()
        "com.instagram.android" -> 0xffec6ab5.toInt()
        "com.google.android.gm" -> 0xffff695c.toInt()
        "com.google.android.apps.messaging" -> 0xff69aaff.toInt()
        "com.facebook.orca" -> 0xff70a9ff.toInt()
        else -> null
    }

    fun of(entry: LockNotificationService.Companion.Entry): Int {
        known(entry.packageName)?.let { return it }
        val icon = entry.appIcon?.takeUnless { it.isRecycled }
        val id = entry.packageName.ifBlank { entry.app }
        cache.get(id)?.let { (source, colour) -> if (source === icon) return colour }
        val colour = icon?.let { runCatching { read(it) }.getOrNull() }
            ?: strongest(intArrayOf(entry.dotColor or (0xff shl 24))) ?: NEUTRAL
        cache.put(id, icon to colour)
        return colour
    }

    private fun read(icon: Bitmap): Int? {
        val small = Bitmap.createScaledBitmap(icon, SIDE, SIDE, true)
        val cpu = if (small.config == Bitmap.Config.HARDWARE) small.copy(Bitmap.Config.ARGB_8888, false) else small
        val pixels = IntArray(SIDE * SIDE)
        cpu.getPixels(pixels, 0, SIDE, 0, 0, SIDE, SIDE)
        return strongest(pixels)
    }

    /** Average of the most common vivid hue, or null for a black, white or grey icon. */
    fun strongest(pixels: IntArray): Int? {
        val sums = Array(12) { FloatArray(4) }
        var visible = 0
        for (pixel in pixels) {
            if (pixel ushr 24 < 128) continue
            visible++
            val r = pixel shr 16 and 255
            val g = pixel shr 8 and 255
            val b = pixel and 255
            val high = max(r, max(g, b))
            val span = high - min(r, min(g, b))
            if (span < 60) continue
            val hue = when (high) {
                r -> (g - b).toFloat() / span
                g -> (b - r).toFloat() / span + 2f
                else -> (r - g).toFloat() / span + 4f
            }
            val bin = sums[(((hue + 6f) % 6f) * 2f).toInt().coerceIn(0, 11)]
            bin[0] += r.toFloat()
            bin[1] += g.toFloat()
            bin[2] += b.toFloat()
            bin[3] += 1f
        }
        val best = sums.maxBy { it[3] }
        if (visible == 0 || best[3] < visible * .10f) return null
        fun part(i: Int) = (best[i] / best[3]).toInt().coerceIn(0, 255)
        return 0xff000000.toInt() or (part(0) shl 16) or (part(1) shl 8) or part(2)
    }
}

/** Painter of the coloured cards, the pills and the timeline, shared by the lock screen and the previews. */
internal object NotificationStyles {
    /** What one card, pill or row shows. [count] is the number of messages behind it. */
    data class Item(val app: String, val title: String, val body: String, val time: String, val icon: Bitmap?, val colour: Int, val count: Int = 1)

    /** Wallpaper and screen behind a glass surface. */
    class Backdrop(val optics: OpticalBackdrop?, val wallpaper: Bitmap?, val width: Float, val height: Float)

    class Pills(val main: RectF, val chips: List<RectF>, val more: RectF?)

    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun item(context: Context, entry: LockNotificationService.Companion.Entry, count: Int) = Item(
        IosNotificationCard.source(context, entry), IosNotificationCard.heading(context, entry), IosNotificationCard.body(context, entry),
        clock(context, entry), entry.appIcon, AppColours.of(entry), count)

    /** The time of day; older alerts show their age, since a time alone would look like today's. */
    private fun clock(context: Context, entry: LockNotificationService.Companion.Entry) =
        if (day(entry.postTime) == day(System.currentTimeMillis())) android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(entry.postTime))
        else IosNotificationCard.time(context, entry)

    private fun day(time: Long) = java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    fun samples(context: Context): List<Item> {
        val body = StudioLocale.t(context, "Example message • not a real notification")
        val ms = StudioLocale.ms(context)
        val time = android.text.format.DateFormat.getTimeFormat(context)
        val now = System.currentTimeMillis()
        fun at(minutes: Int) = time.format(java.util.Date(now - minutes * 60_000L))
        return listOf(
            Item("Chat", StudioLocale.t(context, "Live preview"), body, at(2), null, 0xff42e579.toInt()),
            Item(if (ms) "Berita" else "News", if (ms) "Contoh notifikasi kedua" else "Second sample notification", body, at(5), null, 0xff40b9f6.toInt()),
            Item("Mail", if (ms) "Contoh notifikasi ketiga" else "Third sample notification", body, at(8), null, 0xffff695c.toInt()))
    }

    /** The app's colour over a finished card, held dark or light enough for the text on it. */
    fun tint(context: Context, canvas: Canvas, box: RectF, radius: Float, colour: Int, light: Boolean) {
        if (box.isEmpty) return
        val density = context.resources.displayMetrics.density
        val calm = PaletteColours.readable(colour or (0xff shl 24), IosNotificationCard.primary(light), 4.5f)
        fun shade(base: Int, alpha: Float) = base and 0xffffff or ((alpha * 255f).toInt() shl 24)
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = LinearGradient(box.left, 0f, box.right, 0f, intArrayOf(shade(calm, .82f), shade(calm, .62f), shade(calm, .30f)),
            floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.2f * density
        paint.color = shade(colour, .70f)
        val edge = RectF(box).apply { inset(paint.strokeWidth / 2f, paint.strokeWidth / 2f) }
        if (!edge.isEmpty) canvas.drawRoundRect(edge, radius, radius, paint)
        paint.style = Paint.Style.FILL
    }

    private fun text(context: Context, canvas: Canvas, value: String, x: Float, y: Float, size: Float, colour: Int, room: Float, bold: Boolean,
                     align: Paint.Align = Paint.Align.LEFT) {
        type(context, size, bold)
        paint.color = colour
        paint.textAlign = align
        canvas.drawText(TextUtils.ellipsize(value, paint, room.coerceAtLeast(1f), TextUtils.TruncateAt.END).toString(), x, y, paint)
    }

    private fun type(context: Context, size: Float, bold: Boolean) {
        paint.reset()
        paint.isAntiAlias = true
        paint.textSize = size * context.resources.displayMetrics.density
        paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun measure(context: Context, value: String, size: Float, bold: Boolean): Float {
        type(context, size, bold)
        return paint.measureText(value)
    }

    private fun quiet(context: Context, light: Boolean) =
        if (LiquidCardGlass.cards(context)) LiquidCardGlass.quiet(light) else IosNotificationCard.secondary(light)

    private fun icon(context: Context, canvas: Canvas, item: Item, box: RectF) {
        val image = item.icon?.takeUnless { it.isRecycled }
        paint.reset()
        paint.isAntiAlias = true
        paint.isFilterBitmap = true
        if (image != null) {
            canvas.save()
            canvas.clipPath(Path().apply { addOval(box, Path.Direction.CW) })
            canvas.drawBitmap(image, null, box, paint)
            canvas.restore()
            return
        }
        paint.color = PaletteColours.readable(item.colour or (0xff shl 24), Color.WHITE, 3f)
        canvas.drawOval(box, paint)
        val size = box.height() * .5f / context.resources.displayMetrics.density
        text(context, canvas, item.app.take(1).uppercase(java.util.Locale.getDefault()), box.centerX(), box.centerY() + box.height() * .18f, size,
            Color.WHITE, box.width(), true, Paint.Align.CENTER)
    }

    private fun number(count: Int) = if (count > 99) "99+" else count.toString()

    // Pills

    /** Places the newest message and one pill per app, centred above [bottom]. */
    fun place(context: Context, main: Item, chips: List<Item>, left: Float, right: Float, bottom: Float, rows: Int): Pills {
        val d = context.resources.displayMetrics.density
        val centre = (left + right) / 2f
        val both = rows > 1 && chips.isNotEmpty()
        val end = bottom - if (both) (NotificationStylePolicy.CHIP_DP + NotificationStylePolicy.PILL_GAP_DP) * d else 0f
        val extra = if (main.count > 1) measure(context, "+${number(main.count - 1)}", 12f, true) + 8f * d else 0f
        val wanted = 73f * d + measure(context, main.title, 14f, true) + measure(context, main.body, 13f, false) + extra
        val half = min(wanted, right - left) / 2f
        val first = RectF(centre - half, end - NotificationStylePolicy.PILL_DP * d, centre + half, end)
        if (!both) return Pills(first, emptyList(), null)
        val gap = NotificationStylePolicy.PILL_GAP_DP * d
        val widths = chips.map { 50f * d + measure(context, number(it.count), 14f, true) }
        val more = 52f * d
        val shown = NotificationStylePolicy.chips(widths, gap, more, right - left)
        val all = widths.take(shown) + if (shown < widths.size) listOf(more) else emptyList()
        var x = centre - (all.sum() + gap * (all.size - 1)) / 2f
        val boxes = all.map { width -> RectF(x, bottom - NotificationStylePolicy.CHIP_DP * d, x + width, bottom).also { x += width + gap } }
        return Pills(first, boxes.take(shown), boxes.getOrNull(shown))
    }

    private fun capsule(context: Context, canvas: Canvas, box: RectF, behind: Backdrop) =
        IosNotificationCard.surface(context, canvas, box, false, behind.optics, behind.wallpaper, behind.width, behind.height)

    fun pill(context: Context, canvas: Canvas, box: RectF, item: Item, behind: Backdrop) {
        val d = context.resources.displayMetrics.density
        val light = NotificationLooks.light(context)
        capsule(context, canvas, box, behind)
        icon(context, canvas, item, RectF(box.left + 8f * d, box.centerY() - 15f * d, box.left + 38f * d, box.centerY() + 15f * d))
        val y = box.centerY() + 5f * d
        var end = box.right - 17f * d
        if (item.count > 1) {
            val label = "+${number(item.count - 1)}"
            text(context, canvas, label, end, y, 12f, quiet(context, light), box.width(), true, Paint.Align.RIGHT)
            end -= measure(context, label, 12f, true) + 8f * d
        }
        val start = box.left + 47f * d
        // A long name leaves at least a third of the pill to the message.
        val name = min(measure(context, item.title, 14f, true) + 1f, (end - start) * if (item.body.isBlank()) 1f else .6f)
        text(context, canvas, item.title, start, y, 14f, IosNotificationCard.primary(light), name, true)
        val message = start + name + 7f * d
        if (end - message > 20f * d) text(context, canvas, item.body.replace('\n', ' '), message, y, 13f, IosNotificationCard.bodyColor(light), end - message + 1f, false)
    }

    fun chip(context: Context, canvas: Canvas, box: RectF, item: Item, behind: Backdrop) {
        val d = context.resources.displayMetrics.density
        capsule(context, canvas, box, behind)
        icon(context, canvas, item, RectF(box.left + 6f * d, box.centerY() - 13f * d, box.left + 32f * d, box.centerY() + 13f * d))
        text(context, canvas, number(item.count), box.left + 39f * d, box.centerY() + 5f * d, 14f,
            IosNotificationCard.primary(NotificationLooks.light(context)), box.width(), true)
    }

    fun more(context: Context, canvas: Canvas, box: RectF, count: Int, behind: Backdrop) {
        capsule(context, canvas, box, behind)
        text(context, canvas, "+${number(count)}", box.centerX(), box.centerY() + 5f * context.resources.displayMetrics.density, 14f,
            IosNotificationCard.primary(NotificationLooks.light(context)), box.width(), true, Paint.Align.CENTER)
    }

    // Timeline

    fun timelinePanel(context: Context, canvas: Canvas, box: RectF, plan: NotificationStylePolicy.Timeline, times: Float, behind: Backdrop) {
        val d = context.resources.displayMetrics.density
        val light = NotificationLooks.light(context)
        IosNotificationCard.surface(context, canvas, box, true, behind.optics, behind.wallpaper, behind.width, behind.height)
        if (plan.rows < 2) return
        val x = box.left + 38f * d + times
        val first = box.top + (NotificationStylePolicy.PADDING_DP / 2f + plan.rowDp / 2f) * d
        paint.reset()
        paint.isAntiAlias = true
        paint.strokeWidth = 2f * d
        paint.color = IosNotificationCard.primary(light) and 0xffffff or (0x59 shl 24)
        canvas.drawLine(x, first, x, first + (plan.rows - 1) * plan.rowDp * d, paint)
    }

    /** Width of the column of times, equal for all rows. */
    fun times(context: Context, items: List<Item>) = items.maxOfOrNull { measure(context, it.time, 12f, false) } ?: 0f

    fun timelineRow(context: Context, canvas: Canvas, row: RectF, item: Item, times: Float) {
        val d = context.resources.displayMetrics.density
        val light = NotificationLooks.light(context)
        val y = row.centerY()
        text(context, canvas, item.time, row.left + 14f * d, y + 4f * d, 12f, quiet(context, light), times + 1f, false)
        val x = row.left + 25f * d + times
        icon(context, canvas, item, RectF(x, y - 13f * d, x + 26f * d, y + 13f * d))
        val start = x + 37f * d
        var end = row.right - 16f * d
        if (item.count > 1) {
            val label = "+${number(item.count - 1)}"
            text(context, canvas, label, end, y + 4f * d, 12f, quiet(context, light), row.width(), true, Paint.Align.RIGHT)
            end -= measure(context, label, 12f, true) + 8f * d
        }
        val alone = item.body.isBlank()
        text(context, canvas, item.title, start, y + (if (alone) 5f else -3f) * d, 14f, IosNotificationCard.primary(light), end - start, true)
        if (!alone) text(context, canvas, item.body.replace('\n', ' '), start, y + 14f * d, 12.5f, IosNotificationCard.bodyColor(light), end - start, false)
    }

    fun timelineFooter(context: Context, canvas: Canvas, box: RectF, count: Int) {
        val label = if (StudioLocale.ms(context)) "+$count lagi  ›" else "+$count more  ›"
        text(context, canvas, label, box.centerX(), box.centerY() + 2f * context.resources.displayMetrics.density, 12f,
            quiet(context, NotificationLooks.light(context)), box.width(), true, Paint.Align.CENTER)
    }

    /** Sample pills or timeline for the settings and the editor. False when the usual sample cards are needed. */
    fun preview(context: Context, canvas: Canvas, left: Float, right: Float, top: Float, bottom: Float, headBottom: Float, behind: Backdrop): Boolean {
        val d = context.resources.displayMetrics.density
        val items = samples(context)
        when (NotificationStyle.current(context)) {
            NotificationStyle.PILLS -> {
                val rows = NotificationStylePolicy.pillRows((bottom - top) / d, items.size)
                if (rows == 0) return false
                val pills = place(context, items[0], items.drop(1), left, right, bottom, rows)
                pill(context, canvas, pills.main, items[0], behind)
                pills.chips.forEachIndexed { i, box -> chip(context, canvas, box, items[i + 1], behind) }
                pills.more?.let { more(context, canvas, it, items.size - 1 - pills.chips.size, behind) }
            }
            NotificationStyle.TIMELINE -> {
                val plan = NotificationStylePolicy.timeline((bottom - top) / d, NotificationStylePolicy.room(top, headBottom, bottom) / d, items.size)
                if (plan.rows == 0) return false
                val box = RectF(left, bottom - plan.heightDp * d, right, bottom)
                val shown = items.take(plan.rows)
                val times = times(context, shown)
                timelinePanel(context, canvas, box, plan, times, behind)
                shown.forEachIndexed { i, item -> timelineRow(context, canvas, timelineBox(box, plan, i, d), item, times) }
                if (plan.footerDp > 0f) timelineFooter(context, canvas, RectF(left, bottom - plan.footerDp * d, right, bottom), items.size - plan.rows)
            }
            else -> return false
        }
        return true
    }

    fun timelineBox(panel: RectF, plan: NotificationStylePolicy.Timeline, index: Int, density: Float): RectF {
        val top = panel.top + (NotificationStylePolicy.PADDING_DP / 2f + index * plan.rowDp) * density
        return RectF(panel.left, top, panel.right, top + plan.rowDp * density)
    }
}
