package com.orihon.yoru.platform

import android.app.WallpaperManager
import com.orihon.yoru.data.WallpaperSurface
import org.junit.Assert.*
import org.junit.Test

/** The binding resolver is pure: these tests do not claim to query a real device. */
class WallpaperSurfacePolicyTest {
    private val home = setOf(WallpaperSurface.HOME)
    private val lock = setOf(WallpaperSurface.LOCK)
    private val both = WallpaperSurface.entries.toSet()
    private fun observation(live: Set<WallpaperSurface>, shared: Boolean = false) =
        WallpaperObservation(WallpaperSnapshot(10, if (shared) -1 else 11), live, shared)

    @Test fun knownLegacyHomeEngineIncludesOnlyAnInheritedLock() {
        assertEquals(home, WallpaperActions.engineSurfaces(observation(home), null))
        assertEquals(both, WallpaperActions.engineSurfaces(observation(both, shared = true), null))
    }

    @Test fun aLegacyUnknownOrLockOnlyBindingCannotInventAnIndependentEngine() {
        assertTrue(WallpaperActions.engineSurfaces(observation(emptySet()), null).isEmpty())
        assertTrue(WallpaperActions.engineSurfaces(observation(lock), null).isEmpty())
    }

    @Test fun modernFlagsIdentifyEachEngineEvenWhenBothComponentsAreOurs() {
        val observed = observation(both)
        assertEquals(home, WallpaperActions.engineSurfaces(observed, WallpaperManager.FLAG_SYSTEM))
        assertEquals(lock, WallpaperActions.engineSurfaces(observed, WallpaperManager.FLAG_LOCK))
        assertEquals(both, WallpaperActions.engineSurfaces(observation(both, shared = true),
            WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK))
    }

    @Test fun malformedOrUnconfirmedModernFlagsCannotClaimAComponent() {
        for (flags in listOf(0, 4, -1, WallpaperManager.FLAG_SYSTEM or 4)) {
            assertTrue(WallpaperActions.engineSurfaces(observation(both), flags).isEmpty())
        }
        assertTrue(WallpaperActions.engineSurfaces(observation(home), WallpaperManager.FLAG_LOCK).isEmpty())
        assertTrue(WallpaperActions.engineSurfaces(observation(emptySet()), WallpaperManager.FLAG_SYSTEM).isEmpty())
    }
}
