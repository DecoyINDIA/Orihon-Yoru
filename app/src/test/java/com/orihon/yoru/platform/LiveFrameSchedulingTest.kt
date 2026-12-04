package com.orihon.yoru.platform

import android.app.Application
import android.app.WallpaperManager
import android.app.WallpaperInfo
import android.graphics.Canvas
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Message
import android.service.wallpaper.WallpaperService
import android.view.Surface
import androidx.work.Configuration
import androidx.work.WorkManager
import com.orihon.yoru.YoruApplication
import com.orihon.yoru.data.YoruRepository
import com.orihon.yoru.data.YoruScene
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSurface
import org.robolectric.shadows.ShadowWallpaperManager
import org.robolectric.util.ReflectionHelpers

/**
 * Production engine/Handler/repository code under Robolectric. Fixtures provide
 * a neutral catalogue, initialized WorkManager, attached-window flags and a
 * controlled Surface. This verifies scheduling, not app startup, OS presentation
 * or artwork. The Application holder avoids invoking uninitialized providers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class,
    shadows = [ControlledSurface::class, AttachedWallpaperEngine::class, UnboundWallpaperManager::class])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@LooperMode(LooperMode.Mode.PAUSED)
class LiveFrameSchedulingTest {
    private lateinit var service: ServiceController<YoruWallpaperService>
    private lateinit var engine: YoruWallpaperService.PaperEngine
    private lateinit var handler: Handler
    private lateinit var looper: ShadowLooper
    private lateinit var frame: Runnable
    private val executor = Executors.newSingleThreadExecutor()

    @Before fun createEngine() {
        ControlledSurface.resetControl()
        val context = RuntimeEnvironment.getApplication()
        try {
            WorkManager.getInstance(context)
        } catch (_: IllegalStateException) {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        val repository = YoruRepository(context)
        runBlocking { repository.refresh() }
        assertFalse("The real repository must finish loading", repository.state.value.loading)
        // A neutral frame exercises successful presentation without depending on
        // a changing creative catalogue or decoding fixtures in this queue test.
        ReflectionHelpers.setField(repository, "scenes", emptyList<YoruScene>())
        service = Robolectric.buildService(YoruWallpaperService::class.java).create()
        val application = YoruApplication()
        ReflectionHelpers.setField(application, "repository", repository)
        ReflectionHelpers.setField(service.get(), "mApplication", application)
        engine = service.get().onCreateEngine() as YoruWallpaperService.PaperEngine
        handler = ReflectionHelpers.getField(engine, "handler")
        frame = ReflectionHelpers.getField(engine, "frame")
        looper = shadowOf(handler.looper)
        looper.pause()
        // This flag is normally set by the system's attached wallpaper window.
        ReflectionHelpers.setField(engine, "mDrawingAllowed", true)
        engine.onSurfaceCreated(engine.surfaceHolder)
    }

    @After fun destroyEngine() {
        ControlledSurface.release.countDown()
        try {
            if (::engine.isInitialized) {
                val thread = ReflectionHelpers.getField<HandlerThread>(engine, "thread")
                if (thread.isAlive) {
                    engine.onDestroy()
                    looper.unPause()
                    thread.join(5_000)
                }
                assertFalse("The renderer thread must terminate", thread.isAlive)
            }
        } finally {
            if (::service.isInitialized) service.destroy()
            executor.shutdownNow()
            ControlledSurface.resetControl()
        }
    }

    @Test fun refreshDuringPresentationLeavesOneMidnightCallbackAndStillRedraws() {
        overlapRefreshWithFrame(failFirst = false)

        assertEquals("Both the current frame and its newer refresh must present", 2, ControlledSurface.posts.get())
        assertEquals("A successful refresh must leave one future midnight callback", 1, queuedFrames())
        assertEquals(0, ReflectionHelpers.getField<Int>(engine, "failedFrames"))
        looper.runOneTask()
        assertEquals("The next scheduled check presents once", 3, ControlledSurface.posts.get())
        assertEquals(1, queuedFrames())
    }

    @Test fun successfulRefreshAlsoReplacesTheOlderFailedFramesRetry() {
        overlapRefreshWithFrame(failFirst = true)

        assertEquals("The failed frame is followed by one successful refresh", 1, ControlledSurface.posts.get())
        assertEquals(0, ReflectionHelpers.getField<Int>(engine, "failedFrames"))
        assertEquals("A successful refresh must not retain the older one-second retry", 1, queuedFrames())
    }

    @Test fun hidingDuringPresentationCancelsTheQueuedRefreshAndFutureTimer() {
        ControlledSurface.blockNextLock = true
        engine.onVisibilityChanged(true)
        val running = executor.submit { looper.runOneTask() }
        try {
            assertTrue("The real frame must reach the surface", ControlledSurface.entered.await(10, TimeUnit.SECONDS))
            engine.onSurfaceRedrawNeeded(engine.surfaceHolder)
            engine.onVisibilityChanged(false)
        } finally {
            ControlledSurface.release.countDown()
            running.get(10, TimeUnit.SECONDS)
        }
        assertEquals("Invisible engines must retain no scheduled frame", 0, queuedFrames())
    }

    private fun overlapRefreshWithFrame(failFirst: Boolean) {
        ControlledSurface.blockNextLock = true
        ControlledSurface.failBlockedLock = failFirst
        engine.onVisibilityChanged(true)
        val running = executor.submit { looper.runOneTask() }
        try {
            assertTrue("The real frame must reach the surface", ControlledSurface.entered.await(10, TimeUnit.SECONDS))
            // This is the main/test thread. The renderer remains inside its
            // current surface call until this newer request is actually queued.
            engine.onSurfaceRedrawNeeded(engine.surfaceHolder)
            assertEquals(1, queuedFrames())
        } finally {
            ControlledSurface.release.countDown()
            running.get(10, TimeUnit.SECONDS)
        }
        assertEquals("The newer refresh must remain ahead of the old delayed task", 2, queuedFrames())
        looper.runOneTask()
    }

    private fun queuedFrames(): Int {
        val queue = handler.looper.queue
        synchronized(queue) {
            // API36's real queue stores the linked messages under this lock.
            // Count only this engine's callback, excluding looper-control work.
            var message = ReflectionHelpers.getField<Message?>(queue, "mMessages")
            var count = 0
            while (message != null) {
                if (message.target === handler && message.callback === frame) count++
                message = ReflectionHelpers.getField<Message?>(message, "next")
            }
            return count
        }
    }
}

/** The system normally supplies this flag through its attached engine wrapper. */
@Implements(WallpaperService.Engine::class)
class AttachedWallpaperEngine {
    @Implementation fun isPreview(): Boolean = false
    @Implementation fun getWallpaperFlags(): Int = WallpaperManager.FLAG_SYSTEM
}

/** The queue fixture has no installed live component on either destination. */
@Implements(WallpaperManager::class)
class UnboundWallpaperManager : ShadowWallpaperManager() {
    @Implementation(minSdk = 34) fun getWallpaperInfo(which: Int): WallpaperInfo? = null
}

/** Deterministic Android surface boundary; scheduling/repository code is unmodified. */
@Implements(Surface::class)
class ControlledSurface : ShadowSurface() {
    @Implementation override fun lockCanvas(dirty: Rect?): Canvas {
        if (blockNextLock) {
            blockNextLock = false
            entered.countDown()
            check(release.await(10, TimeUnit.SECONDS)) { "Timed out waiting for the explicit refresh" }
            if (failBlockedLock) throw IllegalStateException("Controlled transient surface failure")
        }
        return super.lockCanvas(dirty)
    }

    @Implementation override fun unlockCanvasAndPost(canvas: Canvas) {
        super.unlockCanvasAndPost(canvas)
        posts.incrementAndGet()
    }

    companion object {
        @Volatile var blockNextLock = false
        @Volatile var failBlockedLock = false
        var entered = CountDownLatch(1)
        var release = CountDownLatch(1)
        val posts = AtomicInteger()

        fun resetControl() {
            blockNextLock = false
            failBlockedLock = false
            entered = CountDownLatch(1)
            release = CountDownLatch(1)
            posts.set(0)
        }
    }
}
