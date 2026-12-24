package com.lockstudio.depth

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.media.AudioManager
import android.os.BatteryManager
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal object StudioAppearance {
    fun light(context: Context): Boolean = when (DepthStore.prefs(context).getString("chrome_theme","system")) {
        "light" -> true
        "dark" -> false
        else -> context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
    }
    fun ink(context: Context): Int = if(light(context)) 0xff161a21.toInt() else Color.WHITE
    fun secondary(context: Context): Int = if(light(context)) 0xff414952.toInt() else 0xffe1e5ed.toInt()
    fun battery(context: Context): Pair<Int,Boolean> = try {
        val info = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = info?.getIntExtra(BatteryManager.EXTRA_LEVEL,-1) ?: -1
        val scale = info?.getIntExtra(BatteryManager.EXTRA_SCALE,-1) ?: -1
        val plugged = (info?.getIntExtra(BatteryManager.EXTRA_PLUGGED,0) ?: 0) != 0
        (if(level >= 0 && scale > 0) (100*level/scale).coerceIn(0,100) else -1) to plugged
    } catch (_: Exception) { -1 to false }

    fun widgets(context: Context): List<Pair<String,String>> {
        val prefs = DepthStore.prefs(context)
        val items = mutableListOf<Pair<String,String>>()
        if(prefs.getBoolean("widget_battery",false)) {
            val battery = battery(context).first
            items.add("BATTERY" to if(battery >= 0) "$battery%" else "—")
        }
        if(prefs.getBoolean("widget_date",false))
            items.add("DATE" to SimpleDateFormat("EEE, d MMM",Locale.getDefault()).format(Date()))
        if(prefs.getBoolean("widget_alarm",false)) {
            val alarm = context.getSystemService(AlarmManager::class.java).nextAlarmClock
            val value = alarm?.let {
                SimpleDateFormat(if(DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a",
                    Locale.getDefault()).format(Date(it.triggerTime))
            } ?: "—"
            items.add("ALARM" to value)
        }
        return items
    }

    // [BARU] System audio feedback only after authoritative Android unlock.
    // Respect the user's system sounds and silent/vibrate modes.
    private var lastUnlock = -10000L
    // [BARU] Deduplicate callbacks within one cycle, not across quick relocks.
    fun beginLockCycle(){lastUnlock=-10000L;StudioSound.beginLockCycle()}
    fun unlockSound(context: Context) {
        val prefs = DepthStore.prefs(context)
        if(!prefs.getBoolean("unlock_sound",true) || !LockNotificationService.unlocked(context)) return
        val now = SystemClock.elapsedRealtime()
        if(now-lastUnlock < 1200L) return
        lastUnlock=now
        StudioSound.play(context,"unlock")
    }
}
