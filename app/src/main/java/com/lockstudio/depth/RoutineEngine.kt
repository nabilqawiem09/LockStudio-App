package com.lockstudio.depth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.app.NotificationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.util.Log
import java.util.Calendar
import org.json.JSONArray
import org.json.JSONObject

/**
 * [BARU] Turns focus modes on and off by themselves. It listens for changes instead of polling, and
 * without an enabled routine it listens to nothing.
 */
internal object RoutineEngine {
    const val LIST = "routines"
    const val ON = "routines_enabled"
    private const val HISTORY = 30
    private const val BUSY_RETRY = 8000L
    private const val MAX_RETRY = 5

    @Volatile private var app: Context? = null
    private var worker: Handler? = null
    private var listening = false
    private var bluetoothListening = false
    private var retries = 0
    private val connected = mutableSetOf<String>()
    /** Limits the notifications while a routine that asks for it is on. Read when cards are listed. */
    @Volatile var notices = 0
        private set

    /** Where the routines stand. It belongs to this phone, so it is not part of the settings or a backup. */
    private fun store(c: Context) = c.getSharedPreferences("routine_state", Context.MODE_PRIVATE)
    fun list(c: Context) = RoutinePolicy.decode(DepthStore.prefs(c).getString(LIST, null))
    fun on(c: Context) = DepthStore.prefs(c).getBoolean(ON, true)
    fun running(c: Context): String = store(c).getString("routine", "").orEmpty()
    fun overruled(c: Context): String = store(c).getString("overruled", "").orEmpty()

    fun save(c: Context, routines: List<Routine>) {
        DepthStore.prefs(c).edit().putString(LIST, RoutinePolicy.encode(routines)).apply()
        sync(c)
    }

    fun install(c: Context) {
        app = c.applicationContext
        if (list(c).any { it.enabled } || running(c).isNotEmpty()) sync(c, 5000L) // After the first lock screen is drawn.
    }

    /** After the routines changed: listens to what they need and looks at once. */
    fun sync(c: Context, delay: Long = 400L) {
        app = c.applicationContext
        val handler = handler()
        handler.post { runCatching { listen(c.applicationContext) }.onFailure { Log.w(TAG, "Cannot listen", it) } }
        check(delay)
    }

    /** Something may have changed. Many calls in a row become one look. */
    fun check(delay: Long = 400L) {
        val handler = worker ?: return
        handler.removeCallbacks(look)
        handler.postDelayed(look, delay)
    }

    @Synchronized private fun handler() = worker ?: Handler(HandlerThread("LockStudioRoutines", android.os.Process.THREAD_PRIORITY_BACKGROUND)
        .apply { start() }.looper).also { worker = it }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    @Suppress("DEPRECATION")
                    val device: BluetoothDevice? = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    val address = device?.address ?: return
                    if (intent.action == BluetoothDevice.ACTION_ACL_CONNECTED) connected += address else connected -= address
                }
            }
            // The look is changed while the screen is dark, so that it is ready before the phone wakes.
            check(if (intent.action == Intent.ACTION_SCREEN_OFF) 1200L else 400L)
        }
    }
    private val audio = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = check()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = check()
    }

    private fun listen(c: Context) {
        val active = if (on(c)) list(c).filter { it.enabled } else emptyList()
        if (listening) {
            runCatching { c.unregisterReceiver(receiver) }
            c.getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(audio)
            listening = false
        }
        if (active.isEmpty()) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_TIME_CHANGED); addAction(Intent.ACTION_TIMEZONE_CHANGED)
            if (active.any { it.charging != Routine.ANY }) { addAction(Intent.ACTION_POWER_CONNECTED); addAction(Intent.ACTION_POWER_DISCONNECTED) }
            if (active.any { it.batteryBelow > 0 }) addAction(Intent.ACTION_BATTERY_CHANGED)
            if (active.any { it.saver }) addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            if (active.any { it.dnd }) addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
        }
        bluetoothListening = active.any { it.bluetooth.isNotEmpty() } && NamedBattery.allowed(c)
        if (bluetoothListening) {
            filter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            filter.addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            connected.clear()
            connected += devices(c).filter { it.third }.map { it.first }
        }
        val handler = handler()
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_EXPORTED)
        else @SuppressLint("UnspecifiedRegisterReceiverFlag") c.registerReceiver(receiver, filter, null, handler)
        if (active.any { it.headphones }) c.getSystemService(AudioManager::class.java).registerAudioDeviceCallback(audio, handler)
        listening = true
    }

    /** Paired devices as address, name and whether they are connected. Empty without the permission. */
    @SuppressLint("MissingPermission")
    fun devices(c: Context): List<Triple<String, String, Boolean>> = runCatching {
        if (!NamedBattery.allowed(c)) return emptyList()
        val adapter = c.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        adapter.bondedDevices.orEmpty().map { d ->
            // Outside the public SDK. Without it a device counts from its next connection.
            val on = runCatching { BluetoothDevice::class.java.getMethod("isConnected").invoke(d) as Boolean }.getOrDefault(false)
            Triple(d.address, (if (Build.VERSION.SDK_INT >= 30) d.alias else null) ?: d.name ?: d.address, on)
        }.sortedBy { it.second.lowercase() }
    }.getOrDefault(emptyList())

    fun context(c: Context): RoutineContext {
        val now = Calendar.getInstance()
        val battery = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
        val outputs = c.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val filter = c.getSystemService(NotificationManager::class.java).currentInterruptionFilter
        return RoutineContext(
            day = (now.get(Calendar.DAY_OF_WEEK) + 5) % 7,
            minute = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE),
            charging = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0,
            battery = if (level < 0) 100 else level * 100 / scale,
            saver = c.getSystemService(PowerManager::class.java).isPowerSaveMode,
            dnd = filter > NotificationManager.INTERRUPTION_FILTER_ALL,
            headphones = outputs.any { it.type in HEADPHONES },
            bluetooth = connected.toSet())
    }
    private val HEADPHONES = setOf(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_USB_HEADSET, 26 /* TYPE_BLE_HEADSET */)

    private val look: Runnable = Runnable {
        val c = app ?: return@Runnable
        runCatching { step(c) }.onSuccess { retries = 0 }.onFailure {
            // A picture is being processed, or there is no wallpaper yet.
            if (it is FocusModes.Busy && retries < MAX_RETRY) { retries++; check(BUSY_RETRY * retries) }
            else { retries = 0; Log.w(TAG, "Routine not applied", it) }
        }
    }

    private fun step(c: Context) {
        val routines = if (on(c)) list(c) else emptyList()
        val now = context(c)
        plan(c, routines, now)
        val modes = FocusModes.list(c)
        val ids = modes.map { it.id }.toSet()
        val p = store(c)
        val state = RoutineState(running(c), p.getString("before", "").orEmpty(), p.getString("applied", "").orEmpty(), overruled(c))
        val current = FocusModes.active(c)?.id.orEmpty()
        val winner = RoutinePolicy.winner(routines, now, ids, state.routine)
        val decision = RoutinePolicy.decide(winner, state, current, ids)
        val target = decision.switchTo
        if (target != null) {
            // An open settings screen or editor shows the look in use; changing it there would mix the two.
            if (LockDiary.screensOpen()) return
            FocusModes.switch(c, target.ifEmpty { null }, self = true)
        }
        notices = if (decision.state.routine.isEmpty()) 0 else winner?.notices ?: 0
        if (decision.state == state) return
        val name = { id: String -> modes.firstOrNull { it.id == id }?.name.orEmpty() }
        val before = routines.firstOrNull { it.id == state.routine }?.name.orEmpty()
        when {
            decision.state.overruled.isNotEmpty() && state.overruled != decision.state.overruled -> remember(c, "hand", before, name(current))
            decision.state.routine.isNotEmpty() && decision.state.routine != state.routine -> remember(c, "on", winner?.name.orEmpty(), name(decision.state.applied))
            state.routine.isNotEmpty() && decision.state.routine.isEmpty() -> remember(c, "off", before, name(target ?: current))
        }
        p.edit().putString("routine", decision.state.routine).putString("before", decision.state.before)
            .putString("applied", decision.state.applied).putString("overruled", decision.state.overruled).commit()
    }

    /** Wakes the engine when a time window begins or ends. While the phone sleeps this waits for the next wake. */
    private fun plan(c: Context, routines: List<Routine>, now: RoutineContext) {
        val minutes = RoutinePolicy.nextChange(routines, now.day, now.minute)
        if (minutes == null) { BootRecovery.cancelRoutine(c); return }
        val second = Calendar.getInstance().get(Calendar.SECOND)
        val delay = minutes * 60_000L - second * 1000L + 1500L
        BootRecovery.routine(c, delay)
        // The alarm may come some minutes late; while the process runs awake this is on time.
        worker?.let { it.removeCallbacks(tick); it.postDelayed(tick, delay) }
    }
    private val tick = Runnable { check(0L) }

    data class Event(val at: Long, val kind: String, val routine: String, val mode: String)
    fun history(c: Context): List<Event> = runCatching {
        val items = JSONArray(store(c).getString("history", "[]"))
        (0 until items.length()).map { items.getJSONObject(it) }.map { Event(it.getLong("at"), it.getString("kind"), it.optString("routine"), it.optString("mode")) }
    }.getOrDefault(emptyList())
    fun clearHistory(c: Context) = store(c).edit().remove("history").apply()
    private fun remember(c: Context, kind: String, routine: String, mode: String) {
        val events = listOf(Event(System.currentTimeMillis(), kind, routine, mode)) + history(c)
        store(c).edit().putString("history", JSONArray().apply {
            events.take(HISTORY).forEach { put(JSONObject().put("at", it.at).put("kind", it.kind).put("routine", it.routine).put("mode", it.mode)) }
        }.toString()).apply()
        LockDiary.note("routine $kind")
    }

    private const val TAG = "LockStudioRoutine"
}
