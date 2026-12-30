package com.lockstudio.depth

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import java.lang.ref.WeakReference
import kotlin.math.abs

// [BARU] GlassLock-inspired lifecycle: one user-enabled decorative activity
// per actual screen-off cycle. All session access is on the main thread.
internal object NativeLockSession {
    var token = 0L
        private set
    var layers: DepthStore.Layers? = null
    var consumed = true
        private set
    // [BARU] A phone call interrupts the visual session without unlocking Android.
    var waitingForCallEnd = false
        private set
    // [BARU] One extra relaunch if the closing call screen displaces the first one.
    private var recoveredAt = 0L
    private var retried = false
    var retryFrom = 0L
        private set
    /** The user left the screen of an answered call, so LockStudio may show while that call goes on. */
    var besideCall = false
    private var active: WeakReference<NativeLockActivity>? = null

    /** How long ago this lock began. */
    fun ageMs() = (SystemClock.elapsedRealtimeNanos() - token) / 1_000_000L

    fun arm(): Long {
        clear()
        token = SystemClock.elapsedRealtimeNanos()
        consumed = false
        return token
    }

    /** The service has just prepared this session for the current sleep. */
    fun justArmed() = !consumed && SystemClock.elapsedRealtimeNanos() - token < 2_000_000_000L

    fun valid(id: Long): Boolean = id != 0L && id == token && !consumed

    fun hasActivity(): Boolean = active?.get()?.let { !it.isFinishing && !it.isDestroyed } == true

    /** The user can see and use it. */
    fun isInFront(): Boolean = hasActivity() && active?.get()?.isCovered() == false

    // [BARU] The lock screen exists but another app is in front of it.
    fun isCovered(): Boolean = hasActivity() && active?.get()?.isCovered() == true

    fun attach(id: Long, activity: NativeLockActivity): Boolean {
        if (!valid(id) || (hasActivity() && active?.get() !== activity)) return false
        active = WeakReference(activity)
        return true
    }

    /** The wallpaper changed while the lock screen is showing. */
    fun renew(artwork: DepthStore.Layers) {
        if (consumed || layers === artwork) return
        if (layers != null) layers = artwork
        active?.get()?.renew(artwork)
    }

    fun release(activity: NativeLockActivity) {
        if (active?.get() !== activity) return
        active = null
        consumed = true
        waitingForCallEnd = false
        layers = null
    }

    // [BARU] Preserve only a valid session interrupted by call audio.
    fun markCallInterrupted() {
        if (consumed || token == 0L) return
        val current = active?.get()
        if (current != null) {
            current.yieldForCall()
        } else {
            waitingForCallEnd = true
        }
    }

    fun detachForCall(activity: NativeLockActivity): Boolean {
        if (active?.get() !== activity || consumed) return false
        active = null
        besideCall = false
        waitingForCallEnd = true
        return true
    }

    fun takeCallRecovery(): Boolean {
        if (consumed || !waitingForCallEnd || hasActivity()) return false
        waitingForCallEnd = false
        retryFrom = 0L
        recoveredAt = SystemClock.elapsedRealtime()
        return true
    }

    // [BARU] True once per lock cycle, and only right after a call recovery.
    fun displacedAfterCall(): Boolean =
        !retried && CallRecoveryPolicy.earlyStop(recoveredAt, SystemClock.elapsedRealtime())

    fun retryAfterCall() {
        retried = true
        retryFrom = SystemClock.elapsedRealtime()
    }

    fun clear() {
        besideCall = false
        recoveredAt = 0L
        retried = false
        retryFrom = 0L
        val previous = active?.get()
        active = null
        consumed = true
        token = 0L
        waitingForCallEnd = false
        layers = null
        previous?.closeWithoutUnlock()
    }

    fun userPresent() {
        val current = active?.get()
        if (current != null) current.checkSystemState()
        else clear()
    }

    /** A call is going on and LockStudio must keep out of its way. */
    fun callHasScreen(context: Context) = !besideCall && callActive(context)

    // Best-effort call guard, without READ_PHONE_STATE or access to call data.
    fun callActive(context: Context): Boolean = try {
        CallRecoveryPolicy.active(context.getSystemService(AudioManager::class.java).mode)
    } catch (_: Exception) {
        false
    }
}

// [BARU] One full-bleed artwork Activity above keyguard, as in GlassLock.
// No custom credentials, no credential collection and no app-level biometric prompt.
class NativeLockActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { DepthStore.prefs(this) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val renderer = DepthRenderer()
    private var artwork: DepthStore.Layers? = null
    private var drawing: View? = null
    private var sessionId = 0L
    private var requesting = false
    private var requestNumber = 0
    private var finished = false
    private var registered = false
    // [BARU] A call Activity may appear just before the audio mode changes.
    private var resumed = false
    private var awake = false // The display has been on since this screen was opened.
    private var displacedAfterCall = false // [BARU]
    private var covered = false // [BARU]
    internal fun isCovered() = !resumed && !finished && !requesting
    private val checkStopped = Runnable {
        if (!resumed && !finished && !requesting && power.isInteractive) {
            if (NativeLockSession.callHasScreen(this)) yieldForCall()
            else if (displacedAfterCall) { NativeLockSession.retryAfterCall(); yieldForCall() }
            // [BARU] An app such as the camera is above the lock screen. Stay stopped
            // beneath it, so that Android returns here when that app closes.
            else { covered = true; LockGuard.done() }
        }
    }
    private val tick = object : Runnable {
        override fun run() {
            checkSystemState()
            checkPrompt()
            if (!finished && power.isInteractive) {
                // [BARU] Check actual unlock sooner during authentication without
                // redrawing the covered decorative UI at every state poll.
                // [BARU] Do not redraw hidden native chrome during other system UI.
                if(!requesting&&resumed&&drawing?.isShown==true)drawing?.invalidate()
                handler.postDelayed(this, if(requesting)100L else if(covered)1000L else 300L)
            }
        }
    }

    private val screenEvents = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                // The service opens this screen as soon as the display goes off, and the news of that same
                // moment can still arrive here afterwards. It must not close what was opened for the next wake.
                Intent.ACTION_SCREEN_OFF -> if (awake && !NativeLockSession.justArmed()) closeWithoutUnlock("screen off")
                Intent.ACTION_SCREEN_ON -> { awake = true; (drawing as? MultiStyleDepthClockView)?.restartWakeMotion();beginTick() } // [BARU] Actual wake broadcast.
                Intent.ACTION_USER_PRESENT -> {
                    present = true
                    checkSystemState()
                }
            }
        }
    }
    private val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "overlay_enabled" || key == "native_engine") {
            if (!enabled()) closeWithoutUnlock()
        } else {if(key=="allow_screenshots")applyScreenshotPolicy();drawing?.invalidate()}
    }

    private fun enabled() = prefs.getBoolean("overlay_enabled", false) &&
        prefs.getBoolean("native_engine", true)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionId = intent.getLongExtra("lock_session", 0L)
        if (!enabled() || !keyguard.isKeyguardLocked ||
            !NativeLockSession.attach(sessionId, this)) {
            closeWithoutUnlock(if (!keyguard.isKeyguardLocked) "phone not locked yet" else "older session")
            return
        }
        // [BARU] A call can start while the pending Activity launch is arriving.
        if (NativeLockSession.callHasScreen(this)) {
            yieldForCall()
            return
        }
        artwork = NativeLockSession.layers
        if (artwork == null) {
            closeWithoutUnlock("no picture")
            return
        }

        awake = power.isInteractive
        setShowWhenLocked(true)
        setTurnScreenOn(false)
        // [BARU] Android 16 and later need the decor view before the bars can be styled,
        // and a fault in that styling must never keep the lock screen from opening.
        window.decorView
        runCatching { configureWindow() }.onFailure {
            Log.w("LockStudioNative", "Window styling failed", it)
            LockDiary.note("window styling failed: " + it.javaClass.simpleName)
        }
        buildContent()
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenEvents, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenEvents, filter)
            }
            registered = true
            prefs.registerOnSharedPreferenceChangeListener(settingsListener)
        } catch (error: Exception) {
            Log.w("LockStudioNative", "Cannot observe lock cycle", error)
            closeWithoutUnlock()
        }
    }

    // [BARU] Do not modify the actual Android keyguard or authentication dialogs.
    private fun applyScreenshotPolicy(){
        if(prefs.getBoolean("allow_screenshots",true))window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    @Suppress("DEPRECATION")
    private fun configureWindow() {
        window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
        applyScreenshotPolicy()
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.insetsController?.apply {
                // Preserve system status indicators; hide only navigation chrome.
                show(WindowInsets.Type.statusBars())
                hide(WindowInsets.Type.navigationBars())
                setSystemBarsAppearance(0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        }
    }

    private fun buildContent() {
        val root = FrameLayout(this).apply {
            setPadding(0, 0, 0, 0)
            clipChildren = false
            fitsSystemWindows = false
        }
        // [BARU] Shared glass chrome, including real torch state.
        val chrome = GlassLockChrome(this)
        // [BARU] Shared depth-clock view underneath the existing chrome.
        val view = object : MultiStyleDepthClockView(this@NativeLockActivity) {
            override fun invalidate() { if (!ColdStart.holds(this)) super.invalidate() }
            override fun onDraw(canvas: Canvas) {
                // [BARU] A fault in the look must not take the lock screen down.
                if (SafeMode.plain) { SafeFace.drawPlain(canvas, this); return }
                ColdStart.draw(canvas, this, layerProvider(),
                    { to -> SafeFace.drawSafely(to, this, "clock", true) { super.onDraw(to) } },
                    { to, parts -> SafeFace.drawSafely(to, this, "controls", false) { chrome.draw(to, this, !requesting, parts) } })
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                if (!SafeMode.plain) chrome.attach(this)
            }

            override fun onDetachedFromWindow() {
                chrome.detach()
                super.onDetachedFromWindow()
            }

            override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(info)
                info.isClickable = true
                info.isDismissable = true
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_CLICK, getString(R.string.auth_shortcut_label)))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_DISMISS)
                // [BARU] Announce the actual chosen shortcut on either side.
                if(LockShortcutPolicy.visible(chrome.shortcut(true)))info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020001,LockShortcutPicker.label(this@NativeLockActivity,chrome.shortcut(true))))
                if(LockShortcutPolicy.visible(chrome.shortcut(false)))info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020002,LockShortcutPicker.label(this@NativeLockActivity,chrome.shortcut(false))))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020003, if(StudioLocale.ms(this@NativeLockActivity))"Notifikasi selepas pengesahan" else "Notifications after authentication"))
            }

            override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
                when (action) {
                    AccessibilityNodeInfo.ACTION_CLICK -> requestUnlock()
                    AccessibilityNodeInfo.ACTION_DISMISS -> { LockGuard.done(); closeWithoutUnlock() }
                    0x01020001,0x01020002 -> if(!requesting){ // [BARU]
                        val id=chrome.shortcut(action==0x01020001)
                        if(LockShortcutPolicy.local(id))chrome.runLocal(id)
                        else if(LockShortcutPolicy.visible(id))requestUnlock(cameraAfterUnlock=true,shortcutAfterUnlock=id)
                    }
                    0x01020003 -> requestUnlock(notificationsAfterUnlock = true)
                    else -> return super.performAccessibilityAction(action, arguments)
                }
                return true
            }

            override fun performClick(): Boolean {
                super.performClick()
                requestUnlock()
                return true
            }
        }.apply {
            layerProvider = { artwork }
            allowAlbumBackdrop=true // [BARU] Live lockscreen only.
            fitsSystemWindows = false
            contentDescription = getString(R.string.auth_overlay_hint)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        root.addView(view, FrameLayout.LayoutParams(-1, -1))
        drawing = view
        var downX = 0f
        var downY = 0f
        var pointer = MotionEvent.INVALID_POINTER_ID
        var dragging = false
        var tappedShortcut = GlassLockChrome.Action.NONE
        var tappedCardKey: String? = null
        var downAt = 0L
        var beganOnWallpaper = false
        val gestures = LockGestureReader(this) // [BARU]
        // [BARU] Gesture routing keeps notification scrolling separate from unlocking.
        var contentGesture=0
        var contentMoved=false
        var lastContentY=0f
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        fun reset() {
            chrome.cancelNotificationGesture()
            contentGesture=0;contentMoved=false
            pointer = MotionEvent.INVALID_POINTER_ID
            dragging = false
            tappedShortcut = GlassLockChrome.Action.NONE
            view.animate().cancel()
            view.animate().translationY(0f).setDuration(220L)
                .setInterpolator(DecelerateInterpolator()).start()
        }
        root.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                chrome.releaseFingerprint()
            if (requesting || finished || chrome.pocketed()) {
                true
            } else {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        view.animate().cancel()
                        view.translationY = 0f
                        pointer = event.getPointerId(0)
                        downX = event.rawX
                        downY = event.rawY
                        dragging = false
                        tappedShortcut = chrome.hit(event.x, event.y)
                        tappedCardKey = chrome.cardKey(event.x, event.y)
                        downAt = android.os.SystemClock.uptimeMillis()
                        contentGesture=chrome.contentGesture(event.x,event.y)
                        contentMoved=false;lastContentY=event.rawY
                        beganOnWallpaper = tappedShortcut == GlassLockChrome.Action.NONE && contentGesture==0
                        chrome.pressFingerprint(event.x, event.y, beganOnWallpaper)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if(contentGesture!=0 && event.pointerCount==1 && event.getPointerId(0)==pointer) {
                            if(abs(event.rawY-downY)>slop||abs(event.rawX-downX)>slop)contentMoved=true
                            if(contentMoved&&contentGesture==3)chrome.scrollContent(event.rawY-lastContentY)
                            if(contentMoved&&contentGesture==1)chrome.moveNotificationSwipe(event.rawX-downX,event.rawY-downY)
                            lastContentY=event.rawY
                            return@setOnTouchListener true
                        }
                        if (event.pointerCount != 1 || event.getPointerId(0) != pointer) reset()
                        else {
                            val up = downY - event.rawY
                            val dx = abs(event.rawX - downX)
                            val reach = chrome.tapReach(tappedShortcut, slop)
                            if (abs(up) > reach || dx > reach) tappedShortcut = GlassLockChrome.Action.NONE
                            if (!dragging && up > reach && up > dx) { dragging = true; StudioSound.play(this, "swipe") }
                            // Keep the backdrop covering the window while dragging.
                            // Reveal the native credential UI only through Android.
                            if (dragging) view.translationY =
                                -up.coerceIn(0f, root.height.toFloat()) * 0.12f
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        chrome.releaseNotificationPress()
                        if(contentGesture!=0&&contentMoved&&pointer!=MotionEvent.INVALID_POINTER_ID){
                            chrome.finishSwipe(contentGesture,event.rawX-downX,event.rawY-downY)
                            contentGesture=0;reset();return@setOnTouchListener true
                        }
                        // While the first picture is still being drawn, Android can deliver only the start and the
                        // end of a quick swipe. The distance alone tells then.
                        if (pointer != MotionEvent.INVALID_POINTER_ID && contentGesture == 0 && !dragging) {
                            val up = downY - event.rawY
                            dragging = up > chrome.tapReach(tappedShortcut, slop) && up > abs(event.rawX - downX)
                        }
                        val validSwipe = pointer != MotionEvent.INVALID_POINTER_ID && dragging &&
                            root.height > 0 && downY - event.rawY >= root.height * 0.5f
                        val validTap = pointer != MotionEvent.INVALID_POINTER_ID && !dragging &&
                            tappedShortcut != GlassLockChrome.Action.NONE &&
                            tappedShortcut == chrome.hit(event.x, event.y) &&
                            (tappedShortcut !in listOf(GlassLockChrome.Action.NOTIFICATION_CARD,GlassLockChrome.Action.NOTIFICATION_CARD_OPEN) || tappedCardKey == chrome.cardKey(event.x, event.y)) &&
                            abs(event.rawX - downX) <= chrome.tapReach(tappedShortcut, slop) &&
                            abs(event.rawY - downY) <= chrome.tapReach(tappedShortcut, slop) &&
                            chrome.shortcutAllowed(tappedShortcut,android.os.SystemClock.uptimeMillis()-downAt)
                        val gesture = gestures.end(beganOnWallpaper && pointer != MotionEvent.INVALID_POINTER_ID && !dragging,
                            downX, downY, event.rawX, event.rawY, downAt, android.os.SystemClock.uptimeMillis(), root.width, slop) // [BARU]
                        if(gesture != null) {
                            view.translationY = 0f
                            when {
                                gesture == "editor" -> requestUnlock(editorAfterUnlock = true)
                                gesture == "notifications" -> requestUnlock(notificationsAfterUnlock = true)
                                gesture in LockGesturePolicy.local -> chrome.runLocal(gesture)
                                else -> requestUnlock(cameraAfterUnlock = true, shortcutAfterUnlock = gesture)
                            }
                        } else if (validSwipe || validTap) {
                            if(validTap&&!validSwipe)chrome.notificationTapFeedback(tappedShortcut)
                            view.animate().cancel()
                            view.translationY = 0f
                            when {
                                validSwipe -> requestUnlock()
                                tappedShortcut == GlassLockChrome.Action.TORCH || tappedShortcut == GlassLockChrome.Action.CAMERA -> { // [BARU]
                                    val id=chrome.shortcut(tappedShortcut==GlassLockChrome.Action.TORCH)
                                    if(LockShortcutPolicy.local(id))chrome.runLocal(id)
                                    else if(LockShortcutPolicy.visible(id))requestUnlock(cameraAfterUnlock=true,shortcutAfterUnlock=id)
                                }
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATIONS -> requestUnlock(notificationsAfterUnlock = true)
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_CARD -> {
                                    val protectedCard=chrome.protectedEntry(event.x,event.y,tappedCardKey) // [BARU]
                                    if(protectedCard!=null)requestUnlock(notificationsAfterUnlock=true,notificationKey=protectedCard.key)
                                    else chrome.expandCard(tappedCardKey)
                                }
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_IMAGE -> chrome.togglePhoto()
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_CARD_OPEN -> {
                                    val n=chrome.directEntry(event.x,event.y)
                                    if(n!=null&&n.key==tappedCardKey)requestUnlock(notificationsAfterUnlock=true,notificationKey=n.key,openNotification=true,openPost=n.postTime)
                                }
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_CLOSE -> chrome.collapseCard()
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_MORE -> chrome.readMore()
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_PREV -> chrome.page(-1)
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_NEXT -> chrome.page(1)
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_LIST_PREV -> chrome.listPage(-1)
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_LIST_NEXT -> chrome.listPage(1)
                                tappedShortcut == GlassLockChrome.Action.WIDGET -> chrome.widgetAction(event.x,event.y)
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_OPEN -> {
                                    val n = chrome.selectedNotification()
                                    requestUnlock(notificationsAfterUnlock = true, notificationKey = n?.key,
                                        openNotification = n?.canOpen == true && n.redacted.not(),openPost=n?.postTime) // [BARU]
                                }
                                tappedShortcut == GlassLockChrome.Action.NOTIFICATION_REPLY -> {
                                    val n = chrome.selectedNotification()
                                    if (n != null && !n.redacted) composeLockReply(n)
                                    else requestUnlock(notificationsAfterUnlock = true, notificationKey = n?.key, replyNotification = true)
                                }
                                else -> requestUnlock()
                            }
                        } else {
                            if (LockGuard.awakeForMs() < 4000L) LockDiary.note("a swipe was too short: " +
                                "${((downY - event.rawY) / root.height.coerceAtLeast(1) * 100).toInt()}% of the height")
                            reset()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (LockGuard.awakeForMs() < 4000L) LockDiary.note("a touch was cut off by Android")
                        reset()
                        true
                    }
                    MotionEvent.ACTION_POINTER_DOWN,
                    MotionEvent.ACTION_POINTER_UP -> { reset(); true }
                    else -> true
                }
            }
        }
        setContentView(root)
        content = root
        prepareLit(root)
    }

    private fun beginTick() {
        handler.removeCallbacks(tick)
        if (!finished && power.isInteractive) handler.post(tick)
    }

    internal fun checkSystemState() {
        if (finished || isFinishing || isDestroyed) return
        if (!enabled() || !NativeLockSession.valid(sessionId)) {
            closeWithoutUnlock("session ended or switched off")
            return
        }
        // Beneath the call screen there is nothing to give way to, only an unlock to notice.
        if (!covered && NativeLockSession.callHasScreen(this)) {
            yieldForCall()
            return
        }
        if (!power.isInteractive) return
        // Never interpret app authentication or a timer as device unlock.
        // Both authoritative OS lock states must be clear.
        if (!keyguard.isKeyguardLocked && !keyguard.isDeviceLocked) {
            comeAlive()
        }
    }

    private var lit: LitView? = null
    private var content: View? = null
    private var glowing = false
    private var present = false // Android has reported that the unlock is complete.
    private var openHome: Runnable? = null
    private var unlockSeenAt = 0L

    private var litTurn = 0

    /** The second picture is read while the display is still off, so that unlocking never waits for it. */
    private fun prepareLit(root: FrameLayout) {
        val turn = ++litTurn // A picture still being read for an earlier wallpaper is dropped.
        if (SafeMode.plain || !AliveUnlock.wanted(this)) return
        val app = applicationContext
        Thread {
            val picture = AliveUnlock.load(app) ?: return@Thread
            handler.post {
                if (finished || isDestroyed || glowing || turn != litTurn) return@post
                lit = LitView(this, picture).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    visibility = View.GONE
                    root.addView(this, FrameLayout.LayoutParams(-1, -1))
                }
            }
        }.start()
    }

    internal fun renew(next: DepthStore.Layers) {
        if (finished || isDestroyed || glowing || artwork === next) return
        artwork = next
        drawing?.invalidate()
        // The second picture belongs to the wallpaper, so it changes too.
        val root = drawing?.parent as? FrameLayout ?: return
        lit?.let(root::removeView)
        lit = null
        prepareLit(root)
    }

    /** Only after Android has unlocked the phone: shows the second picture first when there is one, then leaves. */
    private fun comeAlive() {
        if (glowing) return
        val view = lit
        val elsewhere = pendingCamera || pendingNotifications || pendingEditor
        val possible = view != null && !elsewhere && !covered && AliveUnlock.allowed(this)
        if (possible && !resumed && requesting) {
            // Android takes a moment to bring this screen back from behind its PIN screen. The next check follows.
            val now = android.os.SystemClock.elapsedRealtime()
            if (unlockSeenAt == 0L) unlockSeenAt = now
            if (now - unlockSeenAt < 500L) return
        }
        if (view == null || !possible || !resumed) {
            if (possible) LockDiary.note("unlock: no second picture, the lock screen was not in front")
            leaveUnlocked(false)
            return
        }
        glowing = true
        LockDiary.note("unlock: second picture")
        StudioAppearance.unlockSound(this)
        drawing?.animate()?.cancel()
        drawing?.translationY = 0f
        var left = false
        val leave = Runnable {
            if (glowing && !left) {
                left = true
                glowing = false
                leaveUnlocked(true)
                // Locked again in the meantime: the lock screen stays, without the picture above it.
                if (!finished) { view.reset(); view.visibility = View.GONE; coverWallpaper() }
            }
        }
        var fading = false
        val fade = Runnable {
            if (glowing && !fading) {
                fading = true
                fadeIntoWallpaper(leave)
            }
        }
        val began = android.os.SystemClock.elapsedRealtime()
        var hurry = false
        // Android says that the phone is unlocked a little before its own lock screen is gone. Until then it can give
        // a see-through window the wallpaper of that lock screen, so this picture covers everything meanwhile.
        val open = Runnable {
            if (glowing && openHome != null) {
                openHome = null
                val waited = android.os.SystemClock.elapsedRealtime() - began
                LockDiary.note(if (present) "unlock: Android was done $waited ms after the second picture began"
                    else "unlock: Android did not say within $waited ms that it was done")
                if (keyguard.isKeyguardLocked) {
                    handler.post(leave) // Locked again. The lock screen returns and nothing is shown behind it.
                    return@Runnable
                }
                showHomeWallpaper()
                handler.postDelayed(fade, if (hurry) AlivePolicy.SETTLE else AlivePolicy.fadeAt(waited) - waited)
            }
        }
        openHome = open
        view.visibility = View.VISIBLE
        // A touch skips the rest.
        view.setOnTouchListener { _, _ ->
            if (!hurry && !fading) {
                hurry = true
                if (openHome == null) {
                    handler.removeCallbacks(fade)
                    handler.post(fade)
                }
            }
            true
        }
        view.start()
        // Temporary, for scripts/diagnose_unlock.py: release at a chosen moment, or as 17.0.0 did (-1).
        val moment = prefs.getInt("diagnose_release", 1500)
        if (moment >= 0) handler.postDelayed(open, moment.toLong())
        else {
            openHome = null
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
            handler.postDelayed(fade, AlivePolicy.DURATION + 60L)
        }
    }

    /** The Home screen wallpaper gets ready behind this screen, which still covers it. */
    private fun showHomeWallpaper() {
        // Android picks the wallpaper of its own lock screen only for windows that may show above that.
        setShowWhenLocked(false)
        window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        // Not earlier: waking the phone draws the same opaque window as without this effect.
        window.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
    }

    /**
     * The launcher decides how this window leaves, and some slide it down over the same picture on the Home screen.
     * No app can switch that off, so the window is made empty first. Then there is nothing left to see sliding.
     */
    private fun fadeIntoWallpaper(leave: Runnable) {
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        content?.animate()?.alpha(0f)?.setDuration(AlivePolicy.FADE)?.withEndAction(leave)?.start()
        handler.postDelayed(leave, AlivePolicy.FADE * 8) // Never stay here, should the animation not end.
    }

    private fun coverWallpaper() {
        present = false
        openHome?.let(handler::removeCallbacks)
        openHome = null
        content?.animate()?.cancel()
        content?.alpha = 1f
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
        window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
        setShowWhenLocked(true)
    }

    private fun leaveUnlocked(alive: Boolean) {
        if (requesting) finishAfterUnlock()
        else if (!keyguard.isKeyguardLocked && !keyguard.isDeviceLocked) {
            StudioAppearance.unlockSound(this)
            closeWithoutUnlock("unlocked")
            if (alive) dissolve()
        }
    }

    // [BARU] The camera intent is held until OS unlock succeeds.
    private var pendingCamera = false
    private var pendingShortcut:String?=null // [BARU] Capture the chosen action before authentication.
    // [BARU] Notification contents and replies require actual system unlock.
    private var pendingNotifications = false
    private var pendingEditor = false
    // [BARU] Preserve only a user-selected action and draft for this lock session.
    private var pendingNotificationKey: String? = null
    private var pendingNotificationOpen = false
    private var pendingOpenToken:String?=null
    private var pendingNotificationReply = false
    private var pendingReplyText: String? = null
    private var pendingReplyPost: Long? = null
    private var replyDialog: android.app.Dialog? = null

    private fun composeLockReply(entry: LockNotificationService.Companion.Entry) {
        if (requesting || finished || !power.isInteractive || !hasWindowFocus()) return
        if (entry.redacted || entry.replyLabel == null) return
        if (LockNotificationService.lockEntries().none { it.key == entry.key && it.postTime == entry.postTime && !it.redacted }) return
        replyDialog?.dismiss()
        replyDialog = ReplySheet(this, entry, needsUnlock = true) { draft ->
            // Wait for window and IME focus to return before requesting Keyguard.
            handler.postDelayed({
                if (!finished && power.isInteractive &&
                    LockNotificationService.lockEntries().any { it.key == entry.key && it.postTime == entry.postTime && !it.redacted }) {
                    requestUnlock(notificationsAfterUnlock = true, notificationKey = entry.key,
                        replyText = draft, replyPost = entry.postTime)
                }
            }, 280L)
        }
        replyDialog?.show()
    }

    private var early: (() -> Unit)? = null
    private var earlyAt = 0L
    private fun requestUnlock(cameraAfterUnlock: Boolean = false, notificationsAfterUnlock: Boolean = false,
                              notificationKey: String? = null, openNotification: Boolean = false,
                              replyNotification: Boolean = false, replyText: String? = null, replyPost: Long? = null, editorAfterUnlock: Boolean = false,openPost:Long?=null,shortcutAfterUnlock:String?=null) {
        if (requesting || finished || !power.isInteractive) return
        if (!hasWindowFocus()) {
            // Right after a wake the user can be quicker than Android, which gives this window the focus a
            // moment later. The request waits for that instead of being lost.
            LockDiary.note("unlock asked before the lock screen was ready")
            earlyAt = android.os.SystemClock.elapsedRealtime()
            early = {
                requestUnlock(cameraAfterUnlock, notificationsAfterUnlock, notificationKey, openNotification,
                    replyNotification, replyText, replyPost, editorAfterUnlock, openPost, shortcutAfterUnlock)
            }
            return
        }
        if (!enabled() || !NativeLockSession.valid(sessionId)) {
            closeWithoutUnlock("session ended before unlocking")
            return
        }
        // [BARU] Capture while the selected entry is still visible; do not look up another chat later.
        if(openNotification){
            pendingOpenToken=LockNotificationService.prepareOpen(notificationKey,openPost)
            if(pendingOpenToken==null){LockNotificationService.showOpenUnavailable(this);return}
        }
        // [BARU] Capture every requested destination before rechecking Android lock state.
        // Face/fingerprint may finish between the tap and this method; never drop that action.
        pendingCamera = cameraAfterUnlock
        pendingShortcut=shortcutAfterUnlock
        pendingNotifications = notificationsAfterUnlock
        pendingEditor = editorAfterUnlock
        pendingNotificationKey = notificationKey
        pendingNotificationOpen = openNotification
        pendingNotificationReply = replyNotification
        pendingReplyText = replyText
        pendingReplyPost = replyPost
        requesting = true
        LockGuard.done() // The user is on the way in; nothing may cover Android's own prompt.
        if(LockShortcutPolicy.deviceUnlocked(keyguard.isKeyguardLocked,keyguard.isDeviceLocked)){
            comeAlive()
            return
        }
        drawing?.animate()?.cancel()
        drawing?.translationY = 0f
        drawing?.invalidate()
        askedAgain = false
        askAndroid()
        beginTick()
    }

    private var askedAt = 0L
    private var askedAgain = false
    private var promptMissingSince = 0L

    /** Brings up Android's own PIN, pattern or password screen. */
    private fun askAndroid() {
        val attempt = ++requestNumber
        askedAt = android.os.SystemClock.elapsedRealtime()
        promptMissingSince = 0L
        fun ended() {
            if (finished || attempt != requestNumber) return
            checkSystemState()
            if (finished) return
            // Nobody can cancel this fast. Android does it itself while it is still turning the screen on.
            val after = android.os.SystemClock.elapsedRealtime() - askedAt
            val waking = LockGuard.awakeForMs() < 4000L
            if (waking) LockDiary.note("unlock: Android ended the request after $after ms")
            if (!askedAgain && power.isInteractive && after < if (waking) 1500L else 700L) {
                askedAgain = true
                handler.postDelayed({ if (!finished && requesting && attempt == requestNumber) askAndroid() }, 250L)
            } else restoreAfterCancel()
        }
        try {
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    if (!finished && attempt == requestNumber) checkSystemState()
                }
                override fun onDismissCancelled() = ended()
                override fun onDismissError() = ended()
            })
            // GlassLock-inspired callback fallback: observe actual OS state.
            // A missing callback never counts as proof of authentication.
            handler.postDelayed({
                if (!finished && requesting && attempt == requestNumber) {
                    checkSystemState()
                    if (!finished) closeWithoutUnlock("unlock not finished")
                }
            }, 120_000L)
        } catch (error: Exception) {
            Log.w("LockStudioNative", "Native keyguard request unavailable", error)
            restoreAfterCancel()
        }
    }

    /**
     * Android's PIN screen takes the focus. While this window keeps it, there is no PIN screen, although Android
     * may never say so. Touches are ignored during a request, so it is asked for once more and then given up.
     */
    private fun checkPrompt() {
        // While the second picture shows, the phone is unlocked already and there is nothing to ask for.
        if (!requesting || glowing || finished || !hasWindowFocus() || !power.isInteractive) {
            promptMissingSince = 0L
            return
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (promptMissingSince == 0L) promptMissingSince = now
        if (now - promptMissingSince < if (askedAgain) 2500L else 1000L) return
        if (askedAgain) {
            LockDiary.note("unlock: no PIN screen from Android")
            restoreAfterCancel()
        } else {
            askedAgain = true
            LockDiary.note("unlock: the PIN screen is missing, asking again")
            askAndroid()
        }
    }

    private fun restoreAfterCancel() {
        requesting = false
        LockGuard.expect()
        pendingCamera = false
        pendingShortcut=null
        pendingNotifications = false
        pendingEditor = false
        pendingNotificationKey = null
        pendingNotificationOpen = false
        LockNotificationService.discardOpen(pendingOpenToken);pendingOpenToken=null
        pendingNotificationReply = false
        pendingReplyText = null
        pendingReplyPost = null
        requestNumber++
        drawing?.translationY = 0f
        drawing?.invalidate()
    }

    private fun finishAfterUnlock() {
        if (finished || !power.isInteractive || keyguard.isDeviceLocked ||
            keyguard.isKeyguardLocked) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        setShowWhenLocked(false)
        StudioAppearance.unlockSound(this)
        var directLaunch=false
        try {
            if (pendingEditor) openStudioEditor(this)
            else if (pendingNotifications) {
                val key = pendingNotificationKey
                val draft = pendingReplyText
                if (key != null && draft != null) {
                    val sent = LockNotificationService.reply(this, key, draft, pendingReplyPost)
                    android.widget.Toast.makeText(this, if (sent) StudioLocale.t(this,"Balasan diserahkan kepada aplikasi asal.")
                        else StudioLocale.t(this,"Notifikasi berubah atau balasan tidak dapat dihantar."), android.widget.Toast.LENGTH_SHORT).show()
                    // Successful replies do not launch an unnecessary notification center.
                    if(!sent)openAuthenticatedNotifications(this, key)
                } else if(pendingNotificationOpen){
                    directLaunch=LockNotificationService.openPrepared(this,pendingOpenToken)
                    pendingOpenToken=null
                    if(!directLaunch)LockNotificationService.showOpenUnavailable(this)
                } else openAuthenticatedNotifications(this,key,pendingNotificationReply)
            }
            else if (pendingCamera) openAuthenticatedCamera(this,pendingShortcut)
            else startActivity(Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (error: Exception) {
            Log.w("LockStudioNative", "Launcher unavailable", error)
        } finally {
            // Avoid removing a newly launched destination if it joins the current task.
            if(directLaunch)finish() else finishAndRemoveTask()
            dissolve()
        }
    }

    // [BARU] Best-effort exit transition only after confirmed Android unlock.
    private fun dissolve() {
        if(DepthStore.prefs(this).getBoolean("master_dissolve",true)&&IntelligentStudio.motion(this)&&!LockPerformance.constrained(this)) // [BARU] Honor reduced motion and thermal policy.
            overridePendingTransition(0,R.anim.studio_unlock_dissolve)
    }

    // [BARU] Yield immediately to real call UI; do not cover or replace it.
    // Never revive a session after a user-initiated authentication request.
    internal fun yieldForCall() {
        if (finished) return
        // A silent call is only noticed once it is answered, when its screen is already above this one.
        // Closing now would leave Android's own lock screen after the call. Stay beneath, as for any app.
        if (covered && !requesting && enabled() && NativeLockSession.valid(sessionId)) return
        if (requesting || !enabled() || !keyguard.isKeyguardLocked ||
            !NativeLockSession.detachForCall(this)) {
            closeWithoutUnlock()
            return
        }
        closeWithoutUnlock("for a call")
    }

    // The reason goes into the problem report, except for the ordinary end when the screen goes off.
    internal fun closeWithoutUnlock(why: String? = null) {
        if (finished) return
        if (why != null) LockDiary.note("lock screen closed: $why")
        replyDialog?.dismiss()
        pendingReplyText = null
        finished = true
        // [BARU] Consume a closing session immediately, before queued wake retries.
        // Call recovery already detached the Activity, so release is a no-op then.
        NativeLockSession.release(this)
        handler.removeCallbacksAndMessages(null)
        setShowWhenLocked(false)
        finishAndRemoveTask()
    }

    private var frameTimes: android.view.Window.OnFrameMetricsAvailableListener? = null // [BARU]
    override fun onStart() { super.onStart(); if (frameTimes == null) frameTimes = FrameStats.start(this, FrameStats.lock) }
    override fun onResume() {
        super.onResume()
        applyScreenshotPolicy()
        resumed = true
        covered = false
        if (!requesting && !finished) LockGuard.shown()
        handler.removeCallbacks(checkStopped)
        beginTick()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !finished) beginTick()
        if (hasFocus) early?.let {
            early = null
            val waited = android.os.SystemClock.elapsedRealtime() - earlyAt
            LockDiary.note("lock screen ready $waited ms after unlock was asked")
            if (waited < 2000L) handler.post(it)
        }
    }

    override fun onStop() {
        FrameStats.stop(this, frameTimes); frameTimes = null // [BARU]
        super.onStop()
        // [BARU] Let other system UI take priority. Allow a brief grace period
        // for ringtone/in-call audio mode to catch up to the window transition.
        resumed = false
        displacedAfterCall = NativeLockSession.displacedAfterCall()
        handler.removeCallbacks(checkStopped)
        if (!requesting && power.isInteractive && !finished) {
            if (NativeLockSession.callHasScreen(this)) yieldForCall()
            else handler.postDelayed(checkStopped, 750L)
        }
    }

    @Deprecated("Back returns to the native lock screen")
    override fun onBackPressed() {
        LockGuard.done()
        closeWithoutUnlock("by the user")
    }

    override fun onDestroy() {
        if (!finished && !isChangingConfigurations) LockDiary.note("lock screen closed: by Android")
        LockNotificationService.discardOpen(pendingOpenToken);pendingOpenToken=null
        replyDialog?.dismiss()
        replyDialog = null
        pendingReplyText = null
        handler.removeCallbacksAndMessages(null)
        if (registered) {
            try { unregisterReceiver(screenEvents) }
            catch (error: IllegalArgumentException) {
                Log.w("LockStudioNative", "Receiver already removed", error)
            }
            prefs.unregisterOnSharedPreferenceChangeListener(settingsListener)
            registered = false
        }
        drawing?.animate()?.cancel()
        artwork = null
        NativeLockSession.release(this)
        super.onDestroy()
    }
}
