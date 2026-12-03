package com.orihon.yoru

import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import androidx.test.runner.lifecycle.ActivityLifecycleCallback
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import org.json.JSONArray
import org.json.JSONObject

/** Native lifecycle/draw barrier and diagnostics for the isolated configuration test. */
internal class LayoutTestProbe(context: Context) : AutoCloseable {
    private val directory = File(requireNotNull(context.getExternalFilesDir(null)), "screenshots")
        .apply { check(isDirectory || mkdirs()) }
    private val main = Handler(Looper.getMainLooper())
    private val monitor = ActivityLifecycleMonitorRegistry.getInstance()
    private val events = JSONArray()
    private val evidenceLock = Any()
    private var lastPhase = "created"
    private val watchdog = Executors.newSingleThreadScheduledExecutor()
    private val deadline = watchdog.schedule({
        dumpThreads("The enlarged-type test was still active after 90 seconds; this is a diagnostic snapshot.")
    }, 90, TimeUnit.SECONDS)

    fun phase(name: String, details: JSONObject = JSONObject()) = synchronized(evidenceLock) {
        lastPhase = name
        events.put(JSONObject().put("phase", name).put("elapsed_realtime_ms", SystemClock.elapsedRealtime())
            .put("details", details))
        File(directory, "large-type-progress.json").writeText(
            JSONObject().put("schema_version", 1).put("test", "largeTextAndShortLandscapeKeepControlsReachable")
                .put("last_phase", lastPhase).put("events", events).toString(2),
        )
        Log.i("YoruLayoutProbe", name)
    }

    fun failure(failure: Throwable) = phase("assertion_or_operation_failed", JSONObject()
        .put("type", failure.javaClass.name).put("message", failure.message)
        .put("stack", failure.stackTraceToString()))

    fun requestOrientation(orientation: Int) {
        phase("orientation_request", JSONObject().put("requested_orientation", orientation))
        onMain {
            val activity = monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().single()
            activity.requestedOrientation = orientation
        }
    }

    /**
     * Do not enter Compose idling while a former root may be detaching. Observe
     * the actual resumed Activity, then a new draw from its matching window.
     * The instrumentation thread waits on a deadline independent of Compose.
     */
    fun awaitConfiguration(fontScale: Float, orientation: Int?, label: String): ReadyFrame {
        phase("$label:waiting", JSONObject().put("font_scale", fontScale)
            .put("orientation", orientation ?: JSONObject.NULL))
        val complete = CountDownLatch(1)
        val cancelled = AtomicBoolean(false)
        val result = AtomicReference<ReadyFrame?>()
        val error = AtomicReference<Throwable?>()
        val draws = mutableMapOf<View, ViewTreeObserver.OnDrawListener>()
        val attachments = mutableMapOf<View, View.OnAttachStateChangeListener>()

        fun matches(activity: MainActivity): Boolean {
            val configuration = activity.resources.configuration
            return monitor.getLifecycleStageOf(activity) == Stage.RESUMED &&
                abs(configuration.fontScale - fontScale) < .01f &&
                (orientation == null || configuration.orientation == orientation)
        }

        fun observe(activity: MainActivity) {
            if (cancelled.get() || !matches(activity)) return
            val view = activity.window.decorView
            fun attachDraw() {
                if (cancelled.get() || !view.isAttachedToWindow || draws.containsKey(view)) return
                val listener = ViewTreeObserver.OnDrawListener {
                    // Run after draw dispatch, then reject a root replaced in the meantime.
                    view.post {
                        try {
                            if (!cancelled.get() && view.isAttachedToWindow && view.isShown &&
                                view.width > 0 && view.height > 0 && matches(activity)) {
                                val configuration = Configuration(activity.resources.configuration)
                                val windowMatches = when (configuration.orientation) {
                                    Configuration.ORIENTATION_LANDSCAPE -> view.width > view.height
                                    Configuration.ORIENTATION_PORTRAIT -> view.height > view.width
                                    else -> false
                                }
                                if (windowMatches) {
                                    result.set(ReadyFrame(configuration, activity.requestedOrientation, view.width, view.height))
                                    complete.countDown()
                                }
                            }
                        } catch (failure: Throwable) {
                            error.set(failure)
                            complete.countDown()
                        }
                    }
                }
                draws[view] = listener
                view.viewTreeObserver.addOnDrawListener(listener)
                view.invalidate()
            }
            if (!attachments.containsKey(view)) {
                val listener = object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(view: View) = attachDraw()
                    override fun onViewDetachedFromWindow(view: View) = Unit
                }
                attachments[view] = listener
                view.addOnAttachStateChangeListener(listener)
            }
            attachDraw()
        }

        val callback = ActivityLifecycleCallback { activity, stage ->
            try {
                if (stage == Stage.RESUMED && activity is MainActivity) observe(activity)
            } catch (failure: Throwable) {
                error.set(failure)
                complete.countDown()
            }
        }
        main.post {
            if (!cancelled.get()) {
                try {
                    monitor.addLifecycleCallback(callback)
                    monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<MainActivity>().forEach(::observe)
                } catch (failure: Throwable) {
                    error.set(failure)
                    complete.countDown()
                }
            }
        }
        try {
            if (!complete.await(20, TimeUnit.SECONDS)) {
                dumpThreads("No matching resumed Activity and fresh native draw within 20 seconds: $label")
                throw AssertionError("Timed out waiting for native configuration/frame: $label")
            }
            error.get()?.let { throw it }
            return requireNotNull(result.get()).also { phase("$label:ready", it.json()) }
        } finally {
            cancelled.set(true)
            main.post {
                monitor.removeLifecycleCallback(callback)
                for ((view, listener) in draws) {
                    if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnDrawListener(listener)
                }
                for ((view, listener) in attachments) view.removeOnAttachStateChangeListener(listener)
            }
        }
    }

    private fun <T> onMain(action: () -> T): T {
        val complete = CountDownLatch(1)
        val result = AtomicReference<Result<T>?>()
        val cancelled = AtomicBoolean(false)
        main.post {
            if (!cancelled.get()) {
                result.set(runCatching(action))
                complete.countDown()
            }
        }
        if (!complete.await(20, TimeUnit.SECONDS)) {
            cancelled.set(true)
            dumpThreads("Main-thread operation did not complete within 20 seconds")
            throw AssertionError("Timed out waiting for the native main-thread operation")
        }
        return requireNotNull(result.get()).getOrThrow()
    }

    private fun dumpThreads(reason: String) {
        val observedPhase = synchronized(evidenceLock) { lastPhase }
        val dump = buildString {
            appendLine(reason)
            appendLine("Observed phase: $observedPhase")
            appendLine("Elapsed realtime: ${SystemClock.elapsedRealtime()}")
            for ((thread, frames) in Thread.getAllStackTraces().entries.sortedBy { it.key.name }) {
                appendLine("\n${thread.name} [${thread.state}]")
                frames.forEach { appendLine("  at $it") }
            }
        }
        File(directory, "large-type-timeout-threads.txt").writeText(dump)
        phase("diagnostic_thread_snapshot", JSONObject().put("observed_phase", observedPhase).put("reason", reason))
    }

    override fun close() {
        deadline.cancel(false)
        watchdog.shutdownNow()
        phase("probe_closed")
    }

    data class ReadyFrame(val configuration: Configuration, val requestedOrientation: Int,
        val width: Int, val height: Int) {
        fun json(): JSONObject = JSONObject().put("font_scale", configuration.fontScale)
            .put("orientation", configuration.orientation).put("requested_orientation", requestedOrientation)
            .put("screen_width_dp", configuration.screenWidthDp).put("screen_height_dp", configuration.screenHeightDp)
            .put("window_width_px", width).put("window_height_px", height)
    }
}
