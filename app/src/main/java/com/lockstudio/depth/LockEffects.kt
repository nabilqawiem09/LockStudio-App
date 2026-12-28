package com.lockstudio.depth

import android.content.Context

/** The optional lock screen looks. Each has its own switch and starts off. */
internal object LockEffects {
    const val FOLD = "effect_fold_notifications"
    const val PALETTE = "effect_wallpaper_colours"
    const val CHARGE = "effect_charge_glow"
    const val WEATHER = "effect_live_weather"
    const val WAKE = "effect_wake_sequence"
    const val ALIVE = "effect_alive_unlock"
    val keys = listOf(FOLD, PALETTE, CHARGE, WEATHER, WAKE, ALIVE)

    fun on(context: Context, key: String) = !SafeMode.reduced && DepthStore.prefs(context).getBoolean(key, false)
}

/** Timing of the staggered wake animation, free of Android APIs for JVM tests. */
internal object WakeSequence {
    enum class Stage(val delay: Long) { CLOCK(0L), WIDGETS(130L), CARDS(240L), SHORTCUTS(350L) }

    private const val DURATION = 420L
    val total = Stage.entries.maxOf { it.delay } + DURATION

    /** 0 while hidden, 1 at rest. */
    fun progress(stage: Stage, elapsed: Long): Float =
        if (elapsed < 0L) 1f else ScreenMotionPolicy.progress((elapsed - stage.delay).coerceAtLeast(0L), DURATION)

    fun running(elapsed: Long) = elapsed in 0L until total
}
