package com.lockstudio.depth

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context

/** Whether an app is still open above the lock screen. Free of Android APIs for JVM tests. */
internal object FrontAppPolicy {
    enum class Kind { OPENED, LEFT }
    data class Event(val at: Long, val screen: String, val app: String, val kind: Kind)
    data class State(val open: Boolean, val leftAt: Long, val ownAt: Long)

    /** Moving between two screens of one app leaves a short gap in which neither is open. */
    const val SETTLE_MS = 900L
    const val CALL_SCREEN_MS = 2000L

    fun state(events: List<Event>, own: String, home: String?): State {
        val open = mutableSetOf<String>()
        var leftAt = 0L
        var ownAt = 0L
        for (event in events) when {
            event.app == home -> Unit // The home screen waits behind Android's lock screen.
            event.app == own -> if (event.kind == Kind.OPENED) ownAt = event.at
            event.kind == Kind.OPENED -> open.add(event.screen)
            open.remove(event.screen) -> leftAt = event.at
        }
        return State(open.isNotEmpty(), leftAt, ownAt)
    }

    /** An app was opened above LockStudio and then left, so Android's own lock screen is showing. */
    fun left(state: State, now: Long) = !state.open && state.leftAt > state.ownAt && now - state.leftAt >= SETTLE_MS

    /** A call goes on, but its screen is not open. After a wake or an answer that screen gets time to come up. */
    fun callScreenGone(state: State, now: Long, awakeForMs: Long, answeredForMs: Long) =
        !state.open && now - state.leftAt >= SETTLE_MS && awakeForMs >= CALL_SCREEN_MS && answeredForMs >= CALL_SCREEN_MS
}

/** Reads Android's usage access, which is optional. Only the time and name of opened screens, never kept. */
internal object FrontApp {
    private const val LONGEST_MS = 12 * 60 * 60_000L

    /** Null without usage access, or when the lock began too long ago to know. sinceMs: how long ago this lock began. */
    fun state(c: Context, sinceMs: Long, home: String?): FrontAppPolicy.State? {
        if (sinceMs !in 0L..LONGEST_MS || !BankShield.hasUsageAccess(c)) return null
        return runCatching {
            val now = System.currentTimeMillis()
            val found = c.getSystemService(UsageStatsManager::class.java)
                .queryEvents(now - sinceMs, now)
            val event = UsageEvents.Event()
            val list = mutableListOf<FrontAppPolicy.Event>()
            while (found.hasNextEvent()) {
                found.getNextEvent(event)
                val kind = when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> FrontAppPolicy.Kind.OPENED
                    UsageEvents.Event.ACTIVITY_PAUSED, UsageEvents.Event.ACTIVITY_STOPPED -> FrontAppPolicy.Kind.LEFT
                    else -> continue
                }
                list += FrontAppPolicy.Event(event.timeStamp, "${event.packageName}/${event.className}", event.packageName, kind)
            }
            FrontAppPolicy.state(list, c.packageName, home)
        }.getOrNull()
    }
}
