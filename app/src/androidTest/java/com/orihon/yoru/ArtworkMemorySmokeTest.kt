package com.orihon.yoru

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.takeScreenshot as takeDeviceScreenshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.orihon.yoru.data.YoruScene
import com.orihon.yoru.platform.ArtworkLoader
import com.orihon.yoru.ui.ArtworkCache
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real Android decoding and Activity lifecycle; no artificial performance pass threshold. */
@RunWith(AndroidJUnit4::class)
class ArtworkMemorySmokeTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val repository get() = (context.applicationContext as YoruApplication).repository

    @Test
    fun uiBitmapCacheReleasesAfterStopAndReloadsOnResume() {
        assumeTrue("Profiling requires an explicitly disposable device session",
            InstrumentationRegistry.getArguments().getString("yoruIsolatedDevice") == "true")
        assumeTrue("This measurement is scoped to an Android emulator",
            Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
                Build.MODEL.contains("Emulator", ignoreCase = true) || Build.PRODUCT.startsWith("sdk"))
        compose.waitUntil(TIMEOUT) { !repository.state.value.loading }
        assertFalse(repository.state.value.stateCorrupt)
        assertFalse("Keep automatic changes disabled during this isolated measurement", repository.state.value.autoRotation)
        compose.waitUntil(TIMEOUT) { hasTag("welcome_enter") || hasTag("nav_tonight") }
        if (hasTag("welcome_enter")) {
            // Whichever class consumes Welcome must verify first-launch consent.
            compose.onNodeWithContentDescription(context.getString(R.string.welcome_rotation)).assertIsOff()
            if (Build.VERSION.SDK_INT < 34) {
                compose.onNodeWithContentDescription(context.getString(R.string.welcome_rotation)).assertIsNotEnabled()
                compose.onNodeWithText(context.getString(R.string.welcome_static_setup)).assertIsDisplayed()
            }
            captureWelcome()
            compose.onNodeWithTag("welcome_enter").performScrollTo().performClick()
        }
        compose.waitUntil(TIMEOUT) { hasTag("nav_tonight") }
        val installed = repository.state.value.scenes.filter { it.available && !it.leapDayOnly }.take(3)
        assertTrue("Measure actual packaged wallpapers", installed.isNotEmpty())
        // Gallery decodes are guaranteed to fit this cache. A legitimate full-size
        // wallpaper may exceed the cache budget and correctly never be admitted.
        compose.onNodeWithTag("nav_collection").performClick().assertIsSelected()
        awaitLoadedThumbnail(installed.first())
        val loader = ArtworkLoader(context)
        val samples = JSONArray()
        val decodes = JSONArray()
        val report = JSONObject().put("schema_version", 1).put("api", Build.VERSION.SDK_INT)
            .put("model", Build.MODEL).put("fingerprint", Build.FINGERPRINT)
            .put("application_id", context.packageName).put("version", BuildConfig.VERSION_NAME)
            .put("scope", "Instrumented emulator, actual packaged WebP decodes and actual Activity stop/resume with Gallery thumbnails. " +
                "Cache ownership is exact; PSS/native heap are observational samples. No physical-device, battery or frame-rate claim.")
            .put("capture_note", "If this class encountered onboarding, it captured Welcome before measurement and recycled that capture bitmap. " +
                "Samples are not a cold process or screenshot-free allocation benchmark.")
            .put("timing_note", "Two sequential calls through one loader; first includes its integrity check. " +
                "Files may already be in the OS page cache. This is not a cold-start or release benchmark.")
            .put("cache_budget_bytes", ArtworkCache.MAX_BYTES)
            .put("samples", samples).put("decodes", decodes)

        fun persist() {
            val directory = File(requireNotNull(context.getExternalFilesDir(null)), "screenshots")
            check(directory.isDirectory || directory.mkdirs())
            File(directory, "memory-lifecycle.json").writeText(report.toString(2))
        }

        try {
            samples.put(memorySample("foreground_loaded"))
            for (scene in installed) {
                repeat(2) { pass ->
                    decodes.put(decodeSample(loader, scene, pass + 1))
                }
            }
            persist()

            // CREATED stops the real Activity while retaining it for a normal warm
            // return. Await the actual process lifecycle event, not a fixed sleep.
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.waitUntil(TIMEOUT) {
                val cache = ArtworkCache.snapshot()
                cache.bytes == 0 && cache.entries == 0 && !cache.acceptingWrites
            }
            samples.put(memorySample("activity_stopped"))
            persist()

            // Exercise a real decoded result arriving after the stop. It remains
            // usable by its owner, but cannot become background cache ownership.
            runBlocking(Dispatchers.IO) {
                val late = requireNotNull(loader.thumbnail(installed.first()))
                try {
                    assertTrue("The late-result probe must fit the cache", late.allocationByteCount <= ArtworkCache.MAX_BYTES)
                    ArtworkCache.put("late-memory-measurement", late)
                    assertEquals(0, ArtworkCache.snapshot().bytes)
                    assertFalse(late.isRecycled)
                } finally {
                    // If the admission assertion fails, the cache may own this
                    // bitmap. Do not turn that test failure into use-after-recycle.
                    if (ArtworkCache.get("late-memory-measurement") !== late) late.recycle()
                }
            }
            samples.put(memorySample("late_decode_not_retained"))
            persist()

            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            awaitLoadedThumbnail(installed.first())
            samples.put(memorySample("foreground_resumed"))
            report.put("lifecycle_assertions_completed", true)
        } finally {
            report.put("activity_restored_to_resumed", false)
            try {
                compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
                report.put("activity_restored_to_resumed", true)
            } finally {
                persist()
            }
        }
    }

    private fun captureWelcome() {
        // JUnit does not guarantee class order. Preserve the real Welcome frame
        // before this test completes onboarding on behalf of the whole suite.
        val scene = repository.state.value.currentScene?.takeIf { it.available }
            ?: requireNotNull(repository.state.value.scenes.firstOrNull { it.available && !it.leapDayOnly })
        compose.waitUntil(TIMEOUT) { decodedArtworkIsReady(scene, useUnmergedTree = true) }
        compose.waitForIdle()
        val configuration = compose.activity.resources.configuration
        assertEquals("The isolated capture must use system light mode", Configuration.UI_MODE_NIGHT_NO,
            configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
        // AndroidX redraws the current windows and synchronizes a display frame.
        val bitmap = takeDeviceScreenshot()
        try {
            assertTrue(bitmap.width >= 320 && bitmap.height >= 320)
            var total = 0
            var dark = 0
            for (x in listOf((bitmap.width * .01).toInt(), (bitmap.width * .99).toInt())) {
                for (y in bitmap.height / 5 until bitmap.height * 4 / 5 step 8) {
                    total++
                    if (Color.luminance(bitmap.getPixel(x, y)) < .18f) dark++
                }
            }
            val directory = File(requireNotNull(context.getExternalFilesDir(null)), "screenshots")
            check(directory.isDirectory || directory.mkdirs())
            val file = File(directory, "00-welcome-system-light.png")
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val digest = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            File(directory, "00-welcome-system-light.json").writeText(
                JSONObject().put("api", Build.VERSION.SDK_INT).put("model", Build.MODEL)
                    .put("fingerprint", Build.FINGERPRINT).put("application_id", context.packageName)
                    .put("version", BuildConfig.VERSION_NAME).put("file", file.name)
                    .put("width", bitmap.width).put("height", bitmap.height).put("sha256", digest)
                    .put("ui_mode", configuration.uiMode).put("font_scale", configuration.fontScale)
                    .put("orientation", configuration.orientation).put("screen_width_dp", configuration.screenWidthDp)
                    .put("screen_height_dp", configuration.screenHeightDp)
                    .put("capture", "AndroidX DeviceCapture / UiAutomation.takeScreenshot")
                    .put("captured_by", "ArtworkMemorySmokeTest before completing onboarding")
                    .put("dark_edge_samples", dark).put("total_edge_samples", total).toString(2),
            )
            assertTrue("Actual Welcome surface must remain dark ($dark/$total edge samples)", dark >= total * .9)
        } finally { bitmap.recycle() }
    }

    private fun awaitLoadedThumbnail(scene: YoruScene) {
        compose.waitUntil(TIMEOUT) {
            ArtworkCache.snapshot().let { it.acceptingWrites && it.bytes > 0 } &&
                decodedArtworkIsReady(scene)
        }
        compose.onNodeWithTag("scene_${scene.id}").assertIsDisplayed()
        assertTrue(ArtworkCache.snapshot().bytes <= ArtworkCache.MAX_BYTES)
    }

    private fun hasTag(tag: String): Boolean = compose.onAllNodesWithTag(tag)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun decodedArtworkIsReady(scene: YoruScene, useUnmergedTree: Boolean = false): Boolean {
        val image = hasContentDescription(scene.title)
        val loading = hasText(context.getString(R.string.artwork_loading))
        val failure = hasText(context.getString(R.string.artwork_load_error))
        // Activity stop/resume can temporarily leave no Compose roots. Require
        // decoded artwork and absence of loading/error from one optional-root snapshot.
        val nodes = compose.onAllNodes(image or loading or failure, useUnmergedTree = useUnmergedTree)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
        assertTrue("Artwork must decode successfully after the Activity resumes", nodes.none { failure.matches(it) })
        return nodes.any { image.matches(it) } && nodes.none { loading.matches(it) }
    }

    private fun decodeSample(loader: ArtworkLoader, scene: YoruScene, pass: Int): JSONObject =
        runBlocking(Dispatchers.IO) {
            val start = SystemClock.elapsedRealtimeNanos()
            val bitmap = loader.decodeWallpaper(scene, 1080, 2400)
            val elapsed = SystemClock.elapsedRealtimeNanos() - start
            try {
                assertTrue(bitmap.width > 0 && bitmap.height > 0)
                assertTrue("Actual decode must respect the pixel budget", bitmap.width.toLong() * bitmap.height <= 20_000_000)
                JSONObject().put("scene_id", scene.id).put("source_sha256", scene.sha256).put("pass", pass)
                    .put("elapsed_nanos", elapsed).put("width", bitmap.width).put("height", bitmap.height)
                    .put("allocation_bytes", bitmap.allocationByteCount).put("config", bitmap.config.toString())
            } finally {
                // These measurement-only decodes are never shared with Compose/cache.
                bitmap.recycle()
            }
        }

    private fun memorySample(phase: String): JSONObject {
        val cache = ArtworkCache.snapshot()
        return JSONObject().put("phase", phase).put("elapsed_realtime_ms", SystemClock.elapsedRealtime())
            .put("process_pss_kib", Debug.getPss())
            .put("managed_heap_used_bytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
            .put("native_heap_allocated_bytes", Debug.getNativeHeapAllocatedSize())
            .put("cache_bytes", cache.bytes).put("cache_entries", cache.entries)
            .put("cache_accepting_writes", cache.acceptingWrites)
    }

    private companion object {
        const val TIMEOUT = 20_000L
    }
}
