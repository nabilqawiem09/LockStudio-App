package com.lockstudio.depth

import org.json.JSONArray
import org.json.JSONObject

// [BARU] A focus mode that turns itself on. All its conditions must hold at the same time.
internal data class Routine(
    val id: String,
    val name: String,
    /** The focus mode to turn on; empty is the normal look. */
    val mode: String = "",
    val enabled: Boolean = true,
    /** Bit 0 is Monday. */
    val days: Int = 127,
    /** Minutes after midnight, or -1 for the whole day. An end before the start is on the next day. */
    val from: Int = -1,
    val to: Int = -1,
    val charging: Int = ANY,
    val batteryBelow: Int = 0,
    val saver: Boolean = false,
    val dnd: Boolean = false,
    val headphones: Boolean = false,
    /** Address of a paired device, or empty. */
    val bluetooth: String = "",
    val bluetoothName: String = "",
    /** 0 keeps the notification setting, 1 shows important ones only, 2 shows none. */
    val notices: Int = 0,
) {
    val timed get() = from in 0..1439 && to in 0..1439
    /** Without any condition it would simply always be on. */
    val conditional get() = timed || days and 127 != 127 || charging != ANY || batteryBelow > 0 || saver || dnd || headphones || bluetooth.isNotEmpty()

    companion object {
        const val ANY = 0
        const val CHARGING = 1
        const val ON_BATTERY = 2
    }
}

/** What the phone is doing now. */
internal data class RoutineContext(
    val day: Int = 0,
    val minute: Int = 0,
    val charging: Boolean = false,
    val battery: Int = 100,
    val saver: Boolean = false,
    val dnd: Boolean = false,
    val headphones: Boolean = false,
    val bluetooth: Set<String> = emptySet(),
)

/** What the routines have done so far. */
internal data class RoutineState(
    val routine: String = "",
    /** The mode to go back to. */
    val before: String = "",
    /** The mode the routine turned on. */
    val applied: String = "",
    /** A routine the user has overruled by changing the mode by hand. It stays quiet until its conditions end. */
    val overruled: String = "",
)

/** [switchTo] is null when the mode stays as it is. */
internal data class RoutineDecision(val state: RoutineState, val switchTo: String? = null)

internal object RoutinePolicy {
    const val LIMIT = 12
    private const val WEEK = 7 * 1440

    fun decode(raw: String?): List<Routine> = runCatching {
        val items = JSONArray(raw ?: "[]")
        (0 until items.length()).mapNotNull { i ->
            val o = items.optJSONObject(i) ?: return@mapNotNull null
            Routine(o.optString("id"), FocusModePolicy.name(o.optString("name")),
                o.optString("mode").takeIf { it.isEmpty() || FocusModePolicy.validId(it) } ?: return@mapNotNull null,
                o.optBoolean("on", true), o.optInt("days", 127) and 127,
                o.optInt("from", -1).takeIf { it in 0..1439 } ?: -1, o.optInt("to", -1).takeIf { it in 0..1439 } ?: -1,
                o.optInt("charging").coerceIn(0, 2), o.optInt("battery").coerceIn(0, 100),
                o.optBoolean("saver"), o.optBoolean("dnd"), o.optBoolean("headphones"),
                o.optString("bt").take(40), o.optString("btName").take(60), o.optInt("notices").coerceIn(0, 2))
                .takeIf { FocusModePolicy.validId(it.id) && it.name.isNotEmpty() }
        }.distinctBy { it.id }.take(LIMIT)
    }.getOrDefault(emptyList())

    fun encode(routines: List<Routine>): String = JSONArray().apply {
        for (r in routines) put(JSONObject().put("id", r.id).put("name", r.name).put("mode", r.mode).put("on", r.enabled)
            .put("days", r.days).put("from", r.from).put("to", r.to).put("charging", r.charging).put("battery", r.batteryBelow)
            .put("saver", r.saver).put("dnd", r.dnd).put("headphones", r.headphones)
            .put("bt", r.bluetooth).put("btName", r.bluetoothName).put("notices", r.notices))
    }.toString()

    /** Whether the days and hours fit. After midnight a night still belongs to the day it began. */
    fun inTime(r: Routine, day: Int, minute: Int): Boolean {
        fun on(d: Int) = r.days shr ((d + 7) % 7) and 1 == 1
        if (!r.timed || r.from == r.to) return on(day)
        return if (r.from < r.to) on(day) && minute >= r.from && minute < r.to
        else on(day) && minute >= r.from || on(day - 1) && minute < r.to
    }

    /** [running]: a battery limit is left only 3 % above it, so that a level on the edge does not flicker. */
    fun matches(r: Routine, now: RoutineContext, running: Boolean = false): Boolean =
        r.enabled && r.conditional && inTime(r, now.day, now.minute) &&
            (r.charging == Routine.ANY || (r.charging == Routine.CHARGING) == now.charging) &&
            (r.batteryBelow <= 0 || now.battery <= r.batteryBelow + if (running) 3 else 0) &&
            (!r.saver || now.saver) && (!r.dnd || now.dnd) && (!r.headphones || now.headphones) &&
            (r.bluetooth.isEmpty() || r.bluetooth in now.bluetooth)

    /** The first in the list wins. A routine whose mode was deleted is skipped. */
    fun winner(routines: List<Routine>, now: RoutineContext, modes: Set<String>, running: String): Routine? =
        routines.firstOrNull { (it.mode.isEmpty() || it.mode in modes) && matches(it, now, it.id == running) }

    /** [current] is the id of the mode that is on, empty for the normal look. */
    fun decide(winner: Routine?, state: RoutineState, current: String, modes: Set<String>): RoutineDecision {
        // Someone changed the mode since the routine did: their choice stays.
        val byHand = state.routine.isNotEmpty() && state.applied != current
        val held = if (byHand) RoutineState(overruled = state.routine) else state
        if (winner == null) {
            if (held.routine.isEmpty()) return RoutineDecision(RoutineState())
            val back = held.before.takeIf { it.isEmpty() || it in modes } ?: ""
            return RoutineDecision(RoutineState(), back.takeIf { it != current })
        }
        if (winner.id == held.overruled) return RoutineDecision(held)
        if (winner.id == held.routine && winner.mode == held.applied) return RoutineDecision(held)
        val before = if (held.routine.isEmpty()) current else held.before
        return RoutineDecision(RoutineState(winner.id, before, winner.mode), winner.mode.takeIf { it != current })
    }

    /** Minutes until the days and hours of any routine begin or end, or null when they never do. */
    fun nextChange(routines: List<Routine>, day: Int, minute: Int): Int? {
        val timed = routines.filter { it.enabled && (it.timed || it.days != 127) }
        if (timed.isEmpty()) return null
        val now = timed.map { inTime(it, day, minute) }
        for (ahead in 1..WEEK) {
            val at = day * 1440 + minute + ahead
            val d = at / 1440 % 7
            val m = at % 1440
            if (timed.indices.any { inTime(timed[it], d, m) != now[it] }) return ahead
        }
        return null
    }

    /** Whether both can apply at once while they ask for different looks. */
    fun conflict(a: Routine, b: Routine): Boolean {
        if (!a.enabled || !b.enabled || a.mode == b.mode && a.notices == b.notices) return false
        if (a.charging != Routine.ANY && b.charging != Routine.ANY && a.charging != b.charging) return false
        return (0 until WEEK).any { inTime(a, it / 1440, it % 1440) && inTime(b, it / 1440, it % 1440) }
    }
}
