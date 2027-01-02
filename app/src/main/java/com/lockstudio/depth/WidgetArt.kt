package com.lockstudio.depth

import android.app.ActivityManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The drawn widgets: every widget has its own small picture, filled from the same readings as the
 * classic tiles. All positions are units of a tile that is 76 high and 76 or 158 wide.
 */
internal class WidgetArt(private val c: Context) {
    /** Colours of one widget: its accent, and the gradient of its card in the COLOUR look. */
    private class Tint(val accent: Int, val from: Int, val to: Int)

    companion object {
        private fun tint(accent: Long, from: Long, to: Long) = Tint(accent.toInt(), from.toInt(), to.toInt())
        private val tints = mapOf(
            "weather" to tint(0xffffd66b, 0xff4a9fe8, 0xff2461c4), "forecast" to tint(0xffffb45e, 0xff5b7fe0, 0xff3a3fa8),
            "rain" to tint(0xff7cc8ff, 0xff3f74c9, 0xff1d3c86), "uv" to tint(0xffffb13d, 0xffe8862b, 0xffc43d38),
            "wind" to tint(0xff8ff0dc, 0xff2f9e92, 0xff1b6a78), "humidity" to tint(0xff74d3ff, 0xff3a97c0, 0xff1f5f9c),
            "sunrise" to tint(0xffffd27a, 0xffe8904a, 0xffc94f6c), "sunset" to tint(0xffff9d6b, 0xff8a4a9e, 0xff2c2560),
            "feels" to tint(0xffffb199, 0xffdc6149, 0xffa93358), "aqi" to tint(0xffb6e36a, 0xff4f9145, 0xff2d6b5c),
            "calendar" to tint(0xffff8a8f, 0xfff2f3f8, 0xffdfe2ee), "date" to tint(0xffff9a9a, 0xffe14f5c, 0xffb32f58),
            "alarm" to tint(0xffffc46b, 0xff4b4fa6, 0xff25265f), "world" to tint(0xff8fc4ff, 0xff3a6fb8, 0xff172a5c),
            "city_analog" to tint(0xffff9a5c, 0xff2f3a4f, 0xff151a28), "countdown" to tint(0xffff9fb8, 0xffc84f86, 0xff6a2a78),
            "hijri" to tint(0xfff4d98a, 0xff1f7a68, 0xff0f3f4c), "focus" to tint(0xffc9a8ff, 0xff6c55c9, 0xff37297f),
            "reminder" to tint(0xff8fe3ac, 0xff2f8a62, 0xff1c5a56), "prayer" to tint(0xfff6d77f, 0xff23806f, 0xff123c58),
            "qibla" to tint(0xfff4cf72, 0xff33505f, 0xff14232f), "screen_time" to tint(0xff9fb4ff, 0xff4a62c0, 0xff262b6d),
            "activity" to tint(0xff8cf0a0, 0xff23895a, 0xff115347), "health" to tint(0xffffa9b1, 0xffcf4a63, 0xff8a2a5c),
            "connectivity" to tint(0xff8fd0ff, 0xff2f7cc2, 0xff1d4590), NamedBatteryPolicy.ID to tint(0xff7ef0a2, 0xff2c3a42, 0xff12181d),
            "device" to tint(0xffb7c6ff, 0xff59637d, 0xff272d42), "music" to tint(0xffffc09a, 0xff8a3a5e, 0xff3a1c44),
            "photo" to tint(0xffffd9a0, 0xff5c70a2, 0xff39456f), SmartWidgets.FIXED_PHOTO to tint(0xffffffff, 0xff59637d, 0xff272d42),
            "signature" to tint(0xffffe0b0, 0xfff6ead6, 0xffe9d5b8), "stack" to tint(0xff9fd6ff, 0xff3a7cc0, 0xff2b4f9a))
        private val names = mapOf("weather" to ("Cuaca" to "Weather"), "forecast" to ("Ramalan" to "Forecast"), "rain" to ("Hujan" to "Rain"),
            "uv" to ("Indeks UV" to "UV index"), "wind" to ("Angin" to "Wind"), "humidity" to ("Lembapan" to "Humidity"),
            "sunrise" to ("Terbit" to "Sunrise"), "sunset" to ("Terbenam" to "Sunset"), "feels" to ("Terasa" to "Feels like"),
            "aqi" to ("US AQI" to "US AQI"), "calendar" to ("Kalendar" to "Calendar"), "date" to ("Tarikh" to "Date"),
            "alarm" to ("Penggera" to "Alarm"), "world" to ("Jam dunia" to "World clock"), "countdown" to ("Kira detik" to "Countdown"),
            "hijri" to ("Hijrah" to "Hijri"), "focus" to ("Fokus" to "Focus"), "reminder" to ("Peringatan" to "Reminders"),
            "prayer" to ("Waktu solat" to "Prayer times"), "qibla" to ("Kiblat" to "Qibla"), "screen_time" to ("Masa skrin" to "Screen time"),
            "activity" to ("Langkah" to "Steps"), "health" to ("Ringkasan langkah" to "Step summary"), "connectivity" to ("Sambungan" to "Connection"),
            NamedBatteryPolicy.ID to ("Bateri" to "Battery"), "device" to ("Peranti" to "Device"), "music" to ("Muzik" to "Music"),
            "photo" to ("Kenangan" to "Memories"), "signature" to ("Tanda tangan" to "Signature"))
        private val plain = tint(0xffb7c6ff, 0xff59637d, 0xff272d42)
        private val uvColours = intArrayOf(0xff7be08a.toInt(), 0xffffe05c.toInt(), 0xffff8b4a.toInt(), 0xffd66bff.toInt())
        private val aqiColours = listOf(0xff7be08a, 0xffffe05c, 0xffffa04a, 0xffff6b5c, 0xffb57bff, 0xffc25a80).map { it.toInt() }
        private const val INK = 0xff1d2233.toInt()
        private const val PAPER_INK = 0xff3a2a1c.toInt()
        private const val GLASS = 0xff141829.toInt()

        private fun fade(colour: Int, alpha: Float) =
            colour and 0xffffff or ((Color.alpha(colour) * alpha.coerceIn(0f, 1f)).roundToInt() shl 24)
        private fun font(c: Context, id: Int) = runCatching { c.resources.getFont(id) }.getOrDefault(Typeface.DEFAULT)
    }

    private val light by lazy(LazyThreadSafetyMode.NONE) { font(c, R.font.outfit_light) }
    private val regular by lazy(LazyThreadSafetyMode.NONE) { font(c, R.font.outfit_regular) }
    /** The face of the plain text rows on a drawn widget's card. */
    val face: Typeface get() = bold
    private val bold by lazy(LazyThreadSafetyMode.NONE) { font(c, R.font.outfit_semibold) }
    private val script by lazy(LazyThreadSafetyMode.NONE) { font(c, R.font.caveat_bold) }
    private val memory by lazy(LazyThreadSafetyMode.NONE) {
        ActivityManager.MemoryInfo().also { c.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val t = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private lateinit var canvas: Canvas
    private val ms get() = StudioLocale.ms(c)

    // Colours of the tile being drawn.
    private var ink = Color.WHITE
    private var muted = Color.WHITE
    private var track = Color.WHITE
    private var accent = Color.WHITE
    private var shadow = 0

    /** Text colours for a tile; the music tile and plain text rows use them too. */
    class Ink(val ink: Int, val muted: Int, val accent: Int, val shadow: Int)

    /** [onLight]: a tile without a card over a light part of the picture. [own]: the accent the user chose. */
    fun ink(id: String, look: WidgetLook, onLight: Boolean, own: Int?): Ink {
        val tint = tints[id] ?: plain
        if (look == WidgetLook.COLOUR && !SmartWidgets.transparent(id)) return when (id) {
            "calendar" -> Ink(INK, 0xff4c5368.toInt(), 0xffc92f45.toInt(), 0)
            "signature" -> Ink(PAPER_INK, 0xff6d5b48.toInt(), 0xffa8703a.toInt(), 0)
            else -> Ink(Color.WHITE, 0xd9ffffff.toInt(), tint.accent, 0)
        }
        val colour = own ?: tint.accent
        if (onLight) return Ink(0xff15171b.toInt(), 0xff2b3038.toInt(),
            Color.rgb(Color.red(colour) / 2, Color.green(colour) / 2, Color.blue(colour) / 2), 0xe6ffffff.toInt())
        val open = look == WidgetLook.LINE || SmartWidgets.transparent(id)
        return Ink(Color.WHITE, if (open) 0xe6ffffff.toInt() else 0xccffffff.toInt(), colour, if (open) 0xd0000000.toInt() else 0)
    }

    fun name(id: String): String = names[id]?.let { if (ms) it.first else it.second } ?: StudioLocale.t(c, SmartWidgets.kinds.firstOrNull { it.id == id }?.title ?: id)

    /** The card under a drawing. [glass] draws the app's own glass for the ART look. */
    fun card(canvas: Canvas, r: RectF, radius: Float, id: String, look: WidgetLook, unit: Float, glass: () -> Unit) {
        if (look == WidgetLook.LINE || look == WidgetLook.CLASSIC || SmartWidgets.transparent(id)) return
        val tint = tints[id] ?: plain
        // Outside the card only, so nothing behind the glass gets darker.
        val saved = canvas.save()
        canvas.clipOutPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) })
        p.reset(); p.isAntiAlias = true; p.color = Color.BLACK
        p.setShadowLayer(8f * unit, 0f, 3f * unit, 0x55000000)
        canvas.drawRoundRect(r, radius, radius, p)
        p.clearShadowLayer()
        canvas.restoreToCount(saved)
        if (id == "stack") {
            val back = canvas.save()
            canvas.clipOutPath(Path().apply { addRoundRect(r, radius, radius, Path.Direction.CW) })
            p.color = 0x55ffffff
            canvas.drawRoundRect(r.left + 8f * unit, r.bottom - 20f * unit, r.right - 8f * unit, r.bottom + 4f * unit, 18f * unit, 18f * unit, p)
            canvas.restoreToCount(back)
        }
        if (look == WidgetLook.COLOUR) {
            p.reset(); p.isAntiAlias = true; p.isDither = true
            p.shader = LinearGradient(r.left, r.top, r.right, r.bottom, tint.from, tint.to, Shader.TileMode.CLAMP)
            canvas.drawRoundRect(r, radius, radius, p)
        } else {
            glass()
            p.reset(); p.isAntiAlias = true
            p.color = fade(GLASS, .42f)
            canvas.drawRoundRect(r, radius, radius, p)
            p.color = Color.BLACK
            p.shader = RadialGradient(r.right, r.top, max(r.width() * .75f, r.height()), fade(tint.accent, .26f), fade(tint.accent, 0f), Shader.TileMode.CLAMP)
            canvas.drawRoundRect(r, radius, radius, p)
        }
        // A rim that is brightest along the top edge.
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, 0x66ffffff, 0x14ffffff, Shader.TileMode.CLAMP)
        p.style = Paint.Style.STROKE; p.strokeWidth = unit
        val rim = RectF(r).apply { inset(unit / 2f, unit / 2f) }
        canvas.drawRoundRect(rim, radius - unit / 2f, radius - unit / 2f, p)
        p.shader = null
    }

    /** What a drawing needs besides its reading. */
    class Extra(val heading: Float? = null, val reliable: Boolean = true, val unlocked: Boolean = false,
                /** Draws the user's picture into a frame, or returns false without one. */
                val picture: (Canvas, RectF) -> Boolean = { _, _ -> false })

    /** Draws [id] into [r]. The card, if any, is already there. */
    fun draw(target: Canvas, r: RectF, id: String, info: SmartWidgets.Info, look: WidgetLook, colours: Ink, extra: Extra, notice: Boolean) {
        canvas = target
        val scale = r.height() / WidgetArtPolicy.UNIT
        val w = r.width() / scale
        ink = colours.ink; muted = colours.muted; accent = colours.accent; shadow = colours.shadow
        track = fade(ink, .22f)
        val saved = canvas.save()
        canvas.translate(r.left, r.top)
        canvas.scale(scale, scale)
        if (notice) notice(id, info, w) else when (id) {
            "weather" -> weather(info, look)
            "forecast" -> forecast(info)
            "rain" -> rain(info)
            "uv" -> uv(info)
            "wind" -> wind(info)
            "humidity" -> humidity(info, w)
            "sunrise", "sunset" -> sun(info, id == "sunrise")
            "feels" -> feels(info)
            "aqi" -> aqi(info)
            "calendar" -> calendar(info)
            "date" -> date()
            "alarm" -> alarm(info)
            "world" -> world(info)
            "city_analog" -> analog(info)
            "countdown" -> countdown(info)
            "hijri" -> hijri(info)
            "focus" -> focus(info)
            "reminder" -> reminder(info, extra.unlocked)
            "prayer" -> prayer(info)
            "qibla" -> qibla(info, extra)
            "screen_time" -> screenTime(info)
            "activity" -> steps(info)
            "health" -> health(info)
            "connectivity" -> connectivity(info)
            NamedBatteryPolicy.ID -> battery(w)
            "device" -> device(info)
            "photo" -> photo(extra.picture)
            "signature" -> signature(info)
            "stack" -> stack(info)
            "glass_circle" -> circle()
            "glass_rect" -> rect()
            "glass_inline" -> inline()
            else -> plain(info, w)
        }
        canvas.restoreToCount(saved)
    }

    // ---- Drawing tools, in tile units.

    private fun fill(colour: Int) { p.reset(); p.isAntiAlias = true; p.color = colour; shade() }
    private fun stroke(colour: Int, width: Float) {
        fill(colour)
        p.style = Paint.Style.STROKE; p.strokeWidth = width; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
    }
    /** Without a card the shapes need the same soft edge as the words. */
    private fun shade() { if (shadow != 0) p.setShadowLayer(1.6f, 0f, .6f, fade(shadow, .6f)) }
    private fun dot(x: Float, y: Float, radius: Float, colour: Int) { fill(colour); canvas.drawCircle(x, y, radius, p) }
    private fun line(x1: Float, y1: Float, x2: Float, y2: Float, width: Float, colour: Int) { stroke(colour, width); canvas.drawLine(x1, y1, x2, y2, p) }
    private fun path(width: Float, colour: Int, build: Path.() -> Unit) { stroke(colour, width); canvas.drawPath(Path().apply(build), p) }
    private fun shape(colour: Int, build: Path.() -> Unit) { fill(colour); canvas.drawPath(Path().apply(build), p) }
    private fun box(x: Float, y: Float, w: Float, h: Float, radius: Float, colour: Int) { fill(colour); canvas.drawRoundRect(x, y, x + w, y + h, radius, radius, p) }
    /** An arc whose angles run clockwise from the top. */
    private fun arc(cx: Float, cy: Float, radius: Float, from: Float, to: Float, width: Float, colour: Int) {
        stroke(colour, width); canvas.drawArc(cx - radius, cy - radius, cx + radius, cy + radius, from - 90f, to - from, false, p)
    }
    private fun px(cx: Float, radius: Float, angle: Float) = cx + radius * sin(Math.toRadians(angle.toDouble())).toFloat()
    private fun py(cy: Float, radius: Float, angle: Float) = cy - radius * cos(Math.toRadians(angle.toDouble())).toFloat()
    private fun ring(cx: Float, cy: Float, radius: Float, width: Float, part: Float, colour: Int = accent) {
        stroke(track, width); p.clearShadowLayer(); canvas.drawCircle(cx, cy, radius, p)
        if (part > 0f) arc(cx, cy, radius, 0f, 360f * part.coerceAtMost(1f), width, colour)
    }
    private fun meter(x: Float, y: Float, w: Float, part: Float) {
        box(x, y, w, 6f, 3f, track)
        if (part > 0f) box(x, y, max(6f, w * part.coerceAtMost(1f)), 6f, 3f, accent)
    }

    /** Shrinks to [room] down to seven units, then cuts the end off. Returns the drawn width. */
    private fun text(x: Float, y: Float, size: Float, value: String, colour: Int = ink, face: Typeface = bold,
                     align: Paint.Align = Paint.Align.CENTER, room: Float = 66f): Float {
        t.reset(); t.isAntiAlias = true; t.isSubpixelText = true; t.textSize = size; t.color = colour; t.typeface = face; t.textAlign = align
        if (shadow != 0) t.setShadowLayer(2.5f, 0f, .6f, shadow)
        val wide = t.measureText(value)
        if (wide > room && wide > 0f) t.textSize = (size * room / wide).coerceAtLeast(min(size, 7f))
        val shown = if (t.measureText(value) > room + .5f) TextUtils.ellipsize(value, t, room, TextUtils.TruncateAt.END).toString() else value
        canvas.drawText(shown, x, y, t)
        return t.measureText(shown)
    }
    private fun start(x: Float, y: Float, size: Float, value: String, colour: Int = ink, face: Typeface = bold, room: Float = 130f) =
        text(x, y, size, value, colour, face, Paint.Align.LEFT, room)
    private fun end(x: Float, y: Float, size: Float, value: String, colour: Int = ink, face: Typeface = bold, room: Float = 130f) =
        text(x, y, size, value, colour, face, Paint.Align.RIGHT, room)
    private fun small(x: Float, y: Float, value: String, size: Float = 10f, room: Float = 66f) = text(x, y, size, value, muted, regular, room = room)
    /** Up to [lines] lines that start at the height [top]. */
    private fun wrap(x: Float, top: Float, w: Float, size: Float, value: String, lines: Int, colour: Int = ink, face: Typeface = bold, centre: Boolean = false) {
        t.reset(); t.isAntiAlias = true; t.isSubpixelText = true; t.textSize = size; t.color = colour; t.typeface = face; t.textAlign = Paint.Align.LEFT
        if (shadow != 0) t.setShadowLayer(2.5f, 0f, .6f, shadow)
        val layout = StaticLayout.Builder.obtain(value, 0, value.length, t, w.toInt().coerceAtLeast(1)).setIncludePad(false).setMaxLines(lines)
            .setEllipsize(TextUtils.TruncateAt.END).setAlignment(if (centre) Layout.Alignment.ALIGN_CENTER else Layout.Alignment.ALIGN_NORMAL).build()
        canvas.save(); canvas.translate(x, top); layout.draw(canvas); canvas.restore()
    }

    private fun cloud(x: Float, y: Float, scale: Float, colour: Int) {
        canvas.save(); canvas.translate(x, y); canvas.scale(scale, scale)
        // One outline from four circles and a base, so a see-through colour has no darker overlaps.
        fill(colour)
        val outline = Path().apply { addRoundRect(1f, 13f, 41f, 27f, 7f, 7f, Path.Direction.CW) }
        for ((cx, cy, r) in listOf(Triple(9f, 18f, 8f), Triple(19.5f, 12f, 11f), Triple(32f, 17.5f, 9.3f)))
            outline.op(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }, Path.Op.UNION)
        canvas.drawPath(outline, p)
        canvas.restore()
    }
    private fun phone(cx: Float, cy: Float, scale: Float) {
        canvas.save(); canvas.translate(cx, cy); canvas.scale(scale, scale)
        stroke(ink, 1.6f); canvas.drawRoundRect(-4.5f, -8f, 4.5f, 8f, 2f, 2f, p); canvas.drawLine(-1f, 5.4f, 1f, 5.4f, p)
        canvas.restore()
    }
    private fun bolt(cx: Float, cy: Float, size: Float, colour: Int) = shape(colour) {
        moveTo(cx + size * .16f, cy - size * .5f); lineTo(cx - size * .34f, cy + size * .08f); lineTo(cx - size * .03f, cy + size * .08f)
        lineTo(cx - size * .16f, cy + size * .5f); lineTo(cx + size * .34f, cy - size * .1f); lineTo(cx + size * .03f, cy - size * .1f); close()
    }

    // ---- States every widget shares.

    /** The reason a widget has nothing to show yet, or that its content is hidden. */
    private fun notice(id: String, info: SmartWidgets.Info, w: Float) {
        val wide = w > 100f
        text(w / 2f, if (wide) 27f else 21f, if (wide) 12f else 10f, name(id), accent, room = w - 14f)
        wrap(7f, if (wide) 35f else 28f, w - 14f, if (wide) 11f else 10f, info.detail.ifBlank { info.value }, if (wide) 2 else 3, face = regular, centre = true)
    }
    private fun plain(info: SmartWidgets.Info, w: Float) {
        text(w / 2f, 26f, 10f, StudioLocale.t(c, info.title), accent, room = w - 12f)
        text(w / 2f, 48f, 17f, info.value, room = w - 12f)
        small(w / 2f, 64f, info.detail, room = w - 12f)
    }

    // ---- Weather.

    private fun weather(info: SmartWidgets.Info, look: WidgetLook) {
        val parts = info.value.split("·").map { it.trim() }
        val condition = parts.getOrElse(1) { "" }
        if (look != WidgetLook.LINE) for (radius in listOf(34f, 24f)) { fill(fade(ink, .11f)); canvas.save(); canvas.clipRect(0f, 0f, 158f, 76f); canvas.drawCircle(124f, 25f, radius, p); canvas.restore() }
        // Over a light picture the sun keeps its colour and the cloud stays lighter than the words.
        val onLight = ink != Color.WHITE
        val accent = if (onLight) 0xffe09a1f.toInt() else accent
        val ink = if (onLight) 0xff66707f.toInt() else ink
        when (condition) {
            "Clear" -> {
                dot(124f, 30f, 13f, accent)
                for (i in 0..7) line(px(124f, 18f, i * 45f), py(30f, 18f, i * 45f), px(124f, 22f, i * 45f), py(30f, 22f, i * 45f), 2.6f, accent)
            }
            "Fog" -> { cloud(104f, 12f, 1f, ink); for (i in 0..1) line(108f + i * 6f, 46f + i * 7f, 138f + i * 4f, 46f + i * 7f, 3f, muted) }
            "Rain", "Storm", "Snow" -> {
                cloud(104f, 11f, 1f, ink)
                if (condition == "Storm") bolt(125f, 50f, 20f, accent)
                else for (i in 0..2) { val x = 113f + i * 12f
                    if (condition == "Rain") line(x + 2f, 44f, x - 2f, 54f, 3f, 0xff8fd4ff.toInt()) else dot(x, 46f + i % 2 * 7f, 2.6f, ink) }
            }
            else -> { dot(124f, 23f, 13f, accent); cloud(104f, 22f, 1f, ink) }
        }
        start(13f, 42f, 36f, parts[0].replace("°C", "°").replace("°F", "°"), face = light, room = 84f)
        start(14f, 61f, 12f, WeatherWords.of(c, condition), room = 84f)
    }
    private fun forecast(info: SmartWidgets.Info) {
        val (low, high) = WidgetArtPolicy.range(info.value) ?: return plain(info, 158f)
        val now = MasterClockExtras.weatherLabel(DepthStore.prefs(c)).takeIf { "°" in it }?.let { WidgetArtPolicy.number(it)?.roundToInt() }
        start(13f, 22f, 10.5f, if (ms) "Hari ini" else "Today", muted, regular, 64f)
        if (now != null) end(145f, 22f, 10.5f, (if (ms) "kini " else "now ") + "$now°", muted, regular, 64f)
        start(13f, 47f, 20f, "$low°", face = regular)
        end(145f, 47f, 20f, "$high°", face = regular)
        fill(Color.BLACK)
        p.shader = LinearGradient(13f, 0f, 145f, 0f, intArrayOf(0xff7fe0ff.toInt(), 0xffffe27a.toInt(), 0xffff8a5c.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(13f, 56f, 145f, 62f, 3f, 3f, p)
        if (now != null) { val x = 16f + 126f * WidgetArtPolicy.between(now, low, high); dot(x, 59f, 6.5f, 0xff2b3270.toInt()); dot(x, 59f, 4.5f, Color.WHITE) }
    }
    private fun rain(info: SmartWidgets.Info) {
        val part = ((WidgetArtPolicy.number(info.value) ?: 0f) / 100f).coerceIn(0f, 1f)
        val drop = Path().apply { moveTo(38f, 6f); cubicTo(46f, 18f, 55f, 27f, 55f, 37f); arcTo(21f, 20f, 55f, 54f, 0f, 180f, false); cubicTo(21f, 27f, 30f, 18f, 38f, 6f); close() }
        fill(track); canvas.drawPath(drop, p)
        if (part > 0f) {
            canvas.save(); canvas.clipPath(drop)
            val y = 54f - 48f * part
            shape(accent) { moveTo(18f, y); quadTo(28f, y - 5f, 38f, y); quadTo(48f, y + 5f, 58f, y); lineTo(58f, 58f); lineTo(18f, 58f); close() }
            canvas.restore()
        }
        text(38f, 70f, 13f, info.value)
    }
    private fun uv(info: SmartWidgets.Info) {
        val value = WidgetArtPolicy.number(info.value) ?: return plain(info, 76f)
        stroke(Color.BLACK, 6f)
        p.shader = LinearGradient(13f, 0f, 63f, 0f, uvColours, floatArrayOf(0f, .45f, .75f, 1f), Shader.TileMode.CLAMP)
        canvas.drawArc(13f, 15f, 63f, 65f, 150f, 240f, false, p)
        val angle = -120f + 240f * (value / 12f).coerceIn(0f, 1f)
        dot(px(38f, 25f, angle), py(40f, 25f, angle), 6f, 0xff8a2f25.toInt()); dot(px(38f, 25f, angle), py(40f, 25f, angle), 4f, Color.WHITE)
        text(38f, 48f, 22f, info.value, room = 36f)
        small(38f, 68f, WidgetArtPolicy.uvWord(value, ms), room = 62f)
    }
    private fun wind(info: SmartWidgets.Info) {
        path(3f, accent) { moveTo(11f, 20f); lineTo(42f, 20f); arcTo(35.5f, 7f, 48.5f, 20f, 90f, -230f, false) }
        path(3f, ink) { moveTo(11f, 28f); lineTo(58f, 28f); arcTo(51f, 28f, 65f, 42f, -90f, 230f, false) }
        line(11f, 36f, 34f, 36f, 3f, accent)
        val number = info.value.substringBefore(' ')
        val w = start(11f, 62f, 21f, number, room = 34f)
        start(14f + w, 62f, 10.5f, if (ms) "km/j" else "km/h", muted, regular, 54f - w)
    }
    private fun humidity(info: SmartWidgets.Info, w: Float) {
        val part = ((WidgetArtPolicy.number(info.value) ?: 0f) / 100f).coerceIn(0f, 1f)
        fun wave(y: Float, lift: Float, colour: Int) = shape(colour) {
            moveTo(0f, y); for (i in 0..3) quadTo(i * 19f + 9.5f, y + (if (i % 2 == 0) -lift else lift), (i + 1) * 19f, y)
            lineTo(w, 76f); lineTo(0f, 76f); close()
        }
        canvas.save(); canvas.clipPath(Path().apply { addRoundRect(0f, 0f, w, 76f, 20f, 20f, Path.Direction.CW) })
        val y = 72f - 38f * part
        wave(y - 6f, 6f, fade(accent, .38f)); wave(y, -6f, fade(accent, .5f))
        canvas.restore()
        text(38f, 28f, 20f, info.value)
        text(38f, 65f, 10.5f, if (ms) "Lembapan" else "Humidity", face = regular)
    }
    private fun sun(info: SmartWidgets.Info, rising: Boolean) {
        canvas.save(); canvas.clipRect(0f, 0f, 76f, 41f)
        dot(38f, if (rising) 41f else 46f, 26f, fade(accent, .24f)); dot(38f, if (rising) 41f else 46f, 16f, if (rising) 0xffffe29a.toInt() else accent)
        canvas.restore()
        line(9f, 41f, 67f, 41f, 2f, ink)
        if (!rising) line(21f, 45.5f, 55f, 45.5f, 2f, ink)
        val tip = if (rising) 6.5f else 15.5f; val wing = if (rising) 10.5f else 11.5f
        path(2f, ink) { moveTo(38f, 7f); lineTo(38f, 15f); moveTo(34f, wing); lineTo(38f, tip); lineTo(42f, wing) }
        text(38f, 60f, 14f, info.value)
        small(38f, 71f, if (rising) (if (ms) "Terbit" else "Sunrise") else if (ms) "Terbenam" else "Sunset", 9.5f, 54f)
    }
    private fun feels(info: SmartWidgets.Info) {
        fill(track)
        canvas.drawPath(Path().apply { addRoundRect(16f, 9f, 28f, 50f, 6f, 6f, Path.Direction.CW); op(Path().apply { addCircle(22f, 52f, 11f, Path.Direction.CW) }, Path.Op.UNION) }, p)
        dot(22f, 52f, 7f, accent)
        // Between 0 and 40 °C, or the same span in Fahrenheit.
        val value = WidgetArtPolicy.number(info.value) ?: 0f
        val warm = ((if (DepthStore.prefs(c).getBoolean("weather_f", false)) (value - 32f) / 1.8f else value) / 40f).coerceIn(0f, 1f)
        line(22f, 50f, 22f, 44f - 29f * warm, 5f, accent)
        start(37f, 40f, 21f, info.value, room = 35f)
        start(37f, 55f, 10.5f, if (ms) "Terasa" else "Feels", muted, regular, 34f)
    }
    private fun aqi(info: SmartWidgets.Info) {
        val value = WidgetArtPolicy.number(info.value)?.roundToInt() ?: return plain(info, 76f)
        val band = WidgetArtPolicy.aqiBand(value)
        for (i in 0..5) { val from = -95f + i * 33f; arc(38f, 41f, 26f, from + 3f, from + 22f, if (i == band) 7f else 5f, fade(aqiColours[i], if (i == band) 1f else .45f)) }
        small(38f, 30f, "US AQI", 8f, 34f)
        text(38f, 50f, 20f, info.value, room = 36f)
        small(38f, 67f, WidgetArtPolicy.aqiWord(value, ms))
    }

    // ---- Time.

    private fun calendar(info: SmartWidgets.Info) {
        val day = LocalDate.now()
        box(10f, 10f, 46f, 56f, 12f, Color.WHITE)
        canvas.save(); canvas.clipRect(10f, 10f, 56f, 27f); box(10f, 10f, 46f, 30f, 12f, 0xffe04552.toInt()); canvas.restore()
        val kept = shadow; shadow = 0
        text(33f, 22.5f, 9.5f, day.format(DateTimeFormatter.ofPattern("EEE", Locale.getDefault())).uppercase(Locale.getDefault()), Color.WHITE, room = 38f)
        text(33f, 54f, 25f, day.dayOfMonth.toString(), INK)
        shadow = kept
        val event = info.detail.contains(" • ")
        if (event) {
            start(66f, 27f, 10.5f, info.detail.substringBefore(" • "), accent, room = 82f)
            wrap(66f, 33f, 82f, 12.5f, info.detail.substringAfter(" • "), 2)
        } else {
            start(66f, 27f, 10.5f, if (ms) "Kalendar" else "Calendar", accent, room = 82f)
            wrap(66f, 33f, 82f, 11.5f, info.detail, 2, face = regular)
        }
    }
    private fun date() {
        val day = LocalDate.now()
        text(38f, 21f, 11f, day.format(DateTimeFormatter.ofPattern("EEEE", Locale.getDefault())).uppercase(Locale.getDefault()), accent, room = 56f)
        text(38f, 52f, 35f, day.dayOfMonth.toString())
        small(38f, 67f, day.format(DateTimeFormatter.ofPattern("LLLL", Locale.getDefault())), 11f, 56f)
    }
    private fun alarm(info: SmartWidgets.Info) {
        val set = info.value.any { it.isDigit() }
        val colour = if (set) accent else muted
        stroke(colour, 3f); canvas.drawCircle(38f, 27f, 14f, p)
        path(2.6f, ink) { moveTo(38f, 19f); lineTo(38f, 27f); lineTo(43f, 30f) }
        path(3f, colour) { moveTo(21f, 17f); quadTo(23f, 12f, 28f, 10f); moveTo(55f, 17f); quadTo(53f, 12f, 48f, 10f) }
        if (!set) { text(38f, 60f, 12f, if (ms) "Tiada penggera" else "No alarm", face = regular); return }
        text(38f, 58f, 15f, info.value)
        small(38f, 70f, info.detail, 9.5f, 62f)
    }
    private fun zone() = runCatching { ZoneId.of(DepthStore.prefs(c).getString("smart_world_zone", ZoneId.systemDefault().id) ?: ZoneId.systemDefault().id) }.getOrDefault(ZoneId.of("UTC"))
    private fun city() = zone().id.substringAfterLast('/').replace('_', ' ')
    private fun world(info: SmartWidgets.Info) {
        val hour = ZonedDateTime.now(zone()).hour
        val globe = Path().apply { addCircle(38f, 24f, 16f, Path.Direction.CW) }
        dot(38f, 24f, 16f, 0xff7cc4f2.toInt())
        canvas.save(); canvas.clipPath(globe)
        shape(0xff5fbf8f.toInt()) { moveTo(25f, 16f); quadTo(33f, 11f, 36f, 18f); quadTo(37f, 24f, 30f, 28f); quadTo(23f, 24f, 25f, 16f); close(); moveTo(38f, 32f); quadTo(47f, 25f, 52f, 30f); lineTo(46f, 42f); quadTo(38f, 40f, 38f, 32f); close() }
        // Night covers the globe, dawn and dusk half of it.
        val dark = when (hour) { in 7..17 -> 12f; 5, 6, 18, 19 -> 0f; else -> -40f }
        shape(0xd9101a42.toInt()) { moveTo(38f + dark, 6f); quadTo(46f + dark, 24f, 38f + dark, 42f); lineTo(90f, 42f); lineTo(90f, 6f); close() }
        canvas.restore()
        if (dark < 0f) for ((x, y) in listOf(31f to 17f, 44f to 21f, 36f to 30f)) dot(x, y, 1.1f, Color.WHITE)
        text(38f, 57f, 14.5f, info.value)
        small(38f, 69.5f, city())
    }
    private fun analog(info: SmartWidgets.Info) {
        val now = ZonedDateTime.now(zone())
        dot(38f, 32f, 26f, track)
        for (i in 0..11) line(px(38f, if (i % 3 == 0) 21f else 23f, i * 30f), py(32f, if (i % 3 == 0) 21f else 23f, i * 30f), px(38f, 24f, i * 30f), py(32f, 24f, i * 30f), if (i % 3 == 0) 2f else 1f, ink)
        val minute = now.minute * 6f + now.second / 10f
        val hour = (now.hour % 12) * 30f + now.minute / 2f
        line(38f, 32f, px(38f, 12f, hour), py(32f, 12f, hour), 3.5f, ink)
        line(38f, 32f, px(38f, 19f, minute), py(32f, 19f, minute), 2.4f, ink)
        line(38f, 32f, px(38f, 20f, now.second * 6f), py(32f, 20f, now.second * 6f), 1.3f, accent)
        dot(38f, 32f, 2.6f, accent)
        text(38f, 71f, 10f, city(), face = regular, room = 54f)
    }
    private fun countdown(info: SmartWidgets.Info) {
        val end = DepthStore.prefs(c).getLong("smart_countdown_end", 0L)
        val left = end - System.currentTimeMillis()
        val part = if (end <= 0L) 25f / 60f else WidgetArtPolicy.hourPart(left)
        for (i in 0 until 40) line(px(38f, 27f, i * 9f), py(38f, 27f, i * 9f), px(38f, 31f, i * 9f), py(38f, 31f, i * 9f), 1.8f, if (i < part * 40f) accent else track)
        text(38f, 42f, 15.5f, if (end > 0L && left <= 0L) (if (ms) "Siap" else "Done") else info.value, room = 46f)
        small(38f, 54f, if (left > 0L) (if (ms) "lagi" else "left") else if (ms) "Ketik" else "Tap", 9.5f, 36f)
    }
    private fun hijri(info: SmartWidgets.Info) {
        shape(accent) { addCircle(58f, 17f, 9.5f, Path.Direction.CW); op(Path().apply { addCircle(62.5f, 13.5f, 8.5f, Path.Direction.CW) }, Path.Op.DIFFERENCE) }
        start(11f, 39f, 30f, info.value, room = 40f)
        start(11f, 54f, 11.5f, info.title, room = 56f)
        start(11f, 66f, 10f, info.detail, muted, regular, 54f)
    }
    private fun focus(info: SmartWidgets.Info) {
        val running = DepthStore.prefs(c).getLong("smart_focus_end", 0L) > System.currentTimeMillis()
        ring(39f, 38f, 25f, 6f, info.progress)
        text(39f, 42.5f, 13f, info.value, room = 40f)
        start(78f, 24f, 14f, if (ms) "Fokus" else "Focus", room = 72f)
        start(78f, 36f, 10f, if (running) (if (ms) "sedang berjalan" else "running") else if (ms) "sedia" else "ready", muted, regular, 72f)
        // The same places as [focusButton].
        dot(89f, 54f, 11f, track); dot(119f, 54f, 11f, track)
        if (running) { line(86.3f, 50f, 86.3f, 58f, 2.6f, ink); line(91.7f, 50f, 91.7f, 58f, 2.6f, ink) }
        else shape(ink) { moveTo(85.5f, 48.5f); lineTo(95f, 54f); lineTo(85.5f, 59.5f); close() }
        arc(119f, 54f, 4.8f, 50f, 330f, 1.9f, ink)
        shape(ink) { moveTo(px(119f, 4.8f, 2f), py(54f, 4.8f, 2f)); lineTo(px(119f, 8f, 50f), py(54f, 8f, 50f)); lineTo(px(119f, 1.6f, 50f), py(54f, 1.6f, 50f)); close() }
    }
    /** The touch area of Start (0) and Reset (1) on a focus tile in [r]. */
    fun focusButton(r: RectF, index: Int): RectF {
        val s = r.height() / WidgetArtPolicy.UNIT
        return if (index == 0) RectF(r.left + 72f * s, r.top + 28f * s, r.left + 104f * s, r.bottom) else RectF(r.left + 104f * s, r.top + 28f * s, r.right, r.bottom)
    }
    private fun reminder(info: SmartWidgets.Info, unlocked: Boolean) {
        val all = SmartWidgets.tasks(DepthStore.prefs(c))
        val open = all.count { !it.optBoolean("done") }
        if (all.isEmpty()) { dot(24f, 38f, 12f, accent); tick(24f, 38f, 1.7f); start(44f, 42f, 13f, if (ms) "Tiada peringatan" else "No reminders", room = 104f); return }
        // Open ones first; their text only while the phone is unlocked.
        val rows = all.sortedBy { it.optBoolean("done") }.take(3)
        val top = 38f - (rows.size - 1) * 9f
        for ((i, task) in rows.withIndex()) {
            val y = top + i * 18f; val done = task.optBoolean("done")
            if (done) { dot(19f, y, 7f, accent); tick(19f, y, 1f) } else { stroke(ink, 1.6f); canvas.drawCircle(19f, y, 6.3f, p) }
            if (unlocked) start(32f, y + 3.6f, 10.5f, task.optString("text"), if (done) muted else ink, regular, 70f)
            else box(32f, y - 2.5f, listOf(52f, 40f, 46f)[i], 5f, 2.5f, fade(ink, if (done) .28f else .75f))
        }
        end(147f, 42f, 30f, open.toString(), room = 38f)
        end(147f, 57f, 10f, if (ms) "belum siap" else "to do", muted, regular, 44f)
    }
    private fun tick(cx: Float, cy: Float, k: Float) = path(1.9f * k, 0xff153a33.toInt()) { moveTo(cx - 3.2f * k, cy + .3f * k); lineTo(cx - .8f * k, cy + 2.7f * k); lineTo(cx + 3.5f * k, cy - 2.3f * k) }

    // ---- Prayer, body and phone.

    private fun prayer(info: SmartWidgets.Info) {
        start(13f, 23f, 12f, info.title, accent, room = 52f)
        end(147f, 23f, 10f, info.detail, muted, regular, 80f)
        val (time, half) = WidgetArtPolicy.time(info.value)
        val w = start(13f, 43f, 19f, time, room = 90f)
        if (half.isNotEmpty()) start(17f + w, 43f, 10.5f, half, room = 40f)
        path(1.8f, track) { moveTo(14f, 67f); quadTo(79f, 45f, 144f, 67f) }
        val today = PrayerTimes.today(c) ?: return
        val times = PrayerPolicy.prayers.map { today[it] }
        val now = LocalTime.now().let { it.hour * 60 + it.minute }
        val next = times.indexOfFirst { it > now }
        for ((i, at) in times.withIndex()) {
            val u = .04f + .92f * (at - times.first()).toFloat() / (times.last() - times.first()).coerceAtLeast(1)
            val x = 14f + 130f * u; val y = 67f - 44f * u * (1f - u)
            // After Isyak the next prayer is tomorrow's first.
            if (i == next || next < 0 && i == 0) { dot(x, y, 7f, fade(accent, .32f)); dot(x, y, 4.3f, accent) } else dot(x, y, 2.8f, fade(ink, if (at <= now) .45f else .95f))
        }
    }
    private fun qibla(info: SmartWidgets.Info, extra: Extra) {
        val bearing = PrayerTimes.table(c)?.bearing ?: return plain(info, 76f)
        val turn = -(extra.heading ?: 0f)
        val arrow = bearing + turn
        val aligned = extra.heading != null && kotlin.math.abs(QiblaPolicy.turn(extra.heading, bearing)) < 4f
        dot(38f, 33f, 25f, track)
        for (i in 0 until 24) line(px(38f, 22f, i * 15f + turn), py(33f, 22f, i * 15f + turn), px(38f, 24f, i * 15f + turn), py(33f, 24f, i * 15f + turn), if (i == 0) 2.2f else 1f, fade(ink, if (i == 0) 1f else .6f))
        canvas.save(); canvas.rotate(arrow, 38f, 33f)
        shape(if (aligned) 0xff58dba4.toInt() else accent) { moveTo(38f, 18f); lineTo(44.5f, 43f); lineTo(38f, 39f); lineTo(31.5f, 43f); close() }
        canvas.restore()
        val x = px(38f, 25f, arrow); val y = py(33f, 25f, arrow)
        box(x - 6f, y - 6f, 12f, 12f, 2.5f, 0xfff4cf72.toInt()); box(x - 5f, y - 5f, 10f, 10f, 1.7f, 0xff16181d.toInt()); box(x - 5f, y - 2.3f, 10f, 1.7f, 0f, 0xfff4cf72.toInt())
        text(38f, 71f, 11f, "${bearing.roundToInt()}°" + if (extra.heading != null && !extra.reliable) " ?" else "", room = 50f)
    }
    private fun screenTime(info: SmartWidgets.Info) {
        phone(38f, 19f, 1.15f)
        text(38f, 50f, 16f, info.value, room = 62f)
        small(38f, 63f, if (ms) "skrin hari ini" else "screen today")
    }
    private fun count(info: SmartWidgets.Info) = Regex("\\d+").find(info.value)?.value?.toLongOrNull() ?: 0L
    private fun steps(info: SmartWidgets.Info) {
        ring(38f, 38f, 28f, 6.5f, info.progress)
        for (side in 0..1) { canvas.save(); canvas.translate(33.5f + side * 9f, 23f + side * 3f); canvas.rotate(if (side == 0) -8f else 8f)
            fill(accent); canvas.drawOval(-3f, -6.5f, 3f, 3f, p); canvas.drawOval(-2.2f, 4f, 2.2f, 8f, p); canvas.restore() }
        text(38f, 49f, 14f, "%,d".format(Locale.getDefault(), count(info)), room = 44f)
    }
    private fun health(info: SmartWidgets.Info) {
        start(13f, 24f, 10.5f, if (ms) "Langkah dikesan" else "Steps counted", muted, regular, 104f)
        start(13f, 48f, 23f, "%,d".format(Locale.getDefault(), count(info)), room = 84f)
        end(145f, 48f, 10.5f, "/ 10,000", muted, regular, 46f)
        shape(accent) { moveTo(135.5f, 27f); cubicTo(123f, 18f, 127f, 10.5f, 131.5f, 10.5f); cubicTo(134f, 10.5f, 135.2f, 12f, 135.5f, 13.5f); cubicTo(135.8f, 12f, 137f, 10.5f, 139.5f, 10.5f); cubicTo(144f, 10.5f, 148f, 18f, 135.5f, 27f); close() }
        for (i in 0 until 20) box(13f + i * 6.7f, 57f, 4.5f, 9f, 2.25f, if (i < info.progress * 20f) accent else track)
    }
    private fun connectivity(info: SmartWidgets.Info) {
        val offline = info.value == "Offline"
        val colour = if (offline) track else accent
        if (info.value == "Mobile") for (i in 0..3) box(20f + i * 10f, 36f - i * 7f, 6f, 10f + i * 7f, 2f, colour)
        else { for (i in 0..2) arc(38f, 41f, 8f + i * 9f, -45f, 45f, 4f, colour); dot(38f, 41f, 3.6f, colour) }
        if (offline) line(21f, 12f, 55f, 46f, 3f, ink)
        text(38f, 64f, 12.5f, when (info.value) { "Mobile" -> if (ms) "Data" else "Mobile"; "Offline" -> if (ms) "Tiada talian" else "Offline"; "Connected" -> if (ms) "Bersambung" else "Connected"; else -> info.value })
    }
    private fun battery(w: Float) {
        val items = NamedBattery.items(c)
        fun level(percent: Int) = if (shadow != 0 && ink != Color.WHITE) when { percent <= 15 -> 0xffb3261e.toInt(); percent <= 30 -> 0xff9a5b00.toInt(); else -> 0xff16804c.toInt() }
            else when { percent <= 15 -> 0xffff7d7d.toInt(); percent <= 30 -> 0xffffb45e.toInt(); else -> 0xff7ef0a2.toInt() }
        val cell = w / items.size
        // A single ring has the whole tile; more of them share it.
        val radius = if (items.size == 1) 22f else min(19f, cell * .38f)
        for ((i, item) in items.withIndex()) {
            val cx = cell * (i + .5f)
            ring(cx, 31f, radius, 5f, item.percent / 100f, level(item.percent))
            text(cx, if (item.charging) 33f else 35f, if (items.size == 1) 13f else 11.5f, if (item.percent >= 0) "${item.percent}%" else "—", room = radius * 1.5f)
            if (item.charging) bolt(cx, 42f, 10f, level(100))
            small(cx, if (items.size == 1) 69f else 66f, item.name, room = cell - 10f)
        }
    }
    private fun device(info: SmartWidgets.Info) {
        phone(23f, 38f, 2.3f)
        val free = Regex("(\\d+) MB").find(info.detail)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        start(46f, 22f, 10.5f, if (ms) "Storan" else "Storage", muted, regular, 56f)
        end(145f, 22f, 10.5f, "${(info.progress * 100f).roundToInt()}%", room = 40f)
        meter(46f, 27f, 99f, info.progress)
        start(46f, 51f, 10.5f, if (ms) "RAM bebas" else "RAM free", muted, regular, 56f)
        end(145f, 51f, 10.5f, "%.1f GB".format(Locale.getDefault(), free / 1024f), room = 46f)
        meter(46f, 56f, 99f, if (memory > 0L) (free * 1048576f / memory).coerceIn(0f, 1f) else 0f)
    }

    // ---- Pictures and words.

    private fun photo(picture: (Canvas, RectF) -> Boolean) {
        fun print(angle: Float, colour: Int, left: Float) { canvas.save(); canvas.rotate(angle, 44f, 38f); box(left, 9f, 47f, 57f, 5f, colour) }
        print(-9f, 0xb0ffffff.toInt(), 19f); canvas.restore()
        print(5f, Color.WHITE, 22f)
        val frame = RectF(26f, 13f, 65f, 53f)
        box(frame.left, frame.top, frame.width(), frame.height(), 3f, 0xffc9d2e3.toInt())
        picture(canvas, frame)
        canvas.restore()
        start(84f, 36f, 14f, if (ms) "Kenangan" else "Memories", room = 66f)
        start(84f, 51f, 10.5f, if (ms) "Gambar kau" else "Your photo", muted, regular, 66f)
    }
    private fun signature(info: SmartWidgets.Info) {
        text(79f, 44f, 31f, info.value, face = script, room = 136f)
        path(2f, accent) { moveTo(35f, 56f); quadTo(72f, 47f, 100f, 54f); quadTo(121f, 59f, 126f, 51f) }
    }
    private fun stack(info: SmartWidgets.Info) {
        text(35f, 25f, 10f, StudioLocale.t(c, info.title.removePrefix("STACK · ")), accent, room = 52f)
        val value = info.value.substringBefore("·").trim()
        if (value.length <= 9) text(35f, 48f, 17f, value, room = 54f) else wrap(8f, 32f, 54f, 12f, value, 2, centre = true)
        for (i in 0..2) box(66f, if (i == 0) 22f else 27f + i * 9f, 4f, if (i == 0) 9f else 4f, 2f, if (i == 0) ink else track)
    }
    private fun circle() {
        ring(38f, 38f, 33f, 2f, LocalTime.now().toSecondOfDay() / 86400f, ink)
        text(38f, 40f, 17f, android.text.format.DateFormat.getTimeFormat(c).format(java.util.Date()), room = 56f)
        small(38f, 53f, SmartWidgets.glassText(c), 9.5f, 48f)
    }
    private fun rect() {
        line(12f, 20f, 12f, 56f, 3f, ink)
        val value = SmartWidgets.glassText(c)
        t.reset(); t.textSize = 17f; t.typeface = bold
        if (t.measureText(value) <= 128f) start(23f, 44f, 17f, value) else wrap(23f, 20f, 128f, 15f, value, 2)
    }
    private fun inline() {
        val w = text(79f, 42.5f, 13.5f, SmartWidgets.glassText(c), room = 112f) / 2f
        line(79f - w - 10f, 38f, max(6f, 79f - w - 26f), 38f, 1.5f, fade(ink, .6f))
        line(79f + w + 10f, 38f, min(152f, 79f + w + 26f), 38f, 1.5f, fade(ink, .6f))
    }
}
