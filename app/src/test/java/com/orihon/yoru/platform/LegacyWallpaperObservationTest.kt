package com.orihon.yoru.platform

import android.app.Application
import android.app.WallpaperManager
import android.graphics.Bitmap
import com.orihon.yoru.data.RotationPauseReason
import com.orihon.yoru.data.WallpaperSurface
import com.orihon.yoru.data.legacyDestinationPauseReason
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** API33 metadata fixtures exercise the public calls; they are not device ownership proof. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], manifest = Config.NONE, application = Application::class)
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class LegacyWallpaperObservationTest {
    private val home = setOf(WallpaperSurface.HOME)
    private val lock = setOf(WallpaperSurface.LOCK)

    @Test fun nullLegacyComponentNeedsConfirmedStaticIdsAndRejectsLaterReplacement() {
        val context = RuntimeEnvironment.getApplication()
        val manager = WallpaperManager.getInstance(context)
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            assertTrue(manager.setBitmap(bitmap, null, false, WallpaperManager.FLAG_SYSTEM) > 0)
            // This shadow returns a success sentinel, while its metadata ID increments.
            // This fixture tests metadata routing, not production setBitmap confirmation.
            val id = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            assertTrue(id > 0)
            assertFalse(WallpaperActions.supportsLiveRotation)
            val observed = WallpaperActions.observe(context)
            assertTrue(observed.liveSurfaces.isEmpty())
            assertTrue(WallpaperSurface.HOME in observed.unverifiedSurfaces)
            assertEquals(RotationPauseReason.WALLPAPER_UNVERIFIED, reason(home, observed, emptyMap()))
            assertNull(reason(home, observed, mapOf("home" to id)))

            assertTrue(manager.setBitmap(bitmap, null, false, WallpaperManager.FLAG_SYSTEM) > 0)
            val replacement = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            assertNotEquals(id, replacement)
            assertEquals(RotationPauseReason.WALLPAPER_UNVERIFIED,
                reason(home, WallpaperActions.observe(context), mapOf("home" to id)))
        } finally {
            bitmap.recycle()
        }
    }

    @Test fun knownStaticLockCanContinueWithoutClaimingAnUnverifiedHome() {
        val context = RuntimeEnvironment.getApplication()
        val manager = WallpaperManager.getInstance(context)
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            assertTrue(manager.setBitmap(bitmap, null, false, WallpaperManager.FLAG_LOCK) > 0)
            val id = manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
            val observed = WallpaperActions.observe(context)
            assertTrue(id > 0)
            assertNull(reason(lock, observed, mapOf("lock" to id)))
            assertEquals(RotationPauseReason.WALLPAPER_UNVERIFIED, reason(home, observed, mapOf("lock" to id)))
        } finally {
            bitmap.recycle()
        }
    }

    private fun reason(target: Set<WallpaperSurface>, observed: WallpaperObservation, ids: Map<String, Int>) =
        legacyDestinationPauseReason(target, observed.unverifiedSurfaces, observed.unsupportedLiveSurfaces,
            ids, emptySet(), observed.ids.homeId, observed.ids.lockId)
}
