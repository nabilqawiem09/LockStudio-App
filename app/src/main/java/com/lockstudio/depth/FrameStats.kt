package com.lockstudio.depth

import android.app.Activity
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.view.FrameMetrics
import android.view.Window

/** [BARU] The last frames of one screen, free of Android APIs for JVM tests. */
internal class FrameWindow(private val room: Int = 360) {
    data class Summary(val frames: Int, val average: Double, val slow95: Double, val worst: Double, val late: Int) {
        val latePercent get() = if (frames == 0) 0.0 else late * 100.0 / frames
    }
    private val times = DoubleArray(room)
    private val late = BooleanArray(room)
    private var next = 0
    private var count = 0
    @Synchronized fun add(ms: Double, budgetMs: Double) {
        if (!ms.isFinite() || ms < 0 || !budgetMs.isFinite() || budgetMs <= 0) return
        times[next] = ms
        late[next] = ms > budgetMs
        next = (next + 1) % room
        count = (count + 1).coerceAtMost(room)
    }
    @Synchronized fun clear() { next = 0; count = 0 }
    @Synchronized fun summary(): Summary? {
        if (count == 0) return null
        val sorted = times.copyOf(count).also { it.sort() }
        return Summary(count, sorted.average(), sorted[((count - 1) * .95).toInt()], sorted.last(), (0 until count).count { late[it] })
    }
}

/** Android's own timing of every frame, from the start of the frame until it was handed to the screen. */
internal object FrameStats {
    /** Frames of the real lock screen since this process started. */
    val lock = FrameWindow()
    private val worker by lazy { Handler(HandlerThread("LockFrameStats").apply { start() }.looper) }

    /** Returns what [stop] needs. */
    fun start(a: Activity, into: FrameWindow): Window.OnFrameMetricsAvailableListener? = runCatching {
        @Suppress("DEPRECATION")
        val hz = (if (Build.VERSION.SDK_INT >= 30) a.display else a.windowManager.defaultDisplay)?.refreshRate?.takeIf { it > 0f } ?: 60f
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            if (metrics.getMetric(FrameMetrics.FIRST_DRAW_FRAME) == 0L) {
                val budget = if (Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE) / 1e6 else 1000.0 / hz
                into.add(metrics.getMetric(FrameMetrics.TOTAL_DURATION) / 1e6, if (budget > 0) budget else 1000.0 / hz)
            }
        }
        a.window.addOnFrameMetricsAvailableListener(listener, worker)
        listener
    }.getOrNull()

    fun stop(a: Activity, listener: Window.OnFrameMetricsAvailableListener?) {
        if (listener != null) runCatching { a.window.removeOnFrameMetricsAvailableListener(listener) }
    }
}

/** Times measured on this phone. They stay on it and are not part of a backup. */
internal object Measured {
    private fun prefs(c: Context) = c.getSharedPreferences("measured", Context.MODE_PRIVATE)
    fun coldStart(c: Context, ms: Long) = prefs(c).edit().putLong("cold_start", ms).putLong("cold_start_at", System.currentTimeMillis()).apply()
    fun decode(c: Context, ms: Long) = prefs(c).edit().putLong("decode", ms).apply()
    fun coldStart(c: Context) = prefs(c).getLong("cold_start", -1L)
    fun coldStartAt(c: Context) = prefs(c).getLong("cold_start_at", 0L)
    fun decode(c: Context) = prefs(c).getLong("decode", -1L)
}
