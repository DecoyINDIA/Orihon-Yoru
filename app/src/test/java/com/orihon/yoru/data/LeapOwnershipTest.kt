package com.orihon.yoru.data

import org.junit.Assert.*
import org.junit.Test

class LeapOwnershipTest {
    @Test fun `ordinary home application cannot forget a leap lock wallpaper`() {
        val leapLock = updateLeapOwnership(emptyMap(), 366, WallpaperTarget.LOCK, 10, 20)
        val changedHome = updateLeapOwnership(leapLock, 42, WallpaperTarget.HOME, 11, 20)
        assertEquals(mapOf("lock" to 20), changedHome)
        assertTrue(leapSurfaceStillOwned(changedHome, "lock", 11, 20))
    }

    @Test fun `both leap surfaces followed by ordinary home retains independent lock expiry`() {
        val both = updateLeapOwnership(emptyMap(), 366, WallpaperTarget.BOTH, 100, 200)
        val home = updateLeapOwnership(both, 1, WallpaperTarget.HOME, 101, 200)
        assertEquals(mapOf("lock" to 200), home)
    }

    @Test fun `replacing home clears leap lock if it continues to inherit the new home`() {
        val inherited = updateLeapOwnership(emptyMap(), 366, WallpaperTarget.HOME, 100, -1)
        assertEquals(mapOf("home" to 100, "lock" to -1, "lock_home" to 100), inherited)
        assertTrue(updateLeapOwnership(inherited, 12, WallpaperTarget.HOME, 101, -1).isEmpty())
    }

    @Test fun `home replacement preserves expiry when Android migrates old home art to lock`() {
        val shared = mapOf("home" to 100, "lock" to -1, "lock_home" to 100)
        val migrated = updateLeapOwnership(shared, 42, WallpaperTarget.HOME, 101, 100)
        assertEquals(mapOf("lock" to 100), migrated)
        assertTrue(leapSurfaceStillOwned(migrated, "lock", 101, 100))
        assertTrue(updateLeapOwnership(migrated, null, WallpaperTarget.LOCK, 101, 102).isEmpty())
    }

    @Test fun `external home change cannot hide an inherited leap image migrated to lock`() {
        val trackedLock = mapOf("lock" to -1, "lock_home" to 100)
        assertTrue(leapSurfaceStillOwned(trackedLock, "lock", 999, 100))
        assertFalse(leapSurfaceStillOwned(trackedLock, "lock", 999, 998))
    }

    @Test fun `replacing only lock preserves a leap home wallpaper`() {
        val both = updateLeapOwnership(emptyMap(), 366, WallpaperTarget.BOTH, 100, 200)
        val lock = updateLeapOwnership(both, 5, WallpaperTarget.LOCK, 100, 201)
        assertEquals(mapOf("home" to 100), lock)
    }

    @Test fun `inherited lock ownership includes the current home identity`() {
        val inherited = mapOf("lock" to -1, "lock_home" to 123)
        assertTrue(leapSurfaceStillOwned(inherited, "lock", 123, -1))
        assertFalse(leapSurfaceStillOwned(inherited, "lock", 124, -1))
        assertFalse(leapSurfaceStillOwned(inherited, "lock", 123, 456))
    }

    @Test fun `external changes are pruned without claiming ownership of new wallpaper`() {
        val before = mapOf("home" to 100, "lock" to 200)
        val changed = updateLeapOwnership(before, 6, WallpaperTarget.LOCK, 999, 201)
        assertTrue(changed.isEmpty())
        assertFalse(leapSurfaceStillOwned(before, "home", 999, 200))
        assertFalse(leapSurfaceStillOwned(emptyMap(), "lock", 999, -1))
    }

    @Test fun `neutral expiry clears only the requested surface`() {
        val both = mapOf("home" to 100, "lock" to 200)
        val clearedHome = updateLeapOwnership(both, null, WallpaperTarget.HOME, 101, 200)
        assertEquals(mapOf("lock" to 200), clearedHome)
        assertTrue(updateLeapOwnership(clearedHome, null, WallpaperTarget.LOCK, 101, 201).isEmpty())
    }

    @Test fun `an unconfirmed inherited lock cannot be claimed over a regular home`() {
        assertTrue(updateLeapOwnership(emptyMap(), 366, WallpaperTarget.LOCK, 10, -1).isEmpty())
        assertFalse(leapSurfaceStillOwned(mapOf("lock" to 2), "other", 1, 2))
    }
}
