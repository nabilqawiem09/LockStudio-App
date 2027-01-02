package com.lockstudio.depth

import java.io.ByteArrayInputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** [BARU] */
class StudioWallTest {
    @Test fun `a file from the other app cannot fill the storage`() {
        var n = 0; StudioWall.bounded(ByteArrayInputStream(ByteArray(100_000)), 100_000) { _, k -> n += k }; assertEquals(100_000, n)
        assertThrows(IOException::class.java) { StudioWall.bounded(ByteArrayInputStream(ByteArray(100_001)), 100_000) { _, _ -> } }
    }
}
