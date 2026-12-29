package com.lockstudio.depth

import android.content.SharedPreferences

/** [BARU] How much the lock screen may spend on effects. */
internal enum class PerformanceProfile(val id: String, private val ms: String, private val en: String, private val msAbout: String, private val enAbout: String) {
    QUALITY("quality", "Kualiti maksimum", "Maximum quality", "Semua kesan hidup. Berehat hanya bila Android kata telefon terlalu panas.", "All effects on. They rest only when Android reports severe heat."),
    BALANCED("balanced", "Seimbang", "Balanced", "Semua kesan, dengan animasi pilihan pada kira-kira 30 bingkai sesaat.", "All effects, with optional animations at about 30 frames a second."),
    SAVER("saver", "Jimat bateri", "Battery saver", "Kesan berat dan animasi pilihan sentiasa berehat.", "Heavy effects and optional animations always rest."),
    ADAPTIVE("adaptive", "Adaptif", "Adaptive", "Ikut keadaan: ringan bila penjimat bateri hidup, telefon panas atau lukisan terlalu perlahan.", "Follows the phone: lighter with the battery saver, with heat or when drawing is slow.");

    fun label(malay: Boolean) = if (malay) ms else en
    fun about(malay: Boolean) = if (malay) msAbout else enAbout

    /** Whether heavy effects rest. [thermal] is Android's thermal status, 2 is moderate and 3 severe. */
    fun rests(powerSave: Boolean, thermal: Int) = when (this) {
        QUALITY -> thermal >= 3
        SAVER -> true
        BALANCED, ADAPTIVE -> powerSave || thermal >= 2
    }
    /** Extra wait between the frames of optional animations. */
    fun pause(slow: Boolean) = when (this) {
        QUALITY -> 0L
        BALANCED, SAVER -> 33L
        ADAPTIVE -> if (slow) 33L else 0L
    }

    companion object {
        const val KEY = "performance_profile"
        /** The switch of versions before V17, kept in step so that an older backup still means the same. */
        const val OLD = "adaptive_performance"
        fun parse(id: String?, old: Boolean) = entries.firstOrNull { it.id == id } ?: if (old) ADAPTIVE else QUALITY
        fun current(p: SharedPreferences) = parse(p.getString(KEY, null), p.getBoolean(OLD, true))
        fun save(p: SharedPreferences, profile: PerformanceProfile) = p.edit().putString(KEY, profile.id).putBoolean(OLD, profile != QUALITY).apply()
    }
}
