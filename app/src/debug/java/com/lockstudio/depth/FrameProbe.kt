package com.lockstudio.depth

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import java.util.concurrent.atomic.AtomicLong

// Tells scripts/coldstart_test.py how long a new process needs for its first pictures, and what held the main thread.
class FrameProbe : ContentProvider(), Application.ActivityLifecycleCallbacks {
    private val worker = HandlerThread("frame-probe").apply { start() }
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(): Boolean {
        say("process, provider ready")
        (context!!.applicationContext as Application).registerActivityLifecycleCallbacks(this)
        Thread({ watch() }, "main-watch").apply { isDaemon = true }.start()
        return true
    }

    private fun age() = SystemClock.uptimeMillis() - Process.getStartUptimeMillis()
    private fun say(what: String) { Log.i("LockFrames", "${age()} $what") }

    /** Samples the main thread while it does not answer. */
    private fun watch() {
        val answered = AtomicLong(SystemClock.uptimeMillis())
        val thread = Looper.getMainLooper().thread
        val seen = LinkedHashMap<String, Int>()
        var asked = 0L
        while (age() < 30_000) {
            val now = SystemClock.uptimeMillis()
            if (answered.get() >= asked) {
                val stall = answered.get() - asked
                if (seen.isNotEmpty() && stall > 200) say("main held $stall ms: " + seen.entries.sortedByDescending { it.value }.take(6).joinToString(" | ") { "${it.value}x ${it.key}" })
                seen.clear()
                asked = now
                main.postAtFrontOfQueue { answered.set(SystemClock.uptimeMillis()) }
            } else {
                val stack = thread.stackTrace
                val own = stack.filter { it.className.startsWith("com.lockstudio") }.take(3).joinToString("<") { it.className.substringAfterLast('.') + "." + it.methodName + ":" + it.lineNumber }
                val top = stack.firstOrNull()?.let { it.className.substringAfterLast('.') + "." + it.methodName } ?: "?"
                seen.merge("$top [$own]", 1, Int::plus)
            }
            SystemClock.sleep(20)
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        say("created " + activity.javaClass.simpleName)
        var count = 0
        activity.window.addOnFrameMetricsAvailableListener(object : Window.OnFrameMetricsAvailableListener {
            override fun onFrameMetricsAvailable(window: Window, m: FrameMetrics, dropped: Int) {
                count++
                fun ms(id: Int) = m.getMetric(id) / 1_000_000
                val total = ms(FrameMetrics.TOTAL_DURATION)
                if (count <= 12 || total > 150) say("frame $count total $total wait ${ms(FrameMetrics.UNKNOWN_DELAY_DURATION)} layout ${ms(FrameMetrics.LAYOUT_MEASURE_DURATION)} " +
                    "draw ${ms(FrameMetrics.DRAW_DURATION)} sync ${ms(FrameMetrics.SYNC_DURATION)} commands ${ms(FrameMetrics.COMMAND_ISSUE_DURATION)} swap ${ms(FrameMetrics.SWAP_BUFFERS_DURATION)}")
            }
        }, Handler(worker.looper))
    }
    override fun onActivityStarted(activity: Activity) {}
    override fun onActivityResumed(activity: Activity) = say("resumed " + activity.javaClass.simpleName)
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivityStopped(activity: Activity) = say("stopped " + activity.javaClass.simpleName)
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) = say("destroyed " + activity.javaClass.simpleName)

    override fun query(uri: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, a: String?, b: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, a: String?, b: Array<String>?) = 0
}
