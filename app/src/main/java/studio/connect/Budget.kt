package studio.connect

/** [BARU] The phone as the guards see it. */
data class Strain(
    /** Android's thermal status, 0 to 6; 2 is moderate and 3 severe. */ val thermal: Int = 0, val saver: Boolean = false, val charge: Int = 100, val plugged: Boolean = false,
    /** Android says memory is short. */ val tight: Boolean = false, /** The phone has little memory by design. */ val small: Boolean = false, /** The user turned animations off. */ val still: Boolean = false,
)

/** What shared effects may cost right now. Settings are never changed for it, and everything comes back when the phone recovers. */
data class Budget(val moves: Boolean, val blurs: Boolean, val pictures: Boolean, val fps: Int, val why: Why) {
    enum class Why { NONE, LEVEL, STILL, SAVER, BATTERY, WARM, HOT, MEMORY }

    /** A motion that fits: without blur where that is too dear, shorter where frames are few, or none. */
    fun fit(m: Motion): Motion = if (!moves) m.copy(on = false) else m.copy(blur = if (blurs) m.blur else 0f, time = if (fps <= 30) minOf(m.time, 400) else m.time)

    companion object {
        fun of(d: Shared, s: Strain): Budget {
            val level = d.level; val custom = level == Level.CUSTOM
            val rest = if (custom) d.restAt else if (level == Level.CINEMATIC) 10 else 20
            val top = when (level) { Level.ECO -> 30; Level.BALANCED -> 60; Level.CINEMATIC -> 120; Level.CUSTOM -> d.fps }
            fun none(why: Why, pictures: Boolean) = Budget(false, false, pictures, 30, why)
            return when {
                level == Level.ECO -> none(Why.LEVEL, false)
                s.thermal >= 3 -> none(Why.HOT, false)
                s.tight -> none(Why.MEMORY, false)
                s.still -> none(Why.STILL, true)
                s.saver -> none(Why.SAVER, true)
                !s.plugged && s.charge <= rest -> none(Why.BATTERY, true)
                s.thermal == 2 || s.thermal == 1 && custom && d.cool -> Budget(true, false, true, 30, Why.WARM)
                s.small -> Budget(true, false, true, minOf(top, 60), Why.MEMORY)
                else -> Budget(true, true, true, top, Why.NONE)
            }
        }
    }
}

/** After a few failures in a row the other app is left in peace for a while, longer each time. No timer runs meanwhile: the next time something happens after the pause, it is tried again. */
class Breaker(private val pauses: List<Long> = listOf(30_000, 300_000, 1_800_000)) {
    var failures = 0; private set
    private var until = 0L
    @Synchronized fun may(now: Long) = now >= until
    @Synchronized fun good() { failures = 0; until = 0 }
    @Synchronized fun bad(now: Long) { failures++; if (failures >= TRIES) until = now + pauses[minOf(failures - TRIES, pauses.lastIndex)] }
    companion object { const val TRIES = 3 }
}

/** At most [most] calls in [span] milliseconds from the other app, so that a fault there cannot keep this one busy. */
class Gate(private val most: Int = 60, private val span: Long = 10_000) {
    private val times = ArrayDeque<Long>()
    @Synchronized fun pass(now: Long): Boolean {
        while (times.isNotEmpty() && now - times.first() !in 0 until span) times.removeFirst()
        return (times.size < most).also { if (it) times.addLast(now) }
    }
}
