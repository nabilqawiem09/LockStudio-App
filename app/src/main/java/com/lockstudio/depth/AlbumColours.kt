package com.lockstudio.depth

/** Colours of the playing song's cover for the music surfaces. Text on [fill] is always white. */
internal data class AlbumColours(val fill:Int,val accent:Int,val onAccent:Int,val glow:Int) {
    companion object {
        const val SIZE=24
        /** Strong enough to differ from a wallpaper of the same colour, while the glass still shows a little. */
        const val FILL_ALPHA=.84f
        const val INK=0xffffffff.toInt()
        const val QUIET=0xffe2e4e8.toInt()
        const val TRACK=0x40ffffff

        /** [pixels] is the cover at [SIZE] by [SIZE]. */
        fun of(pixels:IntArray):AlbumColours? {
            val cover=PaletteColours.of(pixels,SIZE)?:return null
            val hue=cover.hue
            val tint=if(cover.tint<=.13f)0f else cover.tint // A black and white cover has no hue of its own.
            // Yellow and green look brighter than blue at the same lightness, so they get a darker fill.
            val fill=(34 downTo 12).map{PaletteColours.hsl(hue,.74f*tint,it/100f)}
                .firstOrNull{PaletteColours.contrast(INK,it)>=8f}?:PaletteColours.hsl(hue,.74f*tint,.12f)
            // As bright as the small text on top of it allows, so the glow may be strong anywhere.
            val glow=(60 downTo 12).map{PaletteColours.hsl(hue,.95f*tint,it/100f)}
                .firstOrNull{PaletteColours.contrast(QUIET,it)>=4.1f}?:fill
            return AlbumColours(fill,PaletteColours.readable(PaletteColours.hsl(hue,.92f*tint,.72f),fill,4f),PaletteColours.hsl(hue,.60f*tint,.10f),glow)
        }
    }
}
