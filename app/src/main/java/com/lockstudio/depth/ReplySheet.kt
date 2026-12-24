package com.lockstudio.depth

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.WindowInsetsAnimation
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.max

/** Colours for the reply sheet, taken from the source app's own notification colour. */
internal object ReplyAccent {
    const val FALLBACK = 0xff3d8bff.toInt()

    private fun channel(color: Int, shift: Int) = color ushr shift and 0xff

    fun mix(from: Int, to: Int, amount: Float): Int {
        fun part(shift: Int) = (channel(from, shift) + (channel(to, shift) - channel(from, shift)) * amount).toInt() shl shift
        return 0xff000000.toInt() or part(16) or part(8) or part(0)
    }

    fun luminance(color: Int): Float {
        fun linear(shift: Int): Double {
            val v = channel(color, shift) / 255.0
            return if (v <= 0.04045) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        }
        return (0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)).toFloat()
    }

    /** Grey, black and unset colours say nothing about the app, so they use the fallback. */
    fun of(notificationColor: Int): Int {
        val parts = listOf(16, 8, 0).map { channel(notificationColor, it) }
        val high = parts.max()
        if (high < 40 || (high - parts.min()) < high * 0.25f) return FALLBACK
        val solid = notificationColor or 0xff000000.toInt()
        return if (luminance(solid) < 0.1f) mix(solid, Color.WHITE, 0.3f) else solid
    }

    /** Arrow colour with the stronger contrast on [accent], preferring white. */
    fun on(accent: Int): Int = if (luminance(accent) < 0.3f) Color.WHITE else 0xff11151d.toInt()
}

/**
 * Reply composer shown above the keyboard, on the lock screen and in the
 * authenticated notification center. It only collects the text: [onSend] runs
 * after the sheet has closed, and the caller handles Android authentication.
 */
internal class ReplySheet(
    private val host: Activity,
    private val entry: LockNotificationService.Companion.Entry,
    private val needsUnlock: Boolean,
    private val onSend: (String) -> Unit
) : Dialog(host, R.style.Theme_LockStudio_ReplySheet) {
    private val ms = StudioLocale.ms(host)
    private val light = NotificationLooks.light(host)
    private val motion = IntelligentStudio.motion(host)
    private val accent = ReplyAccent.of(entry.dotColor)
    private val ink = IosNotificationCard.primary(light)
    private val faint = IosNotificationCard.secondary(light)
    private val fieldFill = if (light) 0x12000000 else 0x1fffffff

    private lateinit var stage: FrameLayout
    private lateinit var card: LinearLayout
    private lateinit var input: EditText
    private lateinit var send: SendButton
    private lateinit var message: View
    private lateinit var chips: View
    private var closing = false

    private fun dp(v: Float) = (v * host.resources.displayMetrics.density + 0.5f).toInt()
    private fun say(malay: String, english: String) = if (ms) malay else english
    private fun shape(color: Int, radius: Float) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun pressable(color: Int, radius: Float) = RippleDrawable(
        ColorStateList.valueOf(if (light) 0x22000000 else 0x33ffffff), shape(color, radius), shape(Color.WHITE, radius))

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        configureWindow()
        build()
        setContentView(stage)
        window?.setLayout(-1, -1)
        followKeyboard()
        input.requestFocus()
        if (motion) {
            card.alpha = 0f
            card.scaleX = 0.94f; card.scaleY = 0.94f
            card.translationY = dp(56f).toFloat()
            card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(360L).setInterpolator(OvershootInterpolator(0.9f)).start()
        }
    }

    @Suppress("DEPRECATION")
    private fun configureWindow() {
        val w = window ?: return
        // The draft and the message stay out of screenshots and screen recordings.
        w.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        w.setDimAmount(if (light) 0.32f else 0.5f)
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        w.attributes = w.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            if (Build.VERSION.SDK_INT >= 31) blurBehindRadius = dp(24f)
        }
        // Devices without window blur ignore this flag and keep the dim layer.
        if (Build.VERSION.SDK_INT >= 31) w.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false)
        else w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false, lines: Int = 1) =
        TextView(host).apply {
            text = value
            textSize = size
            setTextColor(color)
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
            if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

    private fun build() {
        val name = IosNotificationCard.heading(host, entry)
        card = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(14f))
            background = shape(if (light) 0xf7f6f7fb.toInt() else 0xf51a1f2a.toInt(), 30f).apply {
                setStroke(dp(1f), if (light) 0xb3ffffff.toInt() else 0x24ffffff)
            }
            elevation = dp(18f).toFloat()
            isClickable = true // Taps on the card must not reach the dismissing backdrop.
            accessibilityPaneTitle = StudioLocale.t(host, "Balas") + " " + name
        }
        card.addView(header(name))
        message = bubble()
        card.addView(message, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14f) })
        chips = quickReplies()
        card.addView(chips, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        card.addView(composer(name), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6f) })
        if (needsUnlock) card.addView(
            text(say("Telefon akan minta buka kunci sebelum hantar", "Your phone asks you to unlock before sending"), 11.5f, faint, lines = 2)
                .apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })

        stage = FrameLayout(host).apply {
            // A tap outside never throws away text that has been typed.
            setOnClickListener { if (input.text.isBlank()) close() else hideKeyboard() }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            val width = minOf(host.resources.displayMetrics.widthPixels - dp(20f), dp(520f))
            addView(card, FrameLayout.LayoutParams(width, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        }
    }

    private fun header(name: String) = LinearLayout(host).apply {
        gravity = Gravity.CENTER_VERTICAL
        val icon = entry.appIcon?.takeUnless { it.isRecycled }
        addView(if (icon != null) ImageView(host).apply {
            setImageBitmap(icon)
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) =
                    outline.setRoundRect(0, 0, view.width, view.height, dp(12f).toFloat())
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } else text(name.take(1).uppercase(), 18f, ReplyAccent.on(accent), true).apply {
            gravity = Gravity.CENTER
            background = shape(accent, 12f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(42f), dp(42f)))
        addView(LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(name, 17f, ink, true))
            addView(text(IosNotificationCard.source(host, entry) + " · " + IosNotificationCard.time(host, entry), 12.5f, faint))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12f); marginEnd = dp(8f) })
        addView(CrossButton(host).apply {
            background = pressable(fieldFill, 18f)
            contentDescription = StudioLocale.t(host, "Tutup")
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(dp(36f), dp(36f)))
    }

    private fun bubble() = text(IosNotificationCard.body(host, entry), 15f, IosNotificationCard.bodyColor(light), lines = 3).apply {
        setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        setLineSpacing(dp(2f).toFloat(), 1f)
        val r = dp(20f).toFloat()
        val tail = dp(6f).toFloat()
        background = GradientDrawable().apply {
            setColor(ReplyAccent.mix(if (light) 0xffeceef4.toInt() else 0xff2a303d.toInt(), accent, 0.14f))
            cornerRadii = floatArrayOf(r, r, r, r, r, r, tail, tail)
        }
    }

    private fun quickReplies() = HorizontalScrollView(host).apply {
        isHorizontalScrollBarEnabled = false
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(20f))
        val row = LinearLayout(host)
        val words = if (ms) listOf("Ok 👍", "Kejap ya", "Dalam perjalanan", "Nanti aku call", "Terima kasih 🙏")
            else listOf("Ok 👍", "One moment", "On my way", "I'll call you later", "Thank you 🙏")
        for (word in words) row.addView(FrameLayout(host).apply {
            // A 48dp touch area around the smaller visible chip.
            setPadding(0, dp(6f), dp(8f), dp(6f))
            addView(text(word, 13.5f, ink).apply {
                gravity = Gravity.CENTER
                setPadding(dp(14f), 0, dp(14f), 0)
                background = pressable(fieldFill, 18f)
                isDuplicateParentStateEnabled = true
            }, FrameLayout.LayoutParams(-2, dp(36f)))
            contentDescription = word
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                insert(word)
            }
        })
        addView(row)
    }

    private fun insert(word: String) {
        val now = input.text
        val gap = if (now.isEmpty() || now.last().isWhitespace()) "" else " "
        now.append(gap + word)
        input.setSelection(now.length)
    }

    private fun composer(name: String) = LinearLayout(host).apply {
        gravity = Gravity.BOTTOM
        background = shape(fieldFill, 26f)
        setPadding(dp(18f), dp(4f), dp(4f), dp(4f))
        input = EditText(host).apply {
            hint = say("Balas $name…", "Reply to $name…")
            textSize = 16f
            setTextColor(ink)
            setHintTextColor(faint)
            background = null
            maxLines = 4
            minHeight = dp(44f)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9f), dp(8f), dp(9f))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            filters = arrayOf(InputFilter.LengthFilter(2000))
            isSaveEnabled = false
            highlightColor = accent and 0x00ffffff or 0x55000000
            if (Build.VERSION.SDK_INT >= 29) textCursorDrawable = shape(accent, 1f).apply { setSize(dp(2f), dp(20f)) }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = send.ready(!s.isNullOrBlank())
            })
        }
        addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        send = SendButton(host).apply {
            contentDescription = StudioLocale.t(host, "Hantar")
            setOnClickListener { submit() }
            ready(false)
        }
        addView(send, LinearLayout.LayoutParams(dp(44f), dp(44f)))
    }

    private fun submit() {
        val draft = input.text.toString().trim()
        if (draft.isEmpty() || closing) return
        send.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        close { onSend(draft) }
    }

    private fun hideKeyboard() {
        host.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(input.windowToken, 0)
    }

    private fun close(after: () -> Unit = {}) {
        if (closing) return
        closing = true
        hideKeyboard()
        val done = { if (isShowing) dismiss(); after() }
        if (!motion) { done(); return }
        card.animate().alpha(0f).scaleX(0.96f).scaleY(0.96f).translationY(dp(40f).toFloat())
            .setDuration(150L).setInterpolator(DecelerateInterpolator()).withEndAction(done).start()
    }

    @Deprecated("Closes with the same motion as the close button")
    override fun onBackPressed() = close()

    /** Keeps the card just above the keyboard, moving with it on Android 11 and later. */
    @Suppress("DEPRECATION")
    private fun followKeyboard() {
        var bottom = 0
        stage.setOnApplyWindowInsetsListener { _, insets ->
            val top: Int
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                top = bars.top
                bottom = max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom)
            } else {
                top = insets.systemWindowInsetTop
                bottom = insets.systemWindowInsetBottom
            }
            stage.setPadding(0, top, 0, bottom + dp(10f))
            stage.post { fit() }
            insets
        }
        if (Build.VERSION.SDK_INT < 30 || !motion) return
        stage.setWindowInsetsAnimationCallback(object : WindowInsetsAnimation.Callback(DISPATCH_MODE_STOP) {
            private var before = 0
            override fun onPrepare(animation: WindowInsetsAnimation) { before = bottom }
            override fun onStart(animation: WindowInsetsAnimation, bounds: WindowInsetsAnimation.Bounds): WindowInsetsAnimation.Bounds {
                stage.translationY = (bottom - before).toFloat()
                return bounds
            }
            override fun onProgress(insets: WindowInsets, running: MutableList<WindowInsetsAnimation>): WindowInsets {
                val now = max(insets.getInsets(WindowInsets.Type.ime()).bottom,
                    insets.getInsets(WindowInsets.Type.systemBars()).bottom)
                stage.translationY = (bottom - now).toFloat()
                return insets
            }
            override fun onEnd(animation: WindowInsetsAnimation) { stage.translationY = 0f }
        })
    }

    /** On short screens the text field matters most, so the extras give way to it. */
    private fun fit() {
        val room = stage.height - stage.paddingTop - stage.paddingBottom
        if (room <= 0) return
        val scale = host.resources.configuration.fontScale.coerceAtLeast(1f)
        val showChips = if (room >= dp(230f * scale)) View.VISIBLE else View.GONE
        val showMessage = if (room >= dp(320f * scale)) View.VISIBLE else View.GONE
        if (chips.visibility != showChips) chips.visibility = showChips
        if (message.visibility != showMessage) message.visibility = showMessage
    }

    private inner class SendButton(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arrow = Path()
        private var ready = true

        fun ready(value: Boolean) {
            if (value == ready) return
            ready = value
            isEnabled = value
            background = if (value) RippleDrawable(ColorStateList.valueOf(0x44ffffff),
                GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(ReplyAccent.mix(accent, Color.WHITE, 0.16f), accent)).apply { shape = GradientDrawable.OVAL }, null)
            else shape(fieldFill, 22f)
            invalidate()
            if (value && motion && isLaidOut) {
                scaleX = 0.82f; scaleY = 0.82f
                animate().scaleX(1f).scaleY(1f).setDuration(260L).setInterpolator(OvershootInterpolator(2.4f)).start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val u = width / 44f
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.6f * u
            paint.strokeCap = Paint.Cap.ROUND
            paint.strokeJoin = Paint.Join.ROUND
            paint.color = if (ready) ReplyAccent.on(accent) else faint
            arrow.rewind()
            arrow.moveTo(cx, cy + 8f * u); arrow.lineTo(cx, cy - 8f * u)
            arrow.moveTo(cx - 6.5f * u, cy - 1.5f * u); arrow.lineTo(cx, cy - 8f * u); arrow.lineTo(cx + 6.5f * u, cy - 1.5f * u)
            canvas.drawPath(arrow, paint)
        }

        override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
    }

    private inner class CrossButton(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = width * 0.14f
            paint.strokeWidth = width * 0.055f
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = faint
            canvas.drawLine(cx - r, cy - r, cx + r, cy + r, paint)
            canvas.drawLine(cx + r, cy - r, cx - r, cy + r, paint)
        }

        override fun getAccessibilityClassName(): CharSequence = "android.widget.Button"
    }
}
