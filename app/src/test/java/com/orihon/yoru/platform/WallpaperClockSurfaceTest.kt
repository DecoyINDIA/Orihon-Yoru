package com.orihon.yoru.platform

import android.app.WallpaperManager
import org.junit.Assert.*
import org.junit.Test

/** Pure surface policy; this does not claim behaviour on a physical device. */
class WallpaperClockSurfaceTest {
    @Test fun clockShowsOnHomeAndPreviewOnly() {
        assertTrue(showsWallpaperClock(preview = true, flags = WallpaperManager.FLAG_LOCK) { true })
        assertTrue(showsWallpaperClock(preview = false, flags = WallpaperManager.FLAG_SYSTEM) { true })
        assertFalse(showsWallpaperClock(preview = false, flags = WallpaperManager.FLAG_LOCK) { false })
    }

    @Test fun aSharedEngineHidesTheClockWhileTheKeyguardIsShowing() {
        assertFalse(showsWallpaperClock(preview = false, flags = null) { true })
        assertTrue(showsWallpaperClock(preview = false, flags = null) { false })
        val both = WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
        assertFalse(showsWallpaperClock(preview = false, flags = both) { true })
    }
}
