package com.lockstudio.depth

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import org.xmlpull.v1.XmlPullParser
import kotlin.math.abs

/** Accent colours of the settings screens. "Auto" picks the one closest to the wallpaper. */
internal object FlowAccent {
    const val KEY = "app_accent"
    private const val AUTO_KEY = "app_accent_auto"
    private const val REVISION_KEY = "app_accent_revision"
    val ids = listOf("lavender", "pink", "peach", "gold", "mint", "cyan")
    val choices = listOf("auto") + ids
    private val hues = floatArrayOf(237f, 342f, 22f, 42f, 141f, 192f)
    private val styles = intArrayOf(R.style.FlowAccent_Lavender, R.style.FlowAccent_Pink, R.style.FlowAccent_Peach,
        R.style.FlowAccent_Gold, R.style.FlowAccent_Mint, R.style.FlowAccent_Cyan)

    /** Accent nearest to the strongest hue; lavender when the picture has almost no colour. */
    fun nearest(pixels: IntArray): String {
        val weight = FloatArray(ids.size)
        for (pixel in pixels) {
            val r = (pixel shr 16 and 255) / 255f
            val g = (pixel shr 8 and 255) / 255f
            val b = (pixel and 255) / 255f
            val high = maxOf(r, g, b)
            val span = high - minOf(r, g, b)
            if (span < .12f) continue
            val hue = when (high) {
                r -> 60f * ((g - b) / span)
                g -> 60f * ((b - r) / span + 2f)
                else -> 60f * ((r - g) / span + 4f)
            }.let { if (it < 0f) it + 360f else it }
            val best = hues.indices.minBy { val d = abs(hues[it] - hue); minOf(d, 360f - d) }
            weight[best] += span
        }
        val top = weight.indices.maxBy { weight[it] }
        return if (weight[top] < pixels.size * .02f) ids[0] else ids[top]
    }

    /** Recomputes the automatic accent once for each saved wallpaper. */
    fun follow(prefs: SharedPreferences, wallpaper: Bitmap?) {
        val revision = prefs.getLong("revision", 0L)
        if (wallpaper == null || wallpaper.isRecycled || prefs.getLong(REVISION_KEY, -1L) == revision) return
        val small = Bitmap.createScaledBitmap(wallpaper, 24, 24, true)
        val pixels = IntArray(24 * 24)
        small.getPixels(pixels, 0, 24, 0, 0, 24, 24)
        if (small !== wallpaper) small.recycle()
        prefs.edit().putString(AUTO_KEY, nearest(pixels)).putLong(REVISION_KEY, revision).apply()
    }

    fun style(prefs: SharedPreferences): Int {
        val chosen = prefs.getString(KEY, "auto")
        val id = if (chosen in ids) chosen else prefs.getString(AUTO_KEY, ids[0])
        return styles[ids.indexOf(id).coerceAtLeast(0)]
    }
}

private fun themeColor(theme: Resources.Theme, attr: Int): Int? {
    val value = TypedValue()
    return if (theme.resolveAttribute(attr, value, true)) value.data else null
}

/** Shared look of the settings screens. Presentation only; callers own every action. */
internal object FlowUi {
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun dp(c: Context, n: Int) = (n * c.resources.displayMetrics.density + .5f).toInt()
    fun background(c: Context) = c.getColor(R.color.flow_background)
    fun sheet(c: Context) = c.getColor(R.color.flow_sheet)
    fun surface(c: Context) = c.getColor(R.color.flow_surface)
    fun raised(c: Context) = c.getColor(R.color.flow_raised)
    fun outline(c: Context) = c.getColor(R.color.flow_outline)
    fun ink(c: Context) = c.getColor(R.color.flow_ink)
    fun muted(c: Context) = c.getColor(R.color.flow_muted)
    fun accent(c: Context) = themed(c, R.attr.flowAccent)
    fun onAccent(c: Context) = themed(c, R.attr.flowOnAccent)
    fun container(c: Context) = themed(c, R.attr.flowContainer)
    fun top(c: Context) = themed(c, R.attr.flowTop)
    private fun themed(c: Context, attr: Int) = themeColor(c.theme, attr) ?: Color.WHITE

    /** Call before any view is created. */
    fun apply(a: Activity) = a.theme.applyStyle(FlowAccent.style(DepthStore.prefs(a)), true)

    /** Soft accent glow behind the header, fading into the dark page. */
    fun page(a: Activity, view: View) {
        view.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(top(a), background(a), background(a), background(a)))
        a.window.statusBarColor = top(a)
    }

    fun shape(c: Context, color: Int, radius: Int, stroke: Int = 0) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(c, radius).toFloat()
        if (stroke != 0) setStroke(dp(c, 1), stroke)
    }
    fun pill(c: Context, color: Int, radius: Int = 24, stroke: Int = 0): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x33ffffff), shape(c, color, radius, stroke), shape(c, Color.WHITE, radius))
    /** Touch feedback for a row that lies on a [FlowGroup]. */
    fun touch(c: Context): Drawable =
        RippleDrawable(ColorStateList.valueOf(0x26ffffff), null, shape(c, Color.WHITE, 20))

    fun icon(c: Context, res: Int, color: Int, size: Int = 22): Drawable = c.getDrawable(res)!!.mutate().apply {
        setTint(color)
        setBounds(0, 0, dp(c, size), dp(c, size))
    }

    /** Title, optional value below it, and a chevron. */
    fun row(view: TextView, title: String, value: String = "") {
        val head = title.removeSuffix("›").trimEnd()
        val text = if (value.isBlank()) head else head + "\n" + value
        val split = text.indexOf('\n')
        view.text = if (split < 0) text else SpannableString(text).apply {
            setSpan(RelativeSizeSpan(.85f), split, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(muted(view.context)), split, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
    fun rowStyle(view: TextView, icon: Int = 0) {
        val c = view.context
        view.background = touch(c)
        view.isAllCaps = false
        view.textSize = 15f
        view.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        view.setTextColor(ink(c))
        view.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        view.setLineSpacing(dp(c, 2).toFloat(), 1f)
        view.minHeight = dp(c, 58)
        view.minimumHeight = dp(c, 58)
        view.compoundDrawablePadding = dp(c, 16)
        view.setCompoundDrawablesRelative(if (icon == 0) null else icon(c, icon, accent(c)), null,
            icon(c, R.drawable.flow_ic_chevron, muted(c), 20), null)
        start(view)
    }

    /** Filled chip for a choice in a horizontal group. */
    fun chip(view: RadioButton) {
        val c = view.context
        view.buttonDrawable = null
        view.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_checked), shape(c, accent(c), 12))
            addState(intArrayOf(), shape(c, raised(c), 12))
        }
        view.setTextColor(ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(onAccent(c), ink(c))))
        view.typeface = medium
        view.textSize = 13f
        view.gravity = Gravity.CENTER
        view.minHeight = dp(c, 40)
        view.minimumHeight = dp(c, 40)
        view.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8))
    }

    /** Side margins for a single control that fills a dialog. */
    fun padded(view: View): View = FrameLayout(view.context).apply {
        setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 6))
        addView(view, FrameLayout.LayoutParams(-1, -2))
    }

    /** Marks a view that begins its own block in a [FlowGroup]. */
    fun <T : View> start(view: T): T = view.apply { setTag(R.id.flow_part, "start") }
    /** Marks a view that lies on the page itself, between blocks. */
    fun <T : View> bare(view: T): T = view.apply { setTag(R.id.flow_part, "bare") }
}

/**
 * A list of settings drawn as stacked blocks with a hairline gap, large outer corners and small
 * inner ones. A switch or a marked row begins a block; anything else joins the block above it.
 */
internal class FlowGroup(context: Context, private val padded: Boolean = true) : LinearLayout(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = FlowUi.surface(context) }
    private val path = Path()
    private val radii = FloatArray(8)

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        if (padded) setPadding(FlowUi.dp(context, 14), 0, FlowUi.dp(context, 14), 0)
    }

    override fun onViewAdded(child: View) {
        super.onViewAdded(child)
        if (part(child) != null) return
        val lp = child.layoutParams as LayoutParams
        if (lp.topMargin == 0 && lp.bottomMargin == 0) {
            lp.topMargin = FlowUi.dp(context, 6)
            lp.bottomMargin = FlowUi.dp(context, 6)
        }
        if (!padded && lp.leftMargin == 0 && lp.rightMargin == 0) {
            lp.leftMargin = FlowUi.dp(context, 16)
            lp.rightMargin = FlowUi.dp(context, 16)
        }
    }
    private fun part(v: View): String? = v.getTag(R.id.flow_part) as? String ?: if (v is Switch) "start" else null

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val gap = FlowUi.dp(context, 1).toFloat()
        var top = Float.NaN
        var bottom = 0f
        var first = true
        fun flush(last: Boolean) {
            if (top.isNaN()) return
            val big = FlowUi.dp(context, 24).toFloat()
            val small = FlowUi.dp(context, 5).toFloat()
            radii.fill(if (first) big else small, 0, 4)
            radii.fill(if (last) big else small, 4, 8)
            path.rewind()
            path.addRoundRect(0f, top + if (first) 0f else gap, width.toFloat(), bottom - if (last) 0f else gap, radii, Path.Direction.CW)
            canvas.drawPath(path, paint)
            top = Float.NaN
            first = last
        }
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == View.GONE) continue
            val part = part(child)
            if (part == "bare") { flush(true); first = true; continue }
            if (part == "start") flush(false)
            val lp = child.layoutParams as ViewGroup.MarginLayoutParams
            if (top.isNaN()) top = (child.top - lp.topMargin).toFloat()
            bottom = (child.bottom + lp.bottomMargin).toFloat()
        }
        flush(true)
    }
}

/** Thick two-part slider track with a gap around the handle. The seek bar supplies the level. */
class FlowSliderTrack : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var active = Color.WHITE
    private var rest = Color.DKGRAY
    private var density = 1f
    private var opacity = 255
    private val box = RectF()

    override fun inflate(r: Resources, parser: XmlPullParser, attrs: AttributeSet, theme: Resources.Theme?) {
        super.inflate(r, parser, attrs, theme)
        density = r.displayMetrics.density
        if (theme != null) applyTheme(theme)
    }
    // Resources inflate without a theme first and hand it over here.
    override fun canApplyTheme() = true
    override fun applyTheme(theme: Resources.Theme) {
        super.applyTheme(theme)
        active = themeColor(theme, R.attr.flowAccent) ?: active
        rest = themeColor(theme, R.attr.flowContainer) ?: rest
    }
    override fun onLevelChange(level: Int): Boolean { invalidateSelf(); return true }
    override fun draw(canvas: Canvas) {
        val b = bounds
        val rtl = layoutDirection == View.LAYOUT_DIRECTION_RTL
        val split = b.width() * (level / 10000f)
        val gap = 6f * density
        bar(canvas, 0f, split - gap, active, rtl)
        bar(canvas, split + gap, b.width().toFloat(), rest, rtl)
    }
    private fun bar(canvas: Canvas, from: Float, to: Float, color: Int, rtl: Boolean) {
        if (to - from < density) return
        val b = bounds
        paint.color = color
        paint.alpha = opacity
        if (rtl) box.set(b.right - to, b.top.toFloat(), b.right - from, b.bottom.toFloat())
        else box.set(b.left + from, b.top.toFloat(), b.left + to, b.bottom.toFloat())
        val radius = minOf(box.height(), box.width()) / 2f
        canvas.drawRoundRect(box, radius, radius, paint)
    }
    override fun setAlpha(alpha: Int) { opacity = alpha; invalidateSelf() }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
