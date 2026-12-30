package com.lockstudio.depth

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Paint
import android.graphics.RectF
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import kotlin.math.abs

// [BARU] Decorative lockscreen overlay, not an authentication screen.
// Android's keyguard retains exclusive responsibility for device authentication.
class LockscreenAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { DepthStore.prefs(this) }
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private val windows by lazy { getSystemService(WindowManager::class.java) }
    private var receiver: ScreenReceiver? = null
    private var root: FrameLayout? = null
    private var artwork: View? = null
    private var layers: DepthStore.Layers? = null
    private var connected = false
    // [BARU] Distinguish permission granted from a successfully registered service.
    companion object {
        @Volatile internal var recoveryConnected=false
            private set
        private var running: java.lang.ref.WeakReference<LockscreenAccessibilityService>? = null
        internal fun overlayShown() = running?.get()?.root != null
        /** Another app, such as an alarm or the camera, opened above the lock screen. */
        internal fun appAbove() = running?.get()?.let { it.appWindowAt > 0L || it.camerasInUse.isNotEmpty() } == true
        /** Loads the chosen picture again after the plain one was used. */
        internal fun reloadPicture() { running?.get()?.reloadIfPlain() }
        /** [BARU] Turns the screen off, as the power button does. */
        internal fun sleepScreen(): Boolean = running?.get()?.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) == true
        /** Opens the lock screen again in this wake. False when the service is not there to do it. */
        internal fun reopen() = running?.get()?.reopenIfLocked() == true
    }
    // [BARU] Only a received SCREEN_OFF can arm a new overlay session.
    private var armedForWake = false
    private var dismissedForCycle = false
    private var closing = false
    private val renderer = DepthRenderer()

    private val refresh = object : Runnable {
        override fun run() {
            if (overlayFallback && NativeLockSession.hasActivity()) overlayFallback = false
            if (!canShow()) {
                if (!keyguard.isKeyguardLocked && power.isInteractive) {
                    // [BARU] Legacy overlay fallback also uses the same audio guard.
                    if(armedForWake&&!dismissedForCycle&&!NativeLockSession.callActive(this@LockscreenAccessibilityService))
                        StudioAppearance.unlockSound(this@LockscreenAccessibilityService)
                    dismissedForCycle = true
                    armedForWake = false
                }
                removeOverlay()
                return
            }
            artwork?.invalidate()
            // Detect biometric/system unlock even when ACTION_USER_PRESENT is delayed.
            if (root != null) handler.postDelayed(this, 500L)
        }
    }

    // [BARU] Native Activity is the default; the old overlay remains selectable.
    private fun nativeMode() = prefs.getBoolean("native_engine", true)
    // [BARU] Android never opened the Activity in this lock cycle; use the overlay engine once.
    private var overlayFallback = false
    private var wakeLaunchAttempted = false
    private var sleepLaunchAttempted = false
    // [BARU] Bounded wake recovery; never retry after a session was consumed.
    private var wakeAttempts = 0
    private var lastNativeLaunchAt = -5000L
    private var wakeGeneration = 0L
    private var lastWindow: String? = null // [BARU] Package name only, never saved.

    // [BARU] Reuse decoded artwork when its saved revision has not changed.
    private var cachedArtwork: DepthStore.Layers? = null
    private var cachedRevision = Long.MIN_VALUE
    private var cacheGeneration = 0L
    private var cachedIsFallback = false // [BARU]

    // [BARU] One in-flight decode per revision. The latest native session owns
    // its completion callback; a prewarm never replaces that callback.
    private var warmingRevision: Long? = null
    private var artworkReady: ((DepthStore.Layers?) -> Unit)? = null

    private fun warmArtwork(onReady: ((DepthStore.Layers?) -> Unit)? = null) {
        val revision = prefs.getLong("revision", 0L)
        if (cachedRevision == revision && cachedArtwork != null) {
            onReady?.invoke(cachedArtwork)
            return
        }
        if (warmingRevision == revision) {
            if (onReady != null) artworkReady = onReady
            return
        }
        val generation = ++cacheGeneration
        warmingRevision = revision
        artworkReady = onReady
        val context = applicationContext
        Thread {
            val saved = try {
                if (SafeMode.plain) null else (StudioWall.layers(context) ?: DepthStore.load(context))?.also { // [BARU]
                    it.background.prepareToDraw(); it.foreground.prepareToDraw()
                    it.scene?.prepareToDraw(); it.portrait?.prepareToDraw(); it.spatial?.prepareToDraw()
                }
            } catch (error: OutOfMemoryError) {
                // [BARU] A failed decorative load must leave Android keyguard available.
                Log.w("LockStudioNative", "Insufficient memory for artwork", error)
                null
            } catch (error: Exception) {
                Log.w("LockStudioNative", "Artwork prewarm failed", error)
                null
            }
            // [BARU] The full picture is tried again after the next unlock.
            val artwork = saved ?: SafeFace.artwork(context)
            // A new process shows the picture at once and reads it meanwhile; otherwise it is read before it is used.
            val cold = ColdStart.pending
            if (!cold && artwork != null) ColdStart.read(context, artwork)
            handler.post {
                if (generation == cacheGeneration) {
                    warmingRevision = null
                    val ready = artworkReady
                    artworkReady = null
                    if (connected && prefs.getLong("revision", 0L) == revision) {
                        cachedArtwork = artwork
                        cachedRevision = revision
                        cachedIsFallback = saved == null
                        ready?.invoke(artwork)
                        // Two quick changes share one callback, so whatever is showing is told here.
                        if (artwork != null) NativeLockSession.renew(artwork)
                        if (root != null && artwork != null && layers !== artwork) {
                            layers = artwork
                            this.artwork?.invalidate()
                        }
                    }
                }
            }
            if (cold && artwork != null) ColdStart.read(context, artwork)
        }.start()
    }

    // [BARU] Only recover a call-interrupted session while Android is locked.
    // Wait for call audio to settle; never relaunch while a call is active.
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private var callQuietSince = 0L
    private var lastCallMode = AudioManager.MODE_NORMAL
    private var callModeAt = 0L
    // [BARU] Android 12+ reports the end of a call at once; older versions poll.
    private var modeListener: AudioManager.OnModeChangedListener? = null

    private fun noteCallMode(mode: Int) {
        if (!CallRecoveryPolicy.answered(mode)) NativeLockSession.besideCall = false
        if (CallRecoveryPolicy.active(mode)) {
            if (CallRecoveryPolicy.answered(mode) != CallRecoveryPolicy.answered(lastCallMode) || callQuietSince != 0L)
                callModeAt = SystemClock.elapsedRealtime()
            lastCallMode = mode
            callQuietSince = 0L
        } else if (callQuietSince == 0L) callQuietSince = SystemClock.elapsedRealtime()
    }

    private fun listenForCallMode() {
        if (Build.VERSION.SDK_INT < 31 || modeListener != null) return
        val listener = AudioManager.OnModeChangedListener { mode ->
            noteCallMode(mode)
            // A starting call is left to the Activity, so that it yields no earlier than before.
            if (connected && armedForWake && !CallRecoveryPolicy.active(mode)) {
                handler.removeCallbacks(callWatch)
                handler.post(callWatch)
            }
        }
        try {
            audio.addOnModeChangedListener(mainExecutor, listener)
            modeListener = listener
            noteCallMode(audio.mode)
        } catch (error: Exception) {
            Log.w("LockStudioNative", "Call end listener unavailable; polling", error)
        }
    }

    private fun stopListeningForCallMode() {
        val listener = modeListener ?: return
        modeListener = null
        if (Build.VERSION.SDK_INT >= 31) runCatching { audio.removeOnModeChangedListener(listener) }
    }

    private val callWatch = object : Runnable {
        override fun run() {
            val id = NativeLockSession.token
            if (!connected || !armedForWake || dismissedForCycle || !nativeMode() ||
                !prefs.getBoolean("overlay_enabled", false) || !NativeLockSession.valid(id)) return
            val awake = power.isInteractive
            // [BARU] A call may end with the display off. Only an interrupted
            // session is prepared then, so that it is ready for the next wake.
            if (!awake && (!NativeLockSession.waitingForCallEnd || !keyguard.isKeyguardLocked)) return
            if (!keyguard.isKeyguardLocked) {
                // Android locks a moment after the display goes off, so a quick wake can come first. Taking
                // that for an unlock would end the session that is about to be needed.
                if (!keyguard.isDeviceLocked && LockGuard.awakeForMs() >= LockGuardPolicy.QUICK_MS) {
                    NativeLockSession.userPresent()
                    return
                }
                // A wake transition can temporarily report inconsistent lock state.
                handler.postDelayed(this, 750L)
                return
            }
            var next = 750L
            val mode = audio.mode
            noteCallMode(mode)
            if (!NativeLockSession.isCovered()) callAbove = false // Android already returned here.
            if (CallRecoveryPolicy.active(mode) && !NativeLockSession.besideCall) {
                NativeLockSession.markCallInterrupted()
                if (awake && modeListener == null) next = 300L
                if (NativeLockSession.isCovered() && isCallApp(lastWindow)) callAbove = true
                if (awake && CallRecoveryPolicy.answered(mode) && callScreenGone()) showBesideCall()
            } else if (awake && NativeLockSession.isCovered()) {
                // Usage access tells exactly when the app above is gone. Without it, the end of the call does.
                val ended = callAbove && !CallRecoveryPolicy.active(mode) && SystemClock.elapsedRealtime() - callQuietSince >=
                    CallRecoveryPolicy.settle(lastCallMode, LockNotificationService.callNotice())
                if (ended || returns < 4 && appLeft()) {
                    callAbove = false
                    returns++
                    LockDiary.note(if (ended) "back after a call" else "back after another app")
                    returnToFront()
                } else if (callAbove) next = 200L
            } else if (NativeLockSession.waitingForCallEnd) {
                val quiet = SystemClock.elapsedRealtime() -
                    maxOf(callQuietSince, NativeLockSession.retryFrom)
                val settle = if (NativeLockSession.retryFrom > 0L) CallRecoveryPolicy.CAUTIOUS_MS
                    else CallRecoveryPolicy.settle(lastCallMode, LockNotificationService.callNotice())
                if (quiet < settle) {
                    // Look again soon: the call notification may be removed meanwhile.
                    next = (settle - quiet).coerceIn(50L, 200L)
                } else if (NativeLockSession.layers != null && NativeLockSession.takeCallRecovery()) {
                    // Exactly one new launch for this call interruption.
                    wakeLaunchAttempted = false
                    sleepLaunchAttempted = false
                    wakeAttempts = 0
                    lastNativeLaunchAt = -5000L
                    tryNativeLaunch()
                    // [BARU] Android may drop a launch that meets the closing call screen.
                    // This is a no-op once the Activity exists or the session was consumed.
                    if (awake) handler.postDelayed({
                        if (NativeLockSession.valid(id)) tryNativeLaunch()
                    }, 900L)
                }
            }
            if (NativeLockSession.valid(id) && (awake || next < 750L)) handler.postDelayed(this, next)
        }
    }

    // The call screen came above LockStudio before Android reported the call.
    private var callAbove = false
    private var returns = 0 // Tries in this lock; Android may refuse one.
    private fun isCallApp(pkg: String?) = pkg != null && (pkg == LockNotificationService.callPackage() ||
        pkg == runCatching { getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage }.getOrNull())

    /** Another app was open above the lock screen in this lock and is gone. Needs usage access. */
    private fun appLeft() = FrontApp.state(this, NativeLockSession.ageMs(), homePackage)
        ?.let { FrontAppPolicy.left(it, System.currentTimeMillis()) } == true

    private fun callScreenGone() = FrontApp.state(this, NativeLockSession.ageMs(), homePackage)?.let {
        FrontAppPolicy.callScreenGone(it, System.currentTimeMillis(), LockGuard.awakeForMs(),
            SystemClock.elapsedRealtime() - callModeAt)
    } == true

    /** The user left the call screen while the call goes on. A new ringing call still takes the screen. */
    private fun showBesideCall() {
        NativeLockSession.besideCall = true
        if (NativeLockSession.isCovered()) returnToFront()
        else if (NativeLockSession.layers != null && NativeLockSession.takeCallRecovery()) {
            wakeAttempts = 0
            lastNativeLaunchAt = -5000L
            tryNativeLaunch()
            val id = NativeLockSession.token
            handler.postDelayed({ if (NativeLockSession.valid(id)) tryNativeLaunch() }, 900L)
        } else { NativeLockSession.besideCall = false; return }
        LockDiary.note("shown beside a call")
    }

    // [BARU] Leaving the camera with the home gesture shows Android's lock screen, not
    // ours. Android only reports whether a camera is in use, never what it sees.
    private val camerasInUse = mutableSetOf<String>()
    private var cameraReleasedAt = 0L
    private var appWindowAt = 0L
    private var cameraListening = false
    private val homePackage by lazy {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }
    private val cameraUse = object : CameraManager.AvailabilityCallback() {
        override fun onCameraUnavailable(cameraId: String) {
            camerasInUse.add(cameraId)
            cameraReleasedAt = 0L
            handler.removeCallbacks(returnAfterCamera)
        }

        override fun onCameraAvailable(cameraId: String) {
            if (!camerasInUse.remove(cameraId) || camerasInUse.isNotEmpty()) return
            cameraReleasedAt = SystemClock.elapsedRealtime()
            handler.removeCallbacks(returnAfterCamera)
            handler.postDelayed(returnAfterCamera, CoverReturnPolicy.SETTLE_MS)
        }
    }
    private val returnAfterCamera = Runnable {
        if (CoverReturnPolicy.cameraLeft(appWindowAt, cameraReleasedAt, SystemClock.elapsedRealtime()))
            returnToFront()
    }

    private fun listenForCamera() {
        if (cameraListening) return
        try {
            getSystemService(CameraManager::class.java).registerAvailabilityCallback(cameraUse, handler)
            cameraListening = true
        } catch (error: Exception) {
            Log.w("LockStudioNative", "Camera use listener unavailable", error)
        }
    }

    private fun stopListeningForCamera() {
        if (!cameraListening) return
        cameraListening = false
        runCatching { getSystemService(CameraManager::class.java).unregisterAvailabilityCallback(cameraUse) }
        camerasInUse.clear()
        cameraReleasedAt = 0L
        appWindowAt = 0L
    }

    // Reorders the existing Activity of this lock cycle; it never starts a new session.
    private fun returnToFront() {
        val id = NativeLockSession.token
        if (!connected || !armedForWake || dismissedForCycle || !nativeMode() ||
            !prefs.getBoolean("overlay_enabled", false) || !NativeLockSession.valid(id) ||
            !NativeLockSession.isCovered() || !power.isInteractive ||
            !keyguard.isKeyguardLocked || NativeLockSession.callHasScreen(this)) return
        appWindowAt = 0L
        cameraReleasedAt = 0L
        openNativeLock(id)
    }

    private fun startCallWatch() {
        handler.removeCallbacks(callWatch)
        if (modeListener == null) callQuietSince = 0L
        if (nativeMode() && armedForWake && power.isInteractive) {
            handler.post(callWatch)
        }
    }

    private fun tryNativeLaunch() {
        val id = NativeLockSession.token
        if (!connected || !armedForWake || dismissedForCycle || !nativeMode() ||
            !prefs.getBoolean("overlay_enabled", false) || !NativeLockSession.valid(id) ||
            NativeLockSession.layers == null || NativeLockSession.hasActivity() ||
            !keyguard.isKeyguardLocked) return
        if (NativeLockSession.callHasScreen(this)) {
            NativeLockSession.markCallInterrupted()
            return
        }
        // Recovery belongs to the call watcher, after a quiet period.
        if (NativeLockSession.waitingForCallEnd) return
        val now = SystemClock.elapsedRealtime()
        if (power.isInteractive) {
            // [BARU] A launch may be accepted but never reach onCreate during wake.
            if (wakeAttempts >= 3 || now - lastNativeLaunchAt < 850L) return
            wakeAttempts++
            wakeLaunchAttempted = true
        } else {
            if (sleepLaunchAttempted) return
            sleepLaunchAttempted = true
        }
        lastNativeLaunchAt = now
        if(root!=null)removeOverlay() // [BARU] Native and decorative overlays must not coexist.
        openNativeLock(id)
    }

    private fun openNativeLock(id: Long) {
        try {
            startActivity(Intent(this, NativeLockActivity::class.java).apply {
                putExtra("lock_session", id)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            })
        } catch (error: Exception) {
            // A restricted launch leaves the original Pixel lock screen untouched.
            Log.w("LockStudioNative", "Lockscreen Activity launch not permitted", error)
            LockDiary.note("launch refused: " + error.javaClass.simpleName)
        }
    }

    // [BARU] A stale rotation callback must not re-arm a later lock cycle.
    private var profileCycle=0L
    private fun prepareNativeCycle() {
        val id = NativeLockSession.arm()
        wakeLaunchAttempted = false
        sleepLaunchAttempted = false
        wakeAttempts = 0
        lastNativeLaunchAt = -5000L
        val revision = prefs.getLong("revision", 0L)
        val cached = cachedArtwork
        if (cachedRevision == revision && cached != null) {
            NativeLockSession.layers = cached
            tryNativeLaunch()
        } else {
            // [BARU] Join the in-flight prewarm instead of decoding the same image twice.
            warmArtwork { saved ->
                if (armedForWake && nativeMode() && NativeLockSession.valid(id)) {
                    NativeLockSession.layers = saved
                    tryNativeLaunch()
                }
            }
        }
        // [BARU] Keyguard may lock later than SCREEN_OFF. A bounded set of
        // checks covers that race, with at most one launch in each wake phase.
        for (delay in longArrayOf(250L, 600L, 1200L, 2000L)) {
            handler.postDelayed({
                if (NativeLockSession.valid(id)) tryNativeLaunch()
            }, delay)
        }
    }

    private val showAfterWake = Runnable {
        if (nativeMode()) tryNativeLaunch() else showIfLocked()
    }

    // [BARU] Only a genuine wake event schedules recovery. No perpetual watchdog,
    // no new session after Back, authentication, a call or a manual disable.
    private var reopened = 0
    private fun recoverOnWake() {
        val generation = ++wakeGeneration
        for (delay in longArrayOf(250L, 650L, 1200L, 2100L, 3200L, 4500L)) {
            handler.postDelayed({
                if (generation == wakeGeneration && connected && armedForWake &&
                    !dismissedForCycle && power.isInteractive &&
                    prefs.getBoolean("overlay_enabled", false) &&
                    keyguard.isKeyguardLocked && !NativeLockSession.callHasScreen(this)) {
                    if (nativeMode()) {
                        if (NativeLockSession.valid(NativeLockSession.token) &&
                            !NativeLockSession.hasActivity()) tryNativeLaunch()
                        else if (delay >= 2100L && stuck()) {
                            LockGuard.suspect(LockGuardPolicy.Reason.STUCK)
                            openNativeLock(NativeLockSession.token)
                        } else if (delay >= 1200L && NativeLockSession.consumed && LockGuard.expected() &&
                            LockGuard.awakeForMs() >= 1000L && reopened < 2) {
                            // It closed although the phone is locked and the user did nothing.
                            reopened++
                            LockGuard.suspect(LockGuardPolicy.Reason.CLOSED)
                            reopenIfLocked()
                        }
                    } else if (root == null) showIfLocked()
                }
            }, delay)
        }
        handler.postDelayed({ if (generation == wakeGeneration) useOverlayIfNeeded() }, 5000L)
        handler.postDelayed({ if (generation == wakeGeneration) noteWakeResult() }, 5500L)
    }
    // Opened while the display was off, but never brought to the front by the wake. An app above it
    // would have opened a window or used a camera.
    private fun stuck() = LockGuard.expected() && NativeLockSession.valid(NativeLockSession.token) &&
        NativeLockSession.isCovered() && appWindowAt == 0L && camerasInUse.isEmpty()

    private fun reloadIfPlain() {
        if (!cachedIsFallback) return
        cachedIsFallback = false
        cachedArtwork = null
        cachedRevision = Long.MIN_VALUE
        warmArtwork()
    }

    private fun reopenIfLocked(): Boolean {
        if (!connected) return false
        if (!prefs.getBoolean("overlay_enabled", false) || !power.isInteractive || !keyguard.isKeyguardLocked ||
            NativeLockSession.callHasScreen(this)) return true
        armedForWake = true
        dismissedForCycle = false
        overlayFallback = false
        removeOverlay()
        if (nativeMode()) {
            prepareNativeCycle()
            startCallWatch()
        } else showIfLocked()
        recoverOnWake()
        return true
    }

    // [BARU] Last resort after every launch failed. Never above a call, a camera or another app.
    private fun useOverlayIfNeeded() {
        val stuck = stuck()
        if (!connected || !nativeMode() || !armedForWake || dismissedForCycle || root != null ||
            !NativeLockSession.valid(NativeLockSession.token) || (NativeLockSession.hasActivity() && !stuck) ||
            NativeLockSession.waitingForCallEnd || NativeLockSession.callHasScreen(this) ||
            appWindowAt > 0L || camerasInUse.isNotEmpty() ||
            !power.isInteractive || !keyguard.isKeyguardLocked) return
        LockDiary.note("lock screen did not open, using the overlay")
        LockGuard.suspect(when {
            stuck -> LockGuardPolicy.Reason.STUCK
            NativeLockSession.layers == null -> LockGuardPolicy.Reason.NO_PICTURE
            else -> LockGuardPolicy.Reason.NOT_OPENED
        })
        if (stuck) NativeLockSession.clear()
        overlayFallback = true
        showIfLocked()
    }

    // [BARU] Says why Android's own lock screen was left showing, for the problem report.
    private fun noteWakeResult() {
        if (!connected || !armedForWake || !power.isInteractive || !keyguard.isKeyguardLocked ||
            !prefs.getBoolean("overlay_enabled", false)) return
        LockDiary.note(when {
            root != null || (NativeLockSession.hasActivity() && !NativeLockSession.isCovered()) -> "wake: shown"
            stuck() -> "wake: NOT SHOWN, opened but not in front"
            NativeLockSession.isCovered() -> "wake: another app is above it"
            NativeLockSession.callHasScreen(this) || NativeLockSession.waitingForCallEnd -> "wake: waiting for a call"
            dismissedForCycle || (nativeMode() && NativeLockSession.consumed) -> "wake: closed by the user or a restart"
            nativeMode() && NativeLockSession.layers == null -> "wake: NOT SHOWN, wallpaper not loaded"
            else -> "wake: NOT SHOWN after $wakeAttempts tries"
        })
    }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            "overlay_enabled", "native_engine" -> {
                // Mode changes apply on the next actual lock cycle.
                armedForWake = false
                wakeGeneration++
                NativeLockSession.clear()
                handler.removeCallbacks(showAfterWake)
                handler.removeCallbacks(callWatch)
                removeOverlay()
                // [BARU] Enabling the preference never opens an overlay immediately.
                // The next SCREEN_OFF / SCREEN_ON cycle is required.
            }
            "revision" -> {
                // [BARU] Refresh cache on the next image save.
                cachedArtwork = null
                cachedRevision = Long.MIN_VALUE
                // [BARU] Keep the existing frame until the new revision is ready.
                if(root!=null)warmArtwork { saved ->
                    if(root!=null){layers=saved;if(saved==null)removeOverlay() else artwork?.invalidate()}
                } else warmArtwork()
            }
            // [BARU] Another picture without another wallpaper: whoever waits for the one being read gets the new one.
            StudioWall.KEY -> {
                val waiting = artworkReady; artworkReady = null
                cachedArtwork = null; cachedRevision = Long.MIN_VALUE; warmingRevision = null
                if (root != null) warmArtwork { saved -> waiting?.invoke(saved); if (root != null && saved != null) { layers = saved; artwork?.invalidate() } } else warmArtwork(waiting)
            }
            "allow_screenshots" -> {
                // [BARU] Apply only to our decorative overlay, never the system keyguard.
                val view=root
                val lp=view?.layoutParams as? WindowManager.LayoutParams
                if(view!=null&&lp!=null){
                    lp.flags=if(prefs.getBoolean("allow_screenshots",true))lp.flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
                        else lp.flags or WindowManager.LayoutParams.FLAG_SECURE
                    runCatching{windows.updateViewLayout(view,lp)}
                }
            }
            else -> artwork?.invalidate()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (connected) return
        connected = true
        StudioSound.preload(this) // [BARU] Preload while the service is active.
        armedForWake = false
        dismissedForCycle = false
        val screenReceiver = ScreenReceiver(
            onScreenOff = {
                profileCycle++
                // [BARU] Prepare exclusively on a real screen-off broadcast.
                armedForWake = prefs.getBoolean("overlay_enabled", false)
                dismissedForCycle = false
                overlayFallback = false
                LockDiary.note("screen off")
                wakeGeneration++
                handler.removeCallbacks(showAfterWake)
                handler.removeCallbacks(callWatch)
                if (modeListener == null) callQuietSince = 0L
                removeOverlay()
                handler.removeCallbacks(returnAfterCamera)
                appWindowAt = 0L
                cameraReleasedAt = 0L
                callAbove = false
                returns = 0
                NativeLockSession.clear()
                // [BARU] Apply scheduled profile off the UI thread before arming.
                if(armedForWake&&prefs.getString("wallpaper_rotation","off")!="off"){
                    val generation=profileCycle
                    Thread{
                        runCatching{WallpaperProfiles.rotateOnLock(applicationContext)}
                            .onFailure{Log.w("LockStudioProfile","Rotation skipped",it)}
                        handler.post{
                            if(connected&&armedForWake&&!dismissedForCycle&&generation==profileCycle){
                                if(nativeMode()&&!NativeLockSession.hasActivity())prepareNativeCycle()
                                else if(!nativeMode()&&power.isInteractive&&root==null)showIfLocked()
                            }
                        }
                    }.start()
                }else if (armedForWake && nativeMode()) prepareNativeCycle()
            },
            onScreenOn = {
                handler.removeCallbacks(showAfterWake)
                // [BARU] Never attach while the display is off or before a lock cycle.
                reopened = 0
                if (armedForWake && !dismissedForCycle) {
                    recoverOnWake()
                    if (nativeMode()) {
                        tryNativeLaunch()
                        startCallWatch()
                        if (!NativeLockSession.hasActivity()) handler.postDelayed(showAfterWake, 250L)
                    } else {
                        showIfLocked()
                        if (root == null) handler.postDelayed(showAfterWake, 250L)
                    }
                }
            },
            onUserPresent = {
                profileCycle++
                BootRecovery.recover(this) // [BARU] Bounded retry only after real unlock.
                reloadIfPlain()
                // [BARU] Cover biometric unlock before any expensive overlay cleanup.
                if(armedForWake&&!dismissedForCycle&&!NativeLockSession.callActive(this))
                    StudioAppearance.unlockSound(this)
                NativeLockSession.userPresent()
                armedForWake = false
                dismissedForCycle = true
                wakeGeneration++
                handler.removeCallbacks(callWatch)
                handler.removeCallbacks(showAfterWake)
                removeOverlay()
            }
        )
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenReceiver, ScreenReceiver.filter(), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenReceiver, ScreenReceiver.filter())
            }
            receiver = screenReceiver
            prefs.registerOnSharedPreferenceChangeListener(listener)
            recoveryConnected=true // [BARU]
            running=java.lang.ref.WeakReference(this)
            AccessGuard.connected(this)
            listenForCallMode() // [BARU]
            listenForCamera() // [BARU]
            warmArtwork()
            BootRecovery.recover(this)
            // [BARU] Recover if Android rebinds our service after the display
            // already went to sleep. Never open a new session over an active display.
            if (!power.isInteractive && prefs.getBoolean("overlay_enabled", false)) {
                armedForWake = true
                dismissedForCycle = false
                if (nativeMode()) prepareNativeCycle()
            } else if (LockGuard.expected() && power.isInteractive && keyguard.isKeyguardLocked) {
                // This service or the whole app was stopped in the middle of a lock. The user has
                // neither closed the lock screen nor begun to unlock, so it opens again.
                // Right after a wake it may simply be starting, as when Bank Shield ends its pause.
                if (LockGuard.awakeForMs() >= LockGuardPolicy.QUICK_MS) LockGuard.suspect(LockGuardPolicy.Reason.SERVICE_STOPPED)
                reopenIfLocked()
            }
        } catch (error: Exception) {
            Log.e("LockStudioOverlay", "Cannot start overlay", error)
            cleanUp()
        }
    }

    private fun canShow(): Boolean =
        connected && armedForWake && !dismissedForCycle && (!nativeMode() || overlayFallback) &&
            prefs.getBoolean("overlay_enabled", false) &&
            power.isInteractive && keyguard.isKeyguardLocked &&
            !NativeLockSession.callHasScreen(this)

    @Suppress("DEPRECATION")
    private fun showIfLocked() {
        if (root != null || !canShow()) return
        // [BARU] Reuse the already decoded layers instead of decoding on every wake.
        val revision=prefs.getLong("revision",0L)
        val saved = cachedArtwork?.takeIf{cachedRevision==revision}
        if(saved==null){
            // [BARU] Never decode a full-resolution bitmap on the wake/UI thread.
            // The real keyguard stays available while artwork is loading.
            val generation=wakeGeneration
            warmArtwork { loaded ->
                if(loaded!=null&&generation==wakeGeneration&&canShow()&&root==null)showIfLocked()
            }
            return
        }
        layers = saved

        // [BARU] One unframed edge-to-edge artwork view, with no app buttons,
        // titles, controls, padding or background frame.
        val container = FrameLayout(this).apply {
            setPadding(0, 0, 0, 0)
            setBackgroundColor(Color.TRANSPARENT)
            fitsSystemWindows = false
            clipChildren = false
            clipToPadding = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        // [BARU] Use the same glass UI as Native Lock Engine.
        val chrome = GlassLockChrome(this)
        // [BARU] Shared depth-clock view with the existing interactive chrome.
        val drawing = object : MultiStyleDepthClockView(this@LockscreenAccessibilityService) {
            override fun invalidate() { if (!ColdStart.holds(this)) super.invalidate() }
            override fun onDraw(canvas: Canvas) {
                if (SafeMode.plain) { SafeFace.drawPlain(canvas, this); return }
                ColdStart.draw(canvas, this, layerProvider(),
                    { to -> SafeFace.drawSafely(to, this, "clock", true) { super.onDraw(to) } },
                    { to, parts -> SafeFace.drawSafely(to, this, "controls", false) { chrome.draw(to, this, parts = parts) } })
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
                info.isDismissable = true
                info.isClickable = true
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_CLICK, getString(R.string.auth_shortcut_label)))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_DISMISS, "Dismiss LockStudio overlay"))
                // [BARU] Announce actual selection and omit disabled slots.
                if(LockShortcutPolicy.visible(chrome.shortcut(true)))info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020001,LockShortcutPicker.label(this@LockscreenAccessibilityService,chrome.shortcut(true))))
                if(LockShortcutPolicy.visible(chrome.shortcut(false)))info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020002,LockShortcutPicker.label(this@LockscreenAccessibilityService,chrome.shortcut(false))))
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(0x01020003, if(StudioLocale.ms(this@LockscreenAccessibilityService))"Notifikasi selepas pengesahan" else "Notifications after authentication"))
            }

            override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
                if (action == AccessibilityNodeInfo.ACTION_CLICK) {
                    dismissAnimated(requestAuthentication = true)
                    return true
                }
                if (action == 0x01020001 || action == 0x01020002) { // [BARU]
                    if(!closing){
                        val id=chrome.shortcut(action==0x01020001)
                        if(LockShortcutPolicy.local(id))chrome.runLocal(id)
                        else if(LockShortcutPolicy.visible(id))dismissAnimated(requestAuthentication=true,cameraAfterUnlock=true,shortcutAfterUnlock=id)
                    }
                    return true
                }
                if (action == 0x01020003) {
                    dismissAnimated(requestAuthentication = true, notificationsAfterUnlock = true)
                    return true
                }
                // [BARU] Both slot actions are handled above.
                if (action == AccessibilityNodeInfo.ACTION_DISMISS) {
                    // Preserve a way to reveal the native lockscreen without opening a request.
                    dismissAnimated(requestAuthentication = false)
                    return true
                }
                return super.performAccessibilityAction(action, arguments)
            }

            override fun performClick(): Boolean {
                super.performClick()
                return true
            }
        }.apply {
            layerProvider = { layers }
            allowAlbumBackdrop=true // [BARU] Live overlay only.
            fitsSystemWindows = false
            setPadding(0, 0, 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = getString(R.string.auth_overlay_hint)
        }
        container.addView(drawing, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))

        // [BARU] Keep the touch target stationary while translating the artwork.
        // This avoids coordinate jumps when the image follows the finger.
        var downX = 0f
        var downY = 0f
        var pointerId = MotionEvent.INVALID_POINTER_ID
        var dragging = false
        // [BARU] A tap must begin and end on the labeled authentication shortcut.
        var shortcutDown = GlassLockChrome.Action.NONE
        var tappedCardKey: String? = null
        var downAt = 0L
        var beganOnWallpaper = false
        val gestures = LockGestureReader(this) // [BARU]
        // [BARU] Gesture routing keeps notification scrolling separate from unlocking.
        var contentGesture=0
        var contentMoved=false
        var lastContentY=0f
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        fun resetDrag() {
            chrome.cancelNotificationGesture()
            contentGesture=0;contentMoved=false
            pointerId = MotionEvent.INVALID_POINTER_ID
            dragging = false
            shortcutDown = GlassLockChrome.Action.NONE
            if (!closing) {
                drawing.animate().cancel()
                drawing.animate()
                    .translationY(0f)
                    .setDuration(220L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }
        container.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                chrome.releaseFingerprint()
            if (closing || chrome.pocketed()) {
                true
            } else {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        drawing.animate().cancel()
                        drawing.translationY = 0f
                        pointerId = event.getPointerId(0)
                        downX = event.rawX
                        downY = event.rawY
                        dragging = false
                        shortcutDown = chrome.hit(event.x, event.y)
                        tappedCardKey = chrome.cardKey(event.x, event.y)
                        downAt = android.os.SystemClock.uptimeMillis()
                        contentGesture=chrome.contentGesture(event.x,event.y)
                        contentMoved=false;lastContentY=event.rawY
                        beganOnWallpaper = shortcutDown == GlassLockChrome.Action.NONE && contentGesture==0
                        chrome.pressFingerprint(event.x, event.y, beganOnWallpaper)
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if(contentGesture!=0 && event.pointerCount==1 && event.getPointerId(0)==pointerId) {
                            if(abs(event.rawY-downY)>slop||abs(event.rawX-downX)>slop)contentMoved=true
                            if(contentMoved&&contentGesture==3)chrome.scrollContent(event.rawY-lastContentY)
                            if(contentMoved&&contentGesture==1)chrome.moveNotificationSwipe(event.rawX-downX,event.rawY-downY)
                            lastContentY=event.rawY
                            return@setOnTouchListener true
                        }
                        if (event.pointerCount != 1 || event.getPointerId(0) != pointerId) {
                            resetDrag()
                        } else {
                            val up = downY - event.rawY
                            val sideways = abs(event.rawX - downX)
                            val reach = chrome.tapReach(shortcutDown, slop)
                            if (abs(up) > reach || sideways > reach) shortcutDown = GlassLockChrome.Action.NONE
                            if (!dragging && up > reach && up > sideways) { dragging = true; StudioSound.play(this, "swipe") }
                            if (dragging) {
                                drawing.translationY = -up.coerceIn(0f, container.height.toFloat())
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        chrome.releaseNotificationPress()
                        if(contentGesture!=0&&contentMoved&&pointerId!=MotionEvent.INVALID_POINTER_ID){
                            chrome.finishSwipe(contentGesture,event.rawX-downX,event.rawY-downY)
                            contentGesture=0;resetDrag();return@setOnTouchListener true
                        }
                        // As in NativeLockActivity: a quick swipe can arrive with only its start and its end.
                        if (pointerId != MotionEvent.INVALID_POINTER_ID && contentGesture == 0 && !dragging) {
                            val up = downY - event.rawY
                            dragging = up > chrome.tapReach(shortcutDown, slop) && up > abs(event.rawX - downX)
                        }
                        val gesture = gestures.end(beganOnWallpaper && pointerId != MotionEvent.INVALID_POINTER_ID && !dragging,
                            downX, downY, event.rawX, event.rawY, downAt, android.os.SystemClock.uptimeMillis(), container.width, slop) // [BARU]
                        if(gesture != null) {
                            when {
                                gesture == "editor" -> dismissAnimated(requestAuthentication = true, editorAfterUnlock = true)
                                gesture == "notifications" -> dismissAnimated(requestAuthentication = true, notificationsAfterUnlock = true)
                                gesture in LockGesturePolicy.local -> chrome.runLocal(gesture)
                                else -> dismissAnimated(requestAuthentication = true, cameraAfterUnlock = true, shortcutAfterUnlock = gesture)
                            }
                        } else if (pointerId != MotionEvent.INVALID_POINTER_ID && dragging &&
                            container.height > 0 && downY - event.rawY >= container.height * 0.5f) {
                            dismissAnimated(requestAuthentication = true)
                        } else if (pointerId != MotionEvent.INVALID_POINTER_ID && !dragging &&
                            shortcutDown != GlassLockChrome.Action.NONE &&
                            shortcutDown == chrome.hit(event.x, event.y) &&
                            (shortcutDown !in listOf(GlassLockChrome.Action.NOTIFICATION_CARD,GlassLockChrome.Action.NOTIFICATION_CARD_OPEN) || tappedCardKey == chrome.cardKey(event.x,event.y)) &&
                            abs(event.rawX - downX) <= chrome.tapReach(shortcutDown, slop) &&
                            abs(event.rawY - downY) <= chrome.tapReach(shortcutDown, slop) &&
                            chrome.shortcutAllowed(shortcutDown,android.os.SystemClock.uptimeMillis()-downAt)) {
                            chrome.notificationTapFeedback(shortcutDown)
                            when (shortcutDown) {
                                GlassLockChrome.Action.TORCH,GlassLockChrome.Action.CAMERA -> { // [BARU]
                                    val id=chrome.shortcut(shortcutDown==GlassLockChrome.Action.TORCH)
                                    if(LockShortcutPolicy.local(id))chrome.runLocal(id)
                                    else if(LockShortcutPolicy.visible(id))dismissAnimated(requestAuthentication=true,cameraAfterUnlock=true,shortcutAfterUnlock=id)
                                }
                                GlassLockChrome.Action.NOTIFICATIONS -> dismissAnimated(requestAuthentication = true, notificationsAfterUnlock = true)
                                GlassLockChrome.Action.NOTIFICATION_CARD -> {
                                    val protectedCard=chrome.protectedEntry(event.x,event.y,tappedCardKey) // [BARU]
                                    if(protectedCard!=null)dismissAnimated(requestAuthentication=true,notificationsAfterUnlock=true,notificationKey=protectedCard.key)
                                    else chrome.expandCard(tappedCardKey)
                                }
                                GlassLockChrome.Action.NOTIFICATION_IMAGE -> chrome.togglePhoto()
                                GlassLockChrome.Action.NOTIFICATION_CARD_OPEN -> {
                                    val n=chrome.directEntry(event.x,event.y)
                                    if(n!=null&&n.key==tappedCardKey)dismissAnimated(requestAuthentication=true,notificationsAfterUnlock=true,notificationKey=n.key,openNotification=true,openPost=n.postTime)
                                }
                                GlassLockChrome.Action.NOTIFICATION_CLOSE -> chrome.collapseCard()
                                GlassLockChrome.Action.NOTIFICATION_MORE -> chrome.readMore()
                                GlassLockChrome.Action.NOTIFICATION_PREV -> chrome.page(-1)
                                GlassLockChrome.Action.NOTIFICATION_NEXT -> chrome.page(1)
                                GlassLockChrome.Action.NOTIFICATION_LIST_PREV -> chrome.listPage(-1)
                                GlassLockChrome.Action.NOTIFICATION_LIST_NEXT -> chrome.listPage(1)
                                GlassLockChrome.Action.WIDGET -> chrome.widgetAction(event.x,event.y)
                                GlassLockChrome.Action.NOTIFICATION_REPLY -> dismissAnimated(requestAuthentication = true,
                                    notificationsAfterUnlock = true, notificationKey = chrome.selectedNotification()?.key, replyNotification = true)
                                GlassLockChrome.Action.NOTIFICATION_OPEN -> dismissAnimated(requestAuthentication = true,
                                    notificationsAfterUnlock = true, notificationKey = chrome.selectedNotification()?.key,
                                    openNotification = chrome.selectedNotification()?.let{it.canOpen&&!it.redacted} == true,openPost=chrome.selectedNotification()?.postTime) // [BARU]
                                else -> dismissAnimated(requestAuthentication = true)
                            }
                        } else {
                            resetDrag()
                        }
                        true
                    }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN,
                    MotionEvent.ACTION_POINTER_UP -> {
                        resetDrag()
                        true
                    }
                    else -> true
                }
            }
        }

        val layout = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_FULLSCREEN or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                (if(prefs.getBoolean("allow_screenshots",true))0 else WindowManager.LayoutParams.FLAG_SECURE),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            // [BARU] Do not reserve an inset inside the artwork for system bars.
            if (Build.VERSION.SDK_INT >= 30) {
                setFitInsetsTypes(0)
                setFitInsetsSides(0)
                setFitInsetsIgnoringVisibility(false)
            }
            title = "LockStudio Depth Overlay"
        }
        try {
            windows.addView(container, layout)
            root = container
            artwork = drawing
            LockGuard.shown()
            closing = false
            container.requestApplyInsets()
            // [BARU] Record measured bounds for device-side layout diagnostics.
            container.post {
                if (root === container) {
                    Log.d("LockStudioOverlay", "Overlay bounds: " + container.width + "x" + container.height)
                }
            }
            handler.removeCallbacks(refresh)
            handler.post(refresh)
        } catch (error: Exception) {
            Log.w("LockStudioOverlay", "Android did not allow the overlay window", error)
            try {
                if (container.isAttachedToWindow) windows.removeViewImmediate(container)
            } catch (cleanupError: Exception) {
                Log.w("LockStudioOverlay", "Could not remove failed overlay", cleanupError)
            }
            layers = null
        }
    }

    private fun dismissAnimated(requestAuthentication: Boolean = true, cameraAfterUnlock: Boolean = false, notificationsAfterUnlock: Boolean = false, notificationKey: String? = null, replyNotification: Boolean = false, openNotification: Boolean = false, editorAfterUnlock: Boolean = false,openPost:Long?=null,shortcutAfterUnlock:String?=null) {
        val current = root ?: return
        val drawing = artwork ?: return
        if (closing) return
        LockGuard.done()
        val openToken=if(openNotification)LockNotificationService.prepareOpen(notificationKey,openPost) else null
        if(openNotification&&openToken==null){LockNotificationService.showOpenUnavailable(this);return}
        closing = true
        dismissedForCycle = true
        armedForWake = false
        handler.removeCallbacks(showAfterWake)
        handler.removeCallbacks(refresh)
        // [BARU] Finish the finger-driven slide from its current position.
        // Dismiss only this decorative window; Android owns authentication.
        drawing.animate().cancel()
        drawing.animate()
            .translationY(-current.height.toFloat())
            .setDuration(240L)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { completeDismiss(current, requestAuthentication, cameraAfterUnlock, notificationsAfterUnlock, notificationKey, replyNotification, openNotification, editorAfterUnlock,openToken,shortcutAfterUnlock) }
            .start()
        // Failsafe in case the view animation is interrupted.
        handler.postDelayed({
            completeDismiss(current, requestAuthentication, cameraAfterUnlock, notificationsAfterUnlock, notificationKey, replyNotification, openNotification, editorAfterUnlock,openToken,shortcutAfterUnlock)
        }, 400L)
    }

    // [BARU] Drop the touchable accessibility window BEFORE opening any native
    // credential UI. Never overlay or receive touches on the PIN/biometric prompt.
    private fun completeDismiss(current: FrameLayout, requestAuthentication: Boolean, cameraAfterUnlock: Boolean, notificationsAfterUnlock: Boolean, notificationKey: String?, replyNotification: Boolean, openNotification: Boolean, editorAfterUnlock: Boolean,openToken:String?,shortcutAfterUnlock:String?) {
        if (root !== current) return
        removeOverlay()
        // [BARU] Fingerprint may unlock Android during animation; preserve the
        // requested destination. The non-exported bridge checks both keyguard states.
        if (!requestAuthentication || !connected || !power.isInteractive ||
            !prefs.getBoolean("overlay_enabled", false)){LockNotificationService.discardOpen(openToken);return}
        try {
            startActivity(Intent(this, KeyguardUnlockActivity::class.java).apply {
                putExtra("camera_after_unlock", cameraAfterUnlock)
                putExtra("shortcut_after_unlock",shortcutAfterUnlock) // [BARU]
                putExtra("notifications_after_unlock", notificationsAfterUnlock)
                putExtra("notification_key", notificationKey)
                putExtra("notification_reply", replyNotification)
                putExtra("notification_open", openNotification)
                putExtra("notification_open_token",openToken)
                putExtra("editor_after_unlock", editorAfterUnlock)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            })
        } catch (error: Exception) {
            // If the OS denies the activity launch, the real keyguard remains available.
            LockNotificationService.discardOpen(openToken)
            Log.w("LockStudioOverlay", "Native keyguard handoff unavailable", error)
        }
    }

    private fun removeOverlay() {
        handler.removeCallbacks(refresh)
        val current = root
        val drawing = artwork
        root = null
        artwork = null
        // [BARU] Cancel artwork animations before removing the window.
        drawing?.animate()?.cancel()
        closing = false
        layers = null
        if (current != null) {
            current.animate().cancel()
            try {
                windows.removeViewImmediate(current)
            } catch (error: Exception) {
                Log.w("LockStudioOverlay", "Overlay already detached", error)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // [BARU] Bank Shield: when a chosen banking app comes to the foreground,
        // turn this accessibility service genuinely OFF at once (disableSelf, no
        // special permission) so the bank, which refuses to run beside any
        // accessibility service, can open. The Bank Shield foreground service turns
        // it back ON (via WRITE_SECURE_SETTINGS) once the bank is left. Only the
        // foreground package name is read here, never window content.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (pkg != null) lastWindow = pkg
            if (pkg != null && pkg != packageName && !keyguard.isKeyguardLocked &&
                BankShield.isEnabled(this) && BankShield.isBankPackage(this, pkg)) {
                // [BARU] Only turn ourselves off if we can turn ourselves back on
                // afterwards. Turning off needs no permission, but re-enabling needs
                // WRITE_SECURE_SETTINGS. Without that grant (e.g. it was lost after a
                // reinstall), disabling here would leave the lock screen dead with no
                // automatic way back. In that case we do nothing and keep the lock
                // screen working; the Bank Shield screen shows that setup is incomplete.
                if (BankShield.canWriteSecureSettings(this)) {
                    BankShield.markPaused(this, true)
                    LockDiary.note("bank shield: paused at once")
                    runCatching { BankShield.start(this) } // ensure the re-enabler is running
                    runCatching { disableSelf() }
                }
                return
            }
        }
        // [BARU] Tell an app opened above the lock screen from Android's own windows.
        // Again only the package name is used, and only its time is kept.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && armedForWake) {
            val pkg = event.packageName?.toString()
            if (pkg != null && pkg == homePackage) {
                if (appWindowAt > 0L) returnToFront()
            } else if (pkg != null && pkg != packageName && pkg != "com.android.systemui" && pkg != "android")
                appWindowAt = SystemClock.elapsedRealtime()
        }
        // Only query Android's own keyguard state to stop drawing after unlock.
        if (root != null && !keyguard.isKeyguardLocked) {
            // [BARU] Still requires both Android lock states to be clear.
            if(armedForWake&&!dismissedForCycle&&!NativeLockSession.callActive(this))
                StudioAppearance.unlockSound(this)
            armedForWake = false
            dismissedForCycle = true
            handler.removeCallbacks(showAfterWake)
            removeOverlay()
        }
    }

    // [BARU] Android asks for spoken or vibrating feedback to stop. This service gives
    // none, and the request says nothing about the lock, so the lock screen stays.
    override fun onInterrupt() {
        LockDiary.note("accessibility interrupt ignored")
    }

    // [BARU] Release only the inactive prewarm reference under severe memory pressure.
    // Never recycle shared bitmaps: an Activity or renderer may still own them.
    @Suppress("DEPRECATION")
    override fun onTrimMemory(level:Int){
        super.onTrimMemory(level)
        if(level==android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL||
            level>=android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE){
            if(connected&&root==null&&!armedForWake&&!NativeLockSession.hasActivity()&&!keyguard.isKeyguardLocked){
                cacheGeneration++;warmingRevision=null;artworkReady=null
                cachedArtwork=null;cachedRevision=Long.MIN_VALUE
            }
        }
    }

    private fun cleanUp() {
        NativeLockSession.clear()
        if (running?.get() === this) running = null
        connected = false
        stopListeningForCallMode() // [BARU]
        stopListeningForCamera() // [BARU]
        recoveryConnected=false // [BARU]
        armedForWake = false
        cacheGeneration++
        warmingRevision = null // [BARU]
        artworkReady = null // [BARU]
        cachedArtwork = null
        cachedRevision = Long.MIN_VALUE
        handler.removeCallbacksAndMessages(null)
        removeOverlay()
        prefs.unregisterOnSharedPreferenceChangeListener(listener)
        receiver?.let {
            try {
                unregisterReceiver(it)
            } catch (error: IllegalArgumentException) {
                Log.w("LockStudioOverlay", "Receiver already unregistered", error)
            }
        }
        receiver = null
    }

    override fun onUnbind(intent: Intent?): Boolean {
        AccessGuard.unbound(this, lastWindow)
        cleanUp()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanUp()
        super.onDestroy()
    }
}
