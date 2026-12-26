package com.lockstudio.depth

/** Small clock text on the part of the picture right behind it, free of Android APIs for JVM tests. */
internal object CaptionInk {
    private const val LEAST = 3f

    /** [colour], unless it is hard to read on a [ground] of that grey level; then a light or dark tone. */
    fun on(colour: Int, ground: Float): Int {
        val level = (ground.coerceIn(0f, 1f) * 255f).toInt()
        val behind = 0xff000000.toInt() or (level shl 16) or (level shl 8) or level
        if (PaletteColours.contrast(colour, behind) >= LEAST) return colour
        return listOf(0xfff1f2f5.toInt(), 0xff24272e.toInt()).maxBy { PaletteColours.contrast(it, behind) }
    }
}
