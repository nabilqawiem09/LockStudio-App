package com.lockstudio.depth

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import kotlin.math.abs

/** [BARU] What touches on the empty wallpaper of the lock screen do. */
internal enum class LockGesture(val key: String, val default: String) {
    DOUBLE_TAP("gesture_double_tap", "none"),
    HOLD("gesture_hold", "editor"),
    LEFT("gesture_left", "none"),
    RIGHT("gesture_right", "none"),
}

internal object LockGesturePolicy {
    /** These work without unlocking. */
    val local = listOf("sleep", "torch", "play_pause", "next_track", "focus")
    /** These ask Android for the fingerprint or PIN first. */
    val afterUnlock = listOf("camera", "phone", "calculator", "calendar", "notifications", "editor")
    val actions = listOf("none") + local + afterUnlock

    fun normalize(raw: String?, gesture: LockGesture) =
        raw?.takeIf { it in actions || LockShortcutPolicy.appPackage(it) != null } ?: gesture.default

    private const val DOUBLE_TAP_MS = 320L

    /**
     * The gesture that ends now, or null. All distances are in pixels. Swipes that start at the edge
     * belong to Android's own back gesture, and slanted ones may be meant to unlock.
     */
    fun read(startX: Float, dx: Float, dy: Float, heldMs: Long, sinceTapMs: Long, tapDistance: Float,
             width: Float, slop: Float, density: Float): LockGesture? {
        val still = abs(dx) <= slop && abs(dy) <= slop
        if (still) return when {
            heldMs >= 650L -> LockGesture.HOLD
            heldMs < 250L && sinceTapMs in 0..DOUBLE_TAP_MS && tapDistance <= 48f * density -> LockGesture.DOUBLE_TAP
            else -> null
        }
        val edge = 28f * density
        if (startX < edge || startX > width - edge || heldMs > 900L) return null
        if (abs(dx) < width * .22f || abs(dx) < abs(dy) * 2f) return null
        return if (dx < 0) LockGesture.LEFT else LockGesture.RIGHT
    }
}

/** Follows the touches of one lock screen. [begun] is false when the touch belongs to a button, card or widget. */
internal class LockGestureReader(private val c: Context) {
    private var tapAt = -10_000L
    private var tapX = 0f
    private var tapY = 0f

    /** The action to run, or null when the touch means nothing here. */
    fun end(begun: Boolean, startX: Float, startY: Float, endX: Float, endY: Float, downAt: Long, now: Long, width: Int, slop: Int): String? {
        if (!begun) { tapAt = -10_000L; return null }
        val density = c.resources.displayMetrics.density
        val dx = endX - startX
        val dy = endY - startY
        val found = LockGesturePolicy.read(startX, dx, dy, now - downAt, downAt - tapAt,
            kotlin.math.hypot(startX - tapX, startY - tapY), width.toFloat(), slop.toFloat(), density)
        val tap = found == null && abs(dx) <= slop && abs(dy) <= slop && now - downAt < 250L
        tapAt = if (tap) now else -10_000L
        tapX = startX
        tapY = startY
        return found?.let { action(c, it) }?.takeIf { it != "none" }
    }

    companion object {
        fun action(c: Context, gesture: LockGesture) = LockGesturePolicy.normalize(DepthStore.prefs(c).getString(gesture.key, gesture.default), gesture)
        fun label(c: Context, id: String): String {
            val ms = StudioLocale.ms(c)
            return when (id) {
                "sleep" -> if (ms) "Padam skrin" else "Turn the screen off"
                "play_pause" -> if (ms) "Main / jeda muzik" else "Play / pause music"
                "next_track" -> if (ms) "Lagu seterusnya" else "Next song"
                "focus" -> if (ms) "Mod fokus seterusnya" else "Next focus mode"
                "notifications" -> if (ms) "Semua notifikasi" else "All notifications"
                "editor" -> if (ms) "Editor lockscreen" else "Lock screen editor"
                else -> LockShortcutPicker.label(c, id)
            }
        }
    }
}

internal object PocketPolicy {
    const val WATCH_MS = 15_000L
    const val SETTLE_MS = 700L
    const val SLEEP_MS = 6_000L
    /** Three covered wakes in a row within a minute look like a person at a phone with a bad sensor. */
    fun trusts(blockedWakes: List<Long>, now: Long) = blockedWakes.count { now - it in 0..60_000L } < 3
}

/**
 * [BARU] Pocket mode, off until the user turns it on. Right after a wake it ignores touches while the
 * proximity sensor is covered, and turns the screen off again. Android's fingerprint and PIN stay as they are.
 */
internal class PocketGuard(private val c: Context, private val changed: () -> Unit) : SensorEventListener {
    private val manager = c.getSystemService(SensorManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var near = false
    private var bypassUntil = 0L
    private val wakes = mutableListOf<Long>()
    var blocked = false
        private set

    /** Called while the lock screen is drawn; does nothing later than a few seconds after a wake. */
    fun update() {
        if (active || !DepthStore.prefs(c).getBoolean(KEY, false)) return
        val awake = LockGuard.awakeForMs()
        val now = android.os.SystemClock.elapsedRealtime()
        if (awake > 2_000L || now < bypassUntil) return
        val sensor = manager.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return
        active = manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        if (active) handler.postDelayed(end, PocketPolicy.WATCH_MS)
    }

    fun stop() {
        if (active) manager.unregisterListener(this)
        active = false
        near = false
        handler.removeCallbacksAndMessages(null)
        if (blocked) { blocked = false; changed() }
    }

    private val end = Runnable { stop() }
    private val block = Runnable {
        if (!near) return@Runnable
        val now = android.os.SystemClock.elapsedRealtime()
        wakes += now
        while (wakes.size > 3) wakes.removeAt(0)
        if (!PocketPolicy.trusts(wakes, now)) { wakes.clear(); bypassUntil = now + 120_000L; LockDiary.note("pocket mode paused, sensor stays covered"); stop(); return@Runnable }
        blocked = true
        changed()
        handler.postDelayed(sleep, PocketPolicy.SLEEP_MS)
    }
    private val sleep = Runnable {
        if (blocked) { LockDiary.note("pocket mode turned the screen off"); LockscreenAccessibilityService.sleepScreen() }
        stop()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    override fun onSensorChanged(event: SensorEvent) {
        val covered = event.values[0] < minOf(event.sensor.maximumRange, 5f)
        if (covered == near) return
        near = covered
        handler.removeCallbacks(block)
        handler.removeCallbacks(sleep)
        if (near) handler.postDelayed(block, PocketPolicy.SETTLE_MS)
        else if (blocked) { blocked = false; wakes.clear(); changed() }
    }

    companion object {
        const val KEY = "pocket_mode"
        fun available(c: Context) = c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_PROXIMITY) != null
    }
}
