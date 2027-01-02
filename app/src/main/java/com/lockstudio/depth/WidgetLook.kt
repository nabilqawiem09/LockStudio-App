package com.lockstudio.depth

import android.content.Context

/** How every widget on the lock screen is drawn. CLASSIC is the earlier look, with symbols and text. */
internal enum class WidgetLook(val id: String) {
    CLASSIC("classic"), ART("art"), COLOUR("colour"), LINE("line");

    companion object {
        const val KEY = "widget_look"
        fun parse(value: String?) = entries.firstOrNull { it.id == value } ?: CLASSIC
        fun chosen(c: Context) = parse(DepthStore.prefs(c).getString(KEY, null))
        /** "All widgets transparent" leaves the drawings without their cards. */
        fun current(c: Context) = WidgetArtPolicy.shown(chosen(c), DepthStore.prefs(c).getBoolean("widgets_transparent", false))
    }
}

/** Sizes and readings of the drawn widgets, free of Android APIs for JVM tests. */
internal object WidgetArtPolicy {
    /** A tile is drawn on a grid of 76 units; a wide one is two tiles and the gap between them. */
    const val UNIT = 76f
    const val WIDE = 158f
    const val ROW_DP = 76f
    const val CLASSIC_ROW_DP = 60f
    /** Below this the smallest words of a drawing are too small, so the tile shows plain text instead. */
    const val LEAST_ROW_DP = 62f
    private val wide = setOf("weather", "forecast", "calendar", "focus", "reminder", "prayer", "health", "device", "photo",
        "signature", "glass_rect", "glass_inline", "music")

    fun shown(chosen: WidgetLook, transparent: Boolean) =
        if (transparent && chosen != WidgetLook.CLASSIC) WidgetLook.LINE else chosen
    fun wide(id: String) = id in wide
    fun rowDp(look: WidgetLook) = if (look == WidgetLook.CLASSIC) CLASSIC_ROW_DP else ROW_DP
    fun drawable(heightDp: Float) = heightDp.isFinite() && heightDp >= LEAST_ROW_DP

    /** The first number of a reading such as "12 km/h" or "7,2". */
    fun number(text: String): Float? =
        Regex("-?\\d+(?:[.,]\\d+)?").find(text)?.value?.replace(',', '.')?.toFloatOrNull()

    /** Two temperatures such as "24°–33°" or "-4°–2°". */
    fun range(text: String): Pair<Int, Int>? {
        val n = Regex("-?\\d+").findAll(text.replace('–', ' ')).map { it.value.toInt() }.toList()
        return if (n.size == 2 && n[0] <= n[1]) n[0] to n[1] else null
    }
    /** Where [now] lies between [low] and [high], 0 to 1. */
    fun between(now: Int, low: Int, high: Int) =
        if (high <= low) .5f else ((now - low).toFloat() / (high - low)).coerceIn(0f, 1f)

    /** The WHO bands of the UV index, 0 to 4. */
    fun uvBand(value: Float) = when { value < 3f -> 0; value < 6f -> 1; value < 8f -> 2; value < 11f -> 3; else -> 4 }
    fun uvWord(value: Float, ms: Boolean) =
        (if (ms) listOf("Rendah", "Sederhana", "Tinggi", "Sangat tinggi", "Ekstrem") else listOf("Low", "Moderate", "High", "Very high", "Extreme"))[uvBand(value)]

    /** The bands of the US AQI, 0 to 5. */
    fun aqiBand(value: Int) = when { value <= 50 -> 0; value <= 100 -> 1; value <= 150 -> 2; value <= 200 -> 3; value <= 300 -> 4; else -> 5 }
    fun aqiWord(value: Int, ms: Boolean) =
        (if (ms) listOf("Baik", "Sederhana", "Kurang sihat", "Tidak sihat", "Sangat tak sihat", "Bahaya")
        else listOf("Good", "Moderate", "Sensitive", "Unhealthy", "Very unhealthy", "Hazardous"))[aqiBand(value)]

    /** The part of an hour that is left, for the marks around a countdown. */
    fun hourPart(leftMs: Long) = if (leftMs <= 0L) 0f else if (leftMs >= 3_600_000L) 1f else leftMs / 3_600_000f

    /** The clock time and what follows it, "1:19" and "PM". */
    fun time(text: String): Pair<String, String> {
        val at = text.indexOfFirst { it.isWhitespace() }
        return if (at <= 0) text to "" else text.take(at) to text.substring(at).trim()
    }
}
