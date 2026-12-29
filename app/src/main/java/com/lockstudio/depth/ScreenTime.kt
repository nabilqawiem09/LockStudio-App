package com.lockstudio.depth

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock
import java.util.Calendar

/** [BARU] How long the screen was on today, from Android's own usage history. */
internal object ScreenTime {
    @Volatile private var minutes = -1
    @Volatile private var day = -1
    @Volatile private var busy = false
    private var readAt = -1L

    fun today(c: Context): Int? {
        if (!BankShield.hasUsageAccess(c)) return null
        val now = SystemClock.elapsedRealtime()
        if (!busy && NowBarPolicy.shouldRefresh(readAt, now, 60_000L)) {
            busy = true
            readAt = now
            val app = c.applicationContext
            Thread { try { read(app) } catch (_: Exception) {} finally { busy = false } }.start()
        }
        return minutes.takeIf { it >= 0 && day == Calendar.getInstance().get(Calendar.DAY_OF_YEAR) }
    }

    private fun read(c: Context) {
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        val now = System.currentTimeMillis()
        val events = c.getSystemService(UsageStatsManager::class.java).queryEvents(start.timeInMillis, now) ?: return
        val event = UsageEvents.Event()
        val changes = mutableListOf<Pair<Long, Boolean>>()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            when (event.eventType) {
                UsageEvents.Event.SCREEN_INTERACTIVE -> changes += event.timeStamp to true
                UsageEvents.Event.SCREEN_NON_INTERACTIVE -> changes += event.timeStamp to false
            }
        }
        minutes = (ScreenTimePolicy.total(changes, start.timeInMillis, now) / 60_000L).toInt()
        day = start.get(Calendar.DAY_OF_YEAR)
    }
}

internal object ScreenTimePolicy {
    /** A first "off" means the screen was already on at midnight; a last "on" lasts until now. */
    fun total(changes: List<Pair<Long, Boolean>>, start: Long, now: Long): Long {
        var since = if (changes.firstOrNull()?.second == false) start else -1L
        var sum = 0L
        for ((at, on) in changes) {
            if (on) { if (since < 0L) since = at } else if (since >= 0L) { sum += (at - since).coerceAtLeast(0L); since = -1L }
        }
        return sum + if (since >= 0L) (now - since).coerceAtLeast(0L) else 0L
    }
    fun text(minutes: Int, ms: Boolean) = if (minutes < 60) "${minutes}m" else "${minutes / 60}${if (ms) "j" else "h"} ${minutes % 60}m"
}
