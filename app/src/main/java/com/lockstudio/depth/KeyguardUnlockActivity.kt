package com.lockstudio.depth

import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.View
import android.view.WindowManager

// [BARU] Native keyguard bridge. BiometricPrompt authenticates an app, not
// the device's lockscreen. Request keyguard dismissal directly so there is
// only one system-controlled authentication flow.
class KeyguardUnlockActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val power by lazy { getSystemService(PowerManager::class.java) }
    private var requested = false
    private var completed = false
    private var receiverRegistered = false
    private var artwork: DepthStore.Layers? = null
    private val renderer = DepthRenderer()

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) closeBridge()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No background unlock or screen wake. If Android completed authentication
        // during the overlay handoff, deliver the already selected destination.
        if (!power.isInteractive || !DepthStore.prefs(this).getBoolean("overlay_enabled", false)) {
            closeBridge()
            return
        }
        if(LockShortcutPolicy.deviceUnlocked(keyguard.isKeyguardLocked,keyguard.isDeviceLocked)){
            returnHomeAfterSystemUnlock(0) // [BARU]
            return
        }
        setShowWhenLocked(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        artwork = StudioWall.layers(this) ?: DepthStore.load(this) // [BARU]
        // A passive depth-artwork backdrop only. The OS may replace it with
        // its own keyguard background. No app PIN field or biometric UI.
        setContentView(object : View(this) {
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val saved = artwork
                if (saved != null) {
                    renderer.render(canvas, this@KeyguardUnlockActivity, saved, width, height)
                } else {
                    canvas.drawColor(Color.TRANSPARENT)
                }
            }
        })
        try {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(screenOff, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(screenOff, filter)
            }
            receiverRegistered = true
        } catch (error: Exception) {
            Log.w("LockStudioKeyguard", "Cannot observe screen-off", error)
            closeBridge()
            return
        }
        // Fail closed if Android never sends a result.
        handler.postDelayed({ closeBridge() }, 120_000L)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (requested || completed || isFinishing) return
        window.decorView.post {
            if (!requested && !completed && !isFinishing && !isDestroyed) {
                requestNativeUnlock()
            }
        }
    }

    private fun requestNativeUnlock() {
        if (requested || completed) return
        if (!power.isInteractive) {
            closeBridge()
            return
        }
        if(LockShortcutPolicy.deviceUnlocked(keyguard.isKeyguardLocked,keyguard.isDeviceLocked)){
            returnHomeAfterSystemUnlock(0) // [BARU] Preserve the captured shortcut after an unlock race.
            return
        }
        requested = true
        try {
            // Pixel decides whether fingerprint, PIN, pattern or password
            // is permitted. This API cannot waive secure authentication.
            keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    if (completed || isFinishing || isDestroyed) return
                    // The authoritative callback is keyguard dismissal, not
                    // an application-level biometric success result.
                    setShowWhenLocked(false)
                    returnHomeAfterSystemUnlock(12)
                }

                override fun onDismissCancelled() {
                    closeBridge()
                }

                override fun onDismissError() {
                    closeBridge()
                }
            })
        } catch (error: Exception) {
            Log.w("LockStudioKeyguard", "Native keyguard request failed", error)
            closeBridge()
        }
    }

    private fun returnHomeAfterSystemUnlock(remaining: Int) {
        if (completed || isFinishing || isDestroyed) return
        if (!power.isInteractive) {
            closeBridge()
            return
        }
        if (keyguard.isDeviceLocked || keyguard.isKeyguardLocked) {
            // Allow the OS transition to settle. Never try to bypass either state.
            if (remaining > 0) {
                handler.postDelayed({ returnHomeAfterSystemUnlock(remaining - 1) }, 100L)
            } else {
                closeBridge()
            }
            return
        }
        completed = true
        var directLaunch=false
        try {
            // [BARU] Both actual keyguard states were checked above.
            StudioAppearance.unlockSound(this)
            if (intent.getBooleanExtra("editor_after_unlock", false)) openStudioEditor(this)
            else if (intent.getBooleanExtra("notifications_after_unlock", false)) {
                val key = intent.getStringExtra("notification_key")
                if(intent.getBooleanExtra("notification_open",false)){
                    directLaunch=LockNotificationService.openPrepared(this,intent.getStringExtra("notification_open_token"))
                    if(!directLaunch)LockNotificationService.showOpenUnavailable(this)
                }else openAuthenticatedNotifications(this,key,intent.getBooleanExtra("notification_reply",false))
            }
            else if (intent.getBooleanExtra("camera_after_unlock", false)) openAuthenticatedCamera(this,intent.getStringExtra("shortcut_after_unlock"))
            else startActivity(Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (error: Exception) {
            Log.w("LockStudioKeyguard", "Launcher unavailable; returning to previous task", error)
        } finally {
            if(directLaunch)finish() else finishAndRemoveTask()
            // [BARU] Best-effort exit transition only after confirmed Android unlock.
            if(DepthStore.prefs(this).getBoolean("master_dissolve",true)&&IntelligentStudio.motion(this)&&!LockPerformance.constrained(this)) // [BARU] Same exit motion policy.
                overridePendingTransition(0,R.anim.studio_unlock_dissolve)
        }
    }

    private fun closeBridge() {
        if (completed || isFinishing || isDestroyed) return
        completed = true
        LockNotificationService.discardOpen(intent.getStringExtra("notification_open_token"))
        handler.removeCallbacksAndMessages(null)
        setShowWhenLocked(false)
        finishAndRemoveTask()
    }

    @Deprecated("Native back navigation remains a cancellation path")
    override fun onBackPressed() {
        closeBridge()
    }

    override fun onDestroy() {
        LockNotificationService.discardOpen(intent.getStringExtra("notification_open_token"))
        handler.removeCallbacksAndMessages(null)
        if (receiverRegistered) {
            try {
                unregisterReceiver(screenOff)
            } catch (error: IllegalArgumentException) {
                Log.w("LockStudioKeyguard", "Screen receiver already removed", error)
            }
            receiverRegistered = false
        }
        artwork = null
        super.onDestroy()
    }
}
