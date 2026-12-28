package com.lockstudio.depth

import org.junit.Assert.*
import org.junit.Test

class PhotoQualityTest {
    private fun enlarge(width: Int, height: Int, outWidth: Int, outHeight: Int, pixel: (Int, Int) -> Int): Array<IntArray> {
        val out = Array(outHeight) { IntArray(outWidth) }
        PhotoEnlarger.enlarge(width, height, outWidth, outHeight,
            { y, row -> for (x in 0 until width) row[x] = pixel(x, y) }, { y, row -> row.copyInto(out[y]) })
        return out
    }
    private fun grey(v: Int) = (255 shl 24) or (v shl 16) or (v shl 8) or v

    @Test fun theLongSideReachesTheLevel() {
        assertEquals(2880 to 3840, PhotoQuality.target(900, 1200, PhotoQuality.Level.UHD.edge))
        assertEquals(1920 to 1080, PhotoQuality.target(4000, 2250, PhotoQuality.Level.FHD.edge))
        assertEquals(1 to 2560, PhotoQuality.target(1, 9000, PhotoQuality.Level.QHD.edge))
    }
    @Test fun theDefaultFollowsTheScreen() {
        assertEquals(PhotoQuality.Level.FHD, PhotoQuality.recommended(1600))
        assertEquals(PhotoQuality.Level.QHD, PhotoQuality.recommended(2340))
        assertEquals(PhotoQuality.Level.UHD, PhotoQuality.recommended(3120))
    }
    @Test fun flatColourStaysExactlyTheSame() {
        val colour = (255 shl 24) or (12 shl 16) or (200 shl 8) or 97
        assertTrue(enlarge(5, 7, 23, 31) { _, _ -> colour }.all { row -> row.all { it == colour } })
    }
    @Test fun anEdgeStaysInPlaceWithoutABrightOutline() {
        val row = enlarge(20, 20, 80, 80) { x, _ -> grey(if (x < 10) 60 else 180) }[40].map { it and 255 }
        assertTrue(row[36] < 100 && row[43] > 140)
        assertTrue("${row.min()}..${row.max()}", row.min() >= 40 && row.max() <= 200)
    }
    @Test fun rowsAndColumnsKeepTheirOrder() {
        val out = enlarge(16, 16, 40, 40) { x, y -> (255 shl 24) or (x * 15 shl 16) or (y * 15 shl 8) }
        for (y in 1 until 40) for (x in 1 until 40) {
            assertTrue((out[y][x] shr 16 and 255) >= (out[y][x - 1] shr 16 and 255))
            assertTrue((out[y][x] shr 8 and 255) >= (out[y - 1][x] shr 8 and 255))
        }
    }
    @Test fun onlyUntouchedPartsOfAPortraitTakeTheLargePicture() {
        assertEquals(255, PhotoQuality.unchanged(grey(100), grey(101)))
        assertEquals(0, PhotoQuality.unchanged(grey(100), grey(120)))
        val lone = IntArray(25).also { it[12] = 255 }
        assertTrue(PhotoQuality.lowestAround(lone, 5, 5).all { it == 0 })
        assertEquals(255, PhotoQuality.lowestAround(IntArray(25) { 255 }, 5, 5)[12])
    }
    @Test fun backupsCarryTheLargePicture() {
        val id = "00000000-0000-4000-8000-000000000001"
        for (name in listOf("active/photo.jpg", "active/sharp.jpg", "active/lit.jpg", "wallpaper_profiles/$id/photo.jpg")) assertTrue(BackupFormat.file(name))
        for (name in listOf("active/photo.png", "active/background.jpg", "photo.jpg")) assertFalse(BackupFormat.file(name))
    }
}
