package com.orihon.yoru.data

import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperOwnershipTest {
    @Test fun `manual home choice retains owned lock when Android preserves the previous home there`() {
        val previous = mapOf("home" to 100, "lock" to -1)
        assertEquals(mapOf("home" to 200, "lock" to 100),
            updateWallpaperOwnership(previous, WallpaperTarget.HOME, 200, 100))
    }

    @Test fun `a home change cannot claim an unrelated external lock wallpaper`() {
        val previous = mapOf("home" to 100, "lock" to -1)
        assertEquals(mapOf("home" to 200, "lock" to -1),
            updateWallpaperOwnership(previous, WallpaperTarget.HOME, 200, 999))
        assertEquals(mapOf("home" to 200),
            updateWallpaperOwnership(mapOf("home" to 100), WallpaperTarget.HOME, 200, 100))
    }

    @Test fun `an inherited lock remaining shared follows the newly applied home`() {
        assertEquals(mapOf("home" to 200, "lock" to -1),
            updateWallpaperOwnership(mapOf("home" to 100, "lock" to -1), WallpaperTarget.HOME, 200, -1))
    }

    @Test fun `lock only changes retain separately owned home history`() {
        assertEquals(mapOf("home" to 100, "lock" to 201),
            updateWallpaperOwnership(mapOf("home" to 100, "lock" to 200), WallpaperTarget.LOCK, 100, 201))
    }

    @Test fun `a zero lock record cannot claim a new independent lock by matching old home`() {
        assertEquals(mapOf("home" to 200, "lock" to 0),
            updateWallpaperOwnership(mapOf("home" to 100, "lock" to 0), WallpaperTarget.HOME, 200, 100))
        assertEquals(mapOf("home" to 200, "lock" to 0),
            updateWallpaperOwnership(emptyMap(), WallpaperTarget.BOTH, 200, 0))
    }
}
