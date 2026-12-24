package com.lockstudio.depth

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display

/**
 * Where the phone's own under-display sensor sits, as a fraction of the full screen height. Sensors are
 * centred across the screen. Android has no public API for this, so the maker's published framework
 * value is used when there is one, and a known sensor height when there is not.
 */
internal object FingerprintLocation {
    // Pixel 8 Pro stock firmware centres the sensor at (672, 2261) on its 1344 x 2992 panel, 38 mm above
    // the bottom edge. Other Pixels publish no value to apps; the one we have a reading for (9a, about
    // 73.5%) is close to that height too.
    const val PIXEL = 2261f / 2992f
    const val OTHER = .80f

    @Volatile private var cached: Float? = null

    fun y(context: Context): Float = cached ?: read(context).also { cached = it }

    /** [props] is Android's own x, y, radius in pixels of the native [width] x [height] panel. */
    fun resolve(props: IntArray?, width: Int, height: Int, pixel: Boolean): Float {
        if (props != null && props.size == 3 && width > 0 && height > 0 && props[2] > 0) {
            val x = props[0].toFloat() / width
            val y = props[1].toFloat() / height
            if (x in .4f..(.6f) && y in .65f..(.92f)) return y
        }
        return if (pixel) PIXEL else OTHER
    }

    private fun read(context: Context): Float {
        val mode = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?.supportedModes?.maxByOrNull { it.physicalHeight }
        val props = try {
            val id = context.resources.getIdentifier("config_udfps_sensor_props", "array", "android")
            if (id == 0) null else context.resources.getIntArray(id)
        } catch (_: RuntimeException) { null }
        return resolve(props, mode?.physicalWidth ?: 0, mode?.physicalHeight ?: 0,
            Build.MANUFACTURER.equals("Google", ignoreCase = true))
    }
}
