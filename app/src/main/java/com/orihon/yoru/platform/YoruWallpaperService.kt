package com.orihon.yoru.platform

import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.os.Build
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import androidx.core.content.ContextCompat
import com.orihon.yoru.YoruApplication
import com.orihon.yoru.core.ClockSettings
import com.orihon.yoru.core.nextLocalMidnight
import com.orihon.yoru.core.nextMinute
import com.orihon.yoru.data.YoruScene
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking

/**
 * Home shows Orihon's wallpaper clock; a lock-only engine or a shared engine behind the
 * keyguard shows the artwork alone. Keyguard describes the whole display, so an explicit
 * Home destination keeps its clock while the phone unlocks (as in Orihon).
 */
internal fun showsWallpaperClock(preview: Boolean, flags: Int?, keyguardShowing: () -> Boolean): Boolean = when {
    preview -> true
    flags == WallpaperManager.FLAG_SYSTEM -> true
    flags == WallpaperManager.FLAG_LOCK -> false
    keyguardShowing() -> false
    else -> true
}

/**
 * Visible-only lifecycle adapted from Orihon at d49bd0d978f559fd26abb6ab06570c283563e08f.
 * Yoru draws complete paper scenes and never stretches artwork. While a clock is shown, the
 * cached artwork is redrawn once per minute; nothing runs while the wallpaper is hidden.
 */
class YoruWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = PaperEngine()

    inner class PaperEngine : Engine() {
        private val thread = HandlerThread("Yoru wallpaper").apply { start() }
        private val handler = Handler(thread.looper)
        private val loader = ArtworkLoader(this@YoruWallpaperService)
        private val clockPainter = ClockPainter(this@YoruWallpaperService)
        private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
        @Volatile private var visible = false
        @Volatile private var surfaceReady = false
        @Volatile private var destroyed = false
        private var registered = false
        private var bitmap: Bitmap? = null
        private var bitmapKey: String? = null
        @Volatile private var failedFrames = 0
        private var clockColour = ClockPainter.PAPER_EDGE
        private var clockColourKey: String? = null
        private var lastScene: YoruScene? = null
        private var lastFlags: Int? = null
        private var clockShown = false
        private val frame = Runnable { renderFrame() }
        private val clockTick = Runnable { redrawClock() }
        private val appChanges = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = requestFrame()
        }
        private val systemChanges = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = requestFrame()
        }

        override fun onCreate(holder: SurfaceHolder) {
            super.onCreate(holder)
            setOffsetNotificationsEnabled(false)
            setTouchEventsEnabled(false)
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_DATE_CHANGED)
                addAction(Intent.ACTION_CONFIGURATION_CHANGED)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            // These are protected broadcasts; SystemUI can send them from a different UID.
            ContextCompat.registerReceiver(this@YoruWallpaperService, systemChanges, filter, ContextCompat.RECEIVER_EXPORTED)
            ContextCompat.registerReceiver(this@YoruWallpaperService, appChanges, IntentFilter(ACTION_REFRESH),
                ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }

        override fun onVisibilityChanged(isVisible: Boolean) {
            visible = isVisible
            handler.removeCallbacks(frame)
            handler.removeCallbacks(clockTick)
            if (visible) requestFrame()
        }

        override fun onWallpaperFlagsChanged(which: Int) {
            if (Build.VERSION.SDK_INT >= 34) super.onWallpaperFlagsChanged(which)
            requestFrame()
        }

        override fun onSurfaceCreated(holder: SurfaceHolder) {
            super.onSurfaceCreated(holder)
            surfaceReady = true
            requestFrame()
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            surfaceReady = true
            requestFrame()
        }

        override fun onSurfaceRedrawNeeded(holder: SurfaceHolder) = requestFrame()

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            surfaceReady = false
            handler.removeCallbacks(frame)
            handler.removeCallbacks(clockTick)
            super.onSurfaceDestroyed(holder)
        }

        private fun requestFrame() {
            handler.removeCallbacks(frame)
            handler.removeCallbacks(clockTick)
            failedFrames = 0
            if (!destroyed && visible && surfaceReady) handler.post(frame)
        }

        private fun renderFrame() {
            // A refresh can arrive while the previous frame is still drawing.
            // When that refresh starts, discard the older frame's delayed timer.
            // Requests arriving during this draw must remain queued for later.
            handler.removeCallbacks(frame)
            handler.removeCallbacks(clockTick)
            if (destroyed || !visible || !surfaceReady) return
            val repository = (application as YoruApplication).repository
            val expectedFlags = currentWallpaperFlags()
            // This dedicated renderer thread blocks, never Android's main thread.
            val outcome = runBlocking {
                repository.presentLiveFrame(isPreview, ::currentWallpaperFlags) { scene -> postScene(scene, expectedFlags) }
            }
            if (!destroyed && visible && surfaceReady) {
                val now = ZonedDateTime.now()
                if (outcome.isSuccess) failedFrames = 0 else failedFrames++
                val delay = when (failedFrames) {
                    1 -> 1_000L
                    2 -> 5_000L
                    else -> Duration.between(now.toInstant(), nextLocalMidnight(now).toInstant()).toMillis().coerceAtLeast(1L)
                }
                handler.postDelayed(frame, delay)
                if (outcome.isSuccess) scheduleClockTick()
            }
        }

        private fun scheduleClockTick() {
            handler.removeCallbacks(clockTick)
            if (!clockShown || destroyed || !visible || !surfaceReady) return
            val now = Instant.now()
            handler.postDelayed(clockTick, Duration.between(now, nextMinute(now)).toMillis().coerceAtLeast(1L))
        }

        /** Redraws the already presented scene with the new minute. It never selects artwork. */
        private fun redrawClock() {
            handler.removeCallbacks(clockTick)
            if (destroyed || !visible || !surfaceReady) return
            val scene = lastScene
            if (scene == null || currentWallpaperFlags() != lastFlags) return requestFrame()
            if (postScene(scene, lastFlags)) scheduleClockTick() else requestFrame()
        }

        private fun currentWallpaperFlags(): Int? = if (Build.VERSION.SDK_INT >= 34) wallpaperFlags else null

        private fun postScene(scene: YoruScene?, expectedFlags: Int?): Boolean {
            if (destroyed || !visible || !surfaceReady || !surfaceHolder.surface.isValid) return false
            if (currentWallpaperFlags() != expectedFlags) return false
            val bounds = surfaceHolder.surfaceFrame
            val width = bounds.width().coerceAtLeast(1)
            val height = bounds.height().coerceAtLeast(1)
            try {
                val key = "${scene?.id}:${scene?.sha256}:$width:$height"
                if (bitmapKey != key) {
                    bitmap?.recycle()
                    bitmap = null
                    bitmapKey = null
                    if (scene != null) {
                        val sampleWidth = width.coerceAtMost(2160)
                        val sampleHeight = height.coerceAtMost(4800)
                        bitmap = loader.decodeWallpaper(scene, sampleWidth, sampleHeight)
                    }
                    bitmapKey = key
                }
                // A destination callback may arrive during decode. Leave that
                // new configuration to its queued frame instead of presenting
                // this frame on a surface the request did not authorize.
                if (currentWallpaperFlags() != expectedFlags) return false
                val clock = (application as YoruApplication).repository.clock.value
                val art = bitmap
                val withClock = scene != null && art != null && clock.visible &&
                    showsWallpaperClock(isPreview, expectedFlags) { keyguard?.isKeyguardLocked == true }
                if (withClock && clockColourKey != key) {
                    clockColour = clockPainter.autoColour(art, width, height, loader.placement(requireNotNull(art), width, height, requireNotNull(scene)))
                    clockColourKey = key
                }
                val canvas = surfaceHolder.lockCanvas() ?: return false
                var drawn = false
                try {
                    canvas.drawColor(Color.rgb(11, 13, 19))
                    if (scene != null) art?.let { loader.draw(canvas, it, scene) }
                    if (withClock) clockPainter.draw(canvas, clock, ZonedDateTime.now(), clockColour)
                    drawn = true
                } finally {
                    surfaceHolder.unlockCanvasAndPost(canvas)
                }
                if (drawn) {
                    lastScene = scene
                    lastFlags = expectedFlags
                    clockShown = withClock
                }
                return drawn
            } catch (_: Exception) {
                // Surface destruction or decode failure is not a successful presentation.
                return false
            }
        }

        override fun onDestroy() {
            destroyed = true
            visible = false
            handler.removeCallbacksAndMessages(null)
            if (registered) {
                unregisterReceiver(systemChanges)
                unregisterReceiver(appChanges)
                registered = false
            }
            handler.post { bitmap?.recycle(); bitmap = null; thread.quitSafely() }
            super.onDestroy()
        }
    }

    companion object {
        private const val ACTION_REFRESH = "com.orihon.yoru.WALLPAPER_CHANGED"
        fun refresh(context: Context) {
            context.sendBroadcast(Intent(ACTION_REFRESH).setPackage(context.packageName))
        }
    }
}
