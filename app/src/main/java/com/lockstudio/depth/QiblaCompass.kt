package com.lockstudio.depth

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** [BARU] Where the top of the phone points, read only while the qibla widget is on the screen. */
internal class QiblaCompass(private val c: Context, private val moved: () -> Unit) : SensorEventListener {
    private val manager = c.getSystemService(SensorManager::class.java)
    private var active = false
    private var drawnAt = 0L
    private var drawn = 0f
    /** Degrees from north, or null before the first reading. */
    var heading: Float? = null
        private set
    var reliable = true
        private set

    fun update(wanted: Boolean) {
        if (!wanted) { stop(); return }
        if (active) return
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: return
        active = manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_UI)
    }
    fun stop() {
        if (active) manager.unregisterListener(this)
        active = false
        heading = null
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { reliable = accuracy >= SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM }

    private val rotation = FloatArray(9)
    private val turned = FloatArray(9)
    private val angles = FloatArray(3)
    override fun onSensorChanged(event: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rotation, event.values)
        // A phone held upright points with its back, a phone lying flat with its top edge.
        val flat = abs(rotation[8]) > .6f
        if (!flat) SensorManager.remapCoordinateSystem(rotation, SensorManager.AXIS_X, SensorManager.AXIS_Z, turned)
        SensorManager.getOrientation(if (flat) rotation else turned, angles)
        val now = (Math.toDegrees(angles[0].toDouble()).toFloat() + 360f) % 360f
        heading = heading?.let { QiblaPolicy.smooth(it, now) } ?: now
        val time = SystemClock.uptimeMillis()
        if (time - drawnAt >= 60L && abs(QiblaPolicy.turn(drawn, heading ?: now)) > 1f) { drawnAt = time; drawn = heading ?: now; moved() }
    }

    companion object {
        fun available(c: Context) = c.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) != null

        /** A dial with a north mark and an arrow to the qibla. Without a compass the dial has north at the top. */
        fun draw(canvas: Canvas, cx: Float, cy: Float, radius: Float, bearing: Float, heading: Float?, ink: Int, accent: Int, paint: Paint) {
            val north = Math.toRadians(-(heading ?: 0f).toDouble())
            val angle = Math.toRadians((bearing - (heading ?: 0f)).toDouble())
            paint.reset()
            paint.isAntiAlias = true
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = radius * .07f
            paint.color = ink and 0xffffff or (0x66 shl 24)
            canvas.drawCircle(cx, cy, radius, paint)
            paint.style = Paint.Style.FILL
            paint.color = ink
            canvas.drawCircle(cx + sin(north).toFloat() * radius, cy - cos(north).toFloat() * radius, radius * .1f, paint)
            val aligned = heading != null && abs(QiblaPolicy.turn(heading, bearing)) < 4f
            paint.color = if (aligned) 0xff58dba4.toInt() else accent
            canvas.save()
            canvas.rotate(Math.toDegrees(angle).toFloat(), cx, cy)
            canvas.drawPath(Path().apply {
                moveTo(cx, cy - radius * .78f); lineTo(cx + radius * .36f, cy + radius * .5f)
                lineTo(cx, cy + radius * .24f); lineTo(cx - radius * .36f, cy + radius * .5f); close()
            }, paint)
            canvas.restore()
        }
    }
}

internal object QiblaPolicy {
    /** The shortest turn from one direction to another, -180 to 180. */
    fun turn(from: Float, to: Float): Float = ((to - from) % 360f + 540f) % 360f - 180f
    fun smooth(from: Float, to: Float) = (from + turn(from, to) * .25f + 360f) % 360f
}
