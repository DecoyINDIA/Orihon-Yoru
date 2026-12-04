package com.orihon.yoru.ui

import android.app.Application
import android.content.ComponentCallbacks2
import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, application = Application::class)
class ArtworkCacheTest {
    private val allocated = mutableListOf<Bitmap>()

    @Before fun foreground() {
        ArtworkCache.setUiVisible(false)
        ArtworkCache.setUiVisible(true)
    }

    @After fun releaseFixtures() {
        ArtworkCache.setUiVisible(false)
        allocated.forEach { if (!it.isRecycled) it.recycle() }
    }

    private fun bitmap(width: Int = 120, height: Int = 240) =
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also(allocated::add)

    @Test fun stoppedUiDropsCacheOwnershipWithoutRecyclingDisplayedPixels() {
        val displayed = bitmap()
        ArtworkCache.put("shown", displayed)
        assertSame(displayed, ArtworkCache.get("shown"))
        assertTrue(ArtworkCache.snapshot().bytes > 0)

        ArtworkCache.setUiVisible(false)

        assertEquals(0, ArtworkCache.snapshot().bytes)
        assertEquals(0, ArtworkCache.snapshot().entries)
        assertFalse(ArtworkCache.snapshot().acceptingWrites)
        assertFalse(displayed.isRecycled)
        // A renderer which still holds the bitmap can finish its frame safely.
        Canvas(bitmap()).drawBitmap(displayed, 0f, 0f, null)
    }

    @Test fun decodeFinishingAfterStopCannotRefillTheBackgroundCache() {
        val lateResult = bitmap()
        ArtworkCache.setUiVisible(false)
        ArtworkCache.put("late", lateResult)
        assertNull(ArtworkCache.get("late"))
        assertEquals(0, ArtworkCache.snapshot().bytes)
        assertFalse(lateResult.isRecycled)
    }

    @Test fun foregroundReturnCanCacheNewlyLoadedArtwork() {
        ArtworkCache.setUiVisible(false)
        ArtworkCache.setUiVisible(true)
        val loaded = bitmap()
        ArtworkCache.put("returned", loaded)
        assertSame(loaded, ArtworkCache.get("returned"))
        assertEquals(loaded.allocationByteCount, ArtworkCache.snapshot().bytes)
    }

    @Test fun runningLowCriticalAndBackgroundTrimsReleaseOnlyCacheReferences() {
        val held = bitmap()
        for (level in listOf(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
            ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL, ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
            ComponentCallbacks2.TRIM_MEMORY_BACKGROUND)) {
            ArtworkCache.put("held", held)
            ArtworkCache.trimMemory(level)
            assertEquals(0, ArtworkCache.snapshot().bytes)
            assertFalse(held.isRecycled)
        }
    }

    @Test fun distinctLargeFramesCannotGrowBeyondTheByteBudget() {
        val first = bitmap(1536, 1536)
        val second = bitmap(1536, 1536)
        ArtworkCache.put("first", first)
        ArtworkCache.put("second", second)
        assertTrue(ArtworkCache.snapshot().bytes <= ArtworkCache.MAX_BYTES)
        assertNull(ArtworkCache.get("first"))
        assertSame(second, ArtworkCache.get("second"))
        assertFalse(first.isRecycled)
    }
}
