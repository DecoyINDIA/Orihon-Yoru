package com.orihon.yoru

import android.app.WallpaperManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Debug
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.core.app.takeScreenshot as takeDeviceScreenshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.orihon.yoru.data.WallpaperTarget
import com.orihon.yoru.data.YoruRepository
import com.orihon.yoru.data.YoruScene
import com.orihon.yoru.platform.WallpaperActions
import com.orihon.yoru.platform.RotationWorker
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises the installed app and its packaged, available artwork. No scene/image fixtures.
 *
 * The CI device must start in system light mode (`adb shell cmd uimode night no`).
 * Screenshots are real display captures in target external files/screenshots, accompanied
 * by hashes and device metadata. The mutation test additionally requires an emulator and
 * `-e yoruIsolatedDevice true`; it intentionally replaces that disposable device's wallpaper.
 */
@RunWith(AndroidJUnit4::class)
class YoruDeviceSmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val repository: YoruRepository
        get() = (context.applicationContext as YoruApplication).repository
    private var layoutProbe: LayoutTestProbe? = null

    @Test
    fun realScreensAndApplyPreviewRemainDarkUnderLightSystem() {
        enterYoru(captureWelcome = true)
        assertFixedDarkThemeInLightSystem()
        val scene = currentVisibleScene()

        compose.onNodeWithTag("nav_tonight").assertIsSelected()
        compose.onNodeWithTag("tonight_artwork").assertIsDisplayed()
        awaitArtwork(scene)
        capture("01-tonight-system-light")
        assertInitialActionVisible("tonight_apply")

        compose.onNodeWithTag("tonight_apply").performScrollTo().assertIsEnabled()
        compose.onNodeWithTag("tonight_artwork").performScrollTo().performClick()
        compose.onNodeWithTag("scene_detail").assertIsDisplayed()
        compose.onNodeWithTag("detail_apply").assertIsDisplayed().assertIsEnabled()
        awaitArtwork(scene)
        capture("02-scene-detail-system-light")
        assertCompleteDetailPortrait(scene)

        compose.onNodeWithTag("detail_apply").performClick()
        compose.onNodeWithText(text(R.string.apply_title)).assertIsDisplayed()
        listOf(R.string.target_home_description, R.string.target_lock_description, R.string.target_both_description)
            .forEach { compose.onNodeWithContentDescription(text(it)).assertIsDisplayed().assertIsEnabled() }
        compose.onNodeWithTag("apply_confirm").assertIsEnabled()
        capture("03-apply-preview-system-light")
        compose.onNodeWithText(text(R.string.cancel)).performClick()
        compose.onNodeWithContentDescription(text(R.string.back)).performClick()

        compose.onNodeWithTag("nav_collection").performClick().assertIsSelected()
        compose.onNodeWithText(text(R.string.collection_heading)).assertIsDisplayed()
        val first = firstRegularScene()
        compose.onNodeWithTag("scene_${first.id}").assertIsDisplayed()
        awaitArtwork(first)
        capture("04-collection-system-light")

        compose.onNodeWithTag("collection_search").performTextReplacement(first.title)
        compose.onNodeWithTag("scene_${first.id}").assertIsDisplayed()
        compose.onNodeWithTag("collection_search").performTextReplacement("__yoru_instrumentation_no_match__")
        compose.onNodeWithText(text(R.string.no_matches_title)).assertIsDisplayed()
        compose.onNodeWithTag("collection_search").performTextClearance()
        compose.onNodeWithTag("scene_${first.id}").assertIsDisplayed()

        compose.onNodeWithTag("nav_settings").performClick().assertIsSelected()
        hideKeyboard()
        compose.onNodeWithText(text(R.string.settings_heading)).assertIsDisplayed()
        compose.onNodeWithTag("rotation_switch").performScrollTo().assertIsDisplayed().assertIsEnabled()
        capture("05-settings-system-light")
        if (Build.VERSION.SDK_INT >= 34) {
            compose.onNodeWithText(text(R.string.open_wallpaper_picker)).performScrollTo().assertIsEnabled()
        } else {
            compose.onNodeWithTag("legacy_rotation_guidance").performScrollTo().assertIsDisplayed()
            compose.onNodeWithTag("legacy_static_setup").performScrollTo().assertIsEnabled().performClick()
            compose.onNodeWithTag("nav_collection").assertIsSelected()
            compose.onNodeWithText(text(R.string.collection_heading)).assertIsDisplayed()
            compose.onNodeWithTag("nav_settings").performClick().assertIsSelected()
            compose.onNodeWithText(text(R.string.live_requires_android14)).performScrollTo().assertIsDisplayed()
            assertTrue("Legacy live setup must not offer an unsupported picker action",
                compose.onAllNodesWithText(text(R.string.open_wallpaper_picker)).fetchSemanticsNodes().isEmpty())
        }
        compose.onNodeWithText(text(R.string.privacy_title)).performScrollTo().performClick()
        compose.onNodeWithText(text(R.string.privacy_body)).assertIsDisplayed()
        capture("06-privacy-system-light")
        compose.onNodeWithTag("privacy_policy_open").performScrollTo().assertIsDisplayed().performClick()
        val policy = assertFullPrivacyPolicyLoaded()
        compose.onNodeWithText("Orihon Yoru Privacy Policy", useUnmergedTree = true).assertIsDisplayed()
        capture("06b-full-privacy-policy-system-light")
        File(screenshotDirectory(), "privacy-policy-portrait.json").writeText(
            deviceEvidence().put("policy", policy).put("full_policy_loaded", true)
                .put("title_visible", true).put("external_service_opened", false).toString(2),
        )
        compose.onNodeWithText(text(R.string.close)).performClick()
        assertFixedDarkThemeInLightSystem()
    }

    @Test
    fun savedArtworkAndDestinationSurviveActivityRecreation() {
        enterYoru()
        // Changing an active daily destination may apply a wallpaper. The non-mutating
        // preference test therefore leaves an existing active rotation untouched.
        assumeFalse("Run this preference test with daily rotation disabled", repository.state.value.autoRotation)
        val scene = firstRegularScene()
        val originalFavorite = scene.id in repository.state.value.favorites
        val originalTarget = repository.state.value.target
        val chosenTarget = if (originalTarget == WallpaperTarget.HOME) WallpaperTarget.LOCK else WallpaperTarget.HOME

        try {
            openScene(scene)
            detailFavorite(scene, originalFavorite).performClick()
            compose.waitUntil(TIMEOUT) { (scene.id in repository.state.value.favorites) != originalFavorite }
            detailFavorite(scene, !originalFavorite).assertIsEnabled()
            compose.onNodeWithContentDescription(text(R.string.back)).performClick()

            compose.onNodeWithTag("nav_settings").performClick()
            compose.onNodeWithContentDescription(targetDescription(chosenTarget)).performScrollTo().performClick()
            compose.waitUntil(TIMEOUT) { repository.state.value.target == chosenTarget }
            compose.onNodeWithContentDescription(targetDescription(chosenTarget)).assertIsSelected()

            compose.activityRule.scenario.recreate()
            awaitTag("nav_settings")
            compose.onNodeWithTag("nav_settings").assertIsSelected()
            compose.onNodeWithContentDescription(targetDescription(chosenTarget)).assertIsSelected()
            compose.onNodeWithTag("rotation_switch").assertIsOff()
            assertFalse("Onboarding must stay completed after recreation", hasTag("welcome_enter"))

            openScene(scene)
            detailFavorite(scene, !originalFavorite).assertIsEnabled()
        } finally {
            // Restore preferences through production APIs even if a UI assertion fails.
            runBlocking {
                if ((scene.id in repository.state.value.favorites) != originalFavorite) {
                    repository.toggleFavorite(scene.id).getOrThrow()
                }
                if (repository.state.value.target != originalTarget) repository.setTarget(originalTarget).getOrThrow()
            }
        }
    }

    @Test
    fun acceptedWallpaperApplyCommitsTheActualPlatformId() {
        assumeTrue("Wallpaper mutation requires explicit disposable-device opt-in",
            InstrumentationRegistry.getArguments().getString("yoruIsolatedDevice") == "true")
        assumeTrue("Wallpaper mutation is restricted to an Android emulator", isEmulator())
        enterYoru()
        val manager = WallpaperManager.getInstance(context)
        assertTrue("The isolated emulator must support wallpapers", manager.isWallpaperSupported)
        assertTrue("The isolated emulator must allow wallpaper changes", manager.isSetWallpaperAllowed)
        val originalTarget = repository.state.value.target
        val originalAutoRotation = repository.state.value.autoRotation
        val scene = firstRegularScene()

        try {
            if (originalAutoRotation) runBlocking { repository.setRotationEnabled(false).getOrThrow() }
            val beforePayload = JSONObject(JSONObject(File(context.filesDir, "yoru-history.json").readText()).getString("payload"))
            openScene(scene)
            compose.onNodeWithTag("detail_apply").performClick()
            compose.onNodeWithContentDescription(text(R.string.target_home_description)).performClick().assertIsSelected()
            val beforeId = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            val started = SystemClock.elapsedRealtime()
            compose.onNodeWithTag("apply_confirm").performClick()
            compose.waitUntil(APPLY_TIMEOUT) {
                val state = repository.state.value
                state.currentIsManual && state.currentScene?.id == scene.id && isApplyDialogDismissed() &&
                    manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM).let { it > 0 && it != beforeId }
            }
            val elapsed = SystemClock.elapsedRealtime() - started
            val afterId = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            assertNotEquals("Android must assign the accepted image a new ID", beforeId, afterId)
            assertTrue(afterId > 0)
            assertTrue(WallpaperActions.stillOwns(context, mapOf("home" to afterId)))
            assertFalse(WallpaperActions.stillOwns(context, mapOf("home" to beforeId)))

            // Compare the app's durable ownership record with OS metadata; never read
            // the device's pre-existing wallpaper pixels or request storage access.
            val envelope = JSONObject(File(context.filesDir, "yoru-history.json").readText())
            val saved = JSONObject(envelope.getString("payload"))
            assertEquals(scene.id, saved.getInt("last_applied"))
            assertEquals("HOME", saved.getString("last_target"))
            assertEquals(afterId, saved.getJSONObject("wallpaper_ids").getInt("home"))
            assertEquals("A manual choice must not consume annual daily history",
                beforePayload.getJSONObject("years").toString(), saved.getJSONObject("years").toString())
            assertEquals("A manual choice must not consume the collection cycle",
                beforePayload.getJSONObject("cycle").toString(), saved.getJSONObject("cycle").toString())
            assertFalse("A confirmed apply must clear its journal",
                File(context.filesDir, "yoru-pending-apply.json").exists())

            compose.onNodeWithTag("nav_tonight").performClick().assertIsSelected()
            compose.onNodeWithTag("tonight_artwork").assertIsDisplayed()
            awaitArtwork(scene)
            awaitSuccessFeedback(WallpaperTarget.HOME, "after_apply")
            capture("07-after-real-wallpaper-apply")
            File(screenshotDirectory(), "wallpaper-apply.json").writeText(
                deviceEvidence().put("scene_id", scene.id).put("surface", "HOME")
                    .put("before_wallpaper_id", beforeId).put("after_wallpaper_id", afterId)
                    .put("persisted_wallpaper_id", saved.getJSONObject("wallpaper_ids").getInt("home"))
                    .put("observed_apply_elapsed_ms", elapsed)
                    .put("measurement_note", "Single emulator UI-to-persist observation, not a benchmark")
                    .put("existing_wallpaper_pixels_read", false).toString(2),
            )
        } finally {
            runBlocking {
                if (repository.state.value.target != originalTarget) repository.setTarget(originalTarget).getOrThrow()
                if (repository.state.value.autoRotation != originalAutoRotation) {
                    repository.setRotationEnabled(originalAutoRotation).getOrThrow()
                }
            }
        }
    }

    @Test
    fun dailyApplyCommitsBothHistoriesAndSameDayReapplyDoesNotDrawAgain() {
        assumeTrue("Wallpaper mutation requires explicit disposable-device opt-in",
            InstrumentationRegistry.getArguments().getString("yoruIsolatedDevice") == "true")
        assumeTrue("Wallpaper mutation is restricted to an Android emulator", isEmulator())
        enterYoru()
        val originalTarget = repository.state.value.target
        val originalAutoRotation = repository.state.value.autoRotation
        fun payload(): JSONObject = JSONObject(JSONObject(File(context.filesDir, "yoru-history.json").readText()).getString("payload"))
        try {
            runBlocking {
                repository.setRotationEnabled(false).getOrThrow()
                repository.setTarget(WallpaperTarget.HOME).getOrThrow()
                // Establish this test's own confirmed static ownership before
                // the daily baseline; a manual choice consumes neither history.
                repository.applyScene(firstRegularScene().id, WallpaperTarget.HOME).getOrThrow()
            }
            val date = LocalDate.now()
            val before = payload()
            runBlocking { repository.applyToday().getOrThrow() }
            val after = payload()
            val annual = after.getJSONObject("years").getJSONObject(date.year.toString())
            val cycle = after.getJSONObject("cycle")
            val selected = annual.getInt("scene")
            assertEquals(date.toString(), annual.getString("date"))
            assertEquals(selected, after.getInt("last_applied"))
            assertEquals(selected, cycle.getInt("scene"))
            val used = annual.getJSONArray("used")
            assertTrue((0 until used.length()).any { used.getInt(it) == selected })
            val cycleUsed = cycle.getJSONArray("used")
            assertTrue((0 until cycleUsed.length()).any { cycleUsed.getInt(it) == selected })
            val manager = WallpaperManager.getInstance(context)
            assertEquals(manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM),
                after.getJSONObject("wallpaper_ids").getInt("home"))
            assertFalse(File(context.filesDir, "yoru-pending-apply.json").exists())
            runBlocking { repository.applyToday().getOrThrow() }
            val repeated = payload()
            assertEquals(after.getJSONObject("years").toString(), repeated.getJSONObject("years").toString())
            assertEquals(cycle.toString(), repeated.getJSONObject("cycle").toString())
            File(screenshotDirectory(), "daily-rotation-cycle.json").writeText(deviceEvidence()
                .put("date", date.toString()).put("scene_id", selected)
                .put("annual_used_before", before.getJSONObject("years").optJSONObject(date.year.toString())?.getJSONArray("used")?.length() ?: 0)
                .put("annual_used_after", used.length()).put("cycle_generation", cycle.getString("generation"))
                .put("cycle_used_after", cycleUsed.length()).put("same_day_reapply_histories_unchanged", true)
                .put("actual_home_wallpaper_id_verified", true).toString(2))
        } finally {
            runBlocking {
                if (repository.state.value.target != originalTarget) repository.setTarget(originalTarget).getOrThrow()
                if (repository.state.value.autoRotation != originalAutoRotation) repository.setRotationEnabled(originalAutoRotation).getOrThrow()
            }
        }
    }

    @Test
    fun ordinaryRotationWorkerSchedulesAndCompletesWithoutUnusedPermissions() {
        assumeTrue("Scheduler mutation requires explicit disposable-device opt-in",
            InstrumentationRegistry.getArguments().getString("yoruIsolatedDevice") == "true")
        assumeTrue("Scheduler mutation is restricted to an Android emulator", isEmulator())
        enterYoru()
        assertFalse("This scheduler check must not change the device wallpaper", repository.state.value.autoRotation)
        assertFalse("Disabled daily rotation must not schedule background wallpaper changes",
            runBlocking { repository.schedulingRequired() })

        @Suppress("DEPRECATION")
        val packageInfo = context.packageManager.getPackageInfo(context.packageName,
            PackageManager.GET_PERMISSIONS or PackageManager.GET_SERVICES)
        val requestedPermissions = packageInfo.requestedPermissions.orEmpty().toSet()
        for (permission in listOf("android.permission.FOREGROUND_SERVICE", "android.permission.ACCESS_NETWORK_STATE")) {
            assertFalse("The installed app must not request $permission", permission in requestedPermissions)
        }
        assertFalse("The unused foreground service must not remain in the installed manifest",
            packageInfo.services.orEmpty().any { it.name == "androidx.work.impl.foreground.SystemForegroundService" })
        assertTrue("The actual JobScheduler service must remain enabled",
            packageInfo.services.orEmpty().any {
                it.name == "androidx.work.impl.background.systemjob.SystemJobService" && it.enabled
            })

        val manager = WorkManager.getInstance(context)
        val platformScheduler = requireNotNull(context.getSystemService(JobScheduler::class.java))
        // This namespace and work-ID extra are verified against the pinned WorkManager
        // 2.12.0 sources. Inspecting a pending OS job proves enqueue reached JobScheduler;
        // foreground GreedyScheduler completion alone would not exercise its permission check.
        val scheduler = if (Build.VERSION.SDK_INT >= 34) {
            platformScheduler.forNamespace("androidx.work.systemjobscheduler")
        } else platformScheduler
        val request = OneTimeWorkRequestBuilder<RotationWorker>()
            .setInitialDelay(15, TimeUnit.SECONDS)
            .addTag("yoru.instrumentation.ordinary-worker")
            .build()
        val history = File(context.filesDir, "yoru-history.json")
        val historyBefore = history.readText()
        val wallpaper = WallpaperManager.getInstance(context)
        val homeBefore = wallpaper.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        val lockBefore = wallpaper.getWallpaperId(WallpaperManager.FLAG_LOCK)
        val started = SystemClock.elapsedRealtime()
        var observedJob: JobInfo? = null

        try {
            manager.enqueue(request).result.get(20, TimeUnit.SECONDS)
            compose.waitUntil(TIMEOUT) {
                observedJob = scheduler.allPendingJobs.firstOrNull {
                    it.extras.getString("EXTRA_WORK_SPEC_ID") == request.id.toString()
                }
                observedJob != null
            }
            val job = requireNotNull(observedJob)
            assertEquals("androidx.work.impl.background.systemjob.SystemJobService", job.service.className)
            if (Build.VERSION.SDK_INT >= 28) assertTrue("Ordinary work must not require a network", job.requiredNetwork == null)
            if (Build.VERSION.SDK_INT >= 31) assertFalse("Ordinary work must not be expedited", job.isExpedited)

            val finished = runBlocking {
                withTimeout(60_000L) {
                    manager.getWorkInfoByIdFlow(request.id).first { it?.state?.isFinished == true }
                }
            }
            assertEquals("The production worker must finish without a platform permission failure",
                WorkInfo.State.SUCCEEDED, requireNotNull(finished).state)
            assertEquals("Disabled rotation must not consume an annual draw or rewrite history", historyBefore, history.readText())
            assertEquals(homeBefore, wallpaper.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
            assertEquals(lockBefore, wallpaper.getWallpaperId(WallpaperManager.FLAG_LOCK))
            assertFalse("The disabled ordinary worker must leave no pending wallpaper transaction",
                File(context.filesDir, "yoru-pending-apply.json").exists())

            File(screenshotDirectory(), "ordinary-worker.json").writeText(
                deviceEvidence().put("worker", RotationWorker::class.java.name)
                    .put("work_id", request.id.toString()).put("observed_platform_job_id", job.id)
                    .put("state", finished.state.name).put("run_attempt_count", finished.runAttemptCount)
                    .put("requested_permissions", JSONArray(requestedPermissions.sorted()))
                    .put("history_unchanged", true).put("wallpaper_ids_unchanged", true)
                    .put("observed_enqueue_to_completion_ms", SystemClock.elapsedRealtime() - started)
                    .put("scope", "OS accepted an unconstrained ordinary job and the real RotationWorker completed; foreground execution is allowed. This is not an exact-time or Doze guarantee.")
                    .toString(2),
            )
        } finally {
            // Cancel only this disposable test request; do not clear product work/history.
            manager.cancelWorkById(request.id).result.get(20, TimeUnit.SECONDS)
        }
    }

    @Test
    fun lockAndBothApplicationsCommitTheActualSurfaceIds() {
        assumeTrue("Wallpaper mutation requires explicit disposable-device opt-in",
            InstrumentationRegistry.getArguments().getString("yoruIsolatedDevice") == "true")
        assumeTrue("Wallpaper mutation is restricted to an Android emulator", isEmulator())
        enterYoru()
        val manager = WallpaperManager.getInstance(context)
        assertTrue(manager.isWallpaperSupported)
        assertTrue(manager.isSetWallpaperAllowed)
        val originalTarget = repository.state.value.target
        val originalAutoRotation = repository.state.value.autoRotation
        val scene = firstRegularScene()
        val observations = JSONArray()

        try {
            if (originalAutoRotation) runBlocking { repository.setRotationEnabled(false).getOrThrow() }
            for (target in listOf(WallpaperTarget.LOCK, WallpaperTarget.BOTH)) {
                openScene(scene)
                compose.onNodeWithTag("detail_apply").performClick()
                compose.onNodeWithContentDescription(targetDescription(target)).performClick().assertIsSelected()
                val homeBefore = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
                val lockBefore = manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
                compose.onNodeWithTag("apply_confirm").performClick()
                compose.waitUntil(APPLY_TIMEOUT) {
                    val state = repository.state.value
                    val changed = when (target) {
                        WallpaperTarget.LOCK -> manager.getWallpaperId(WallpaperManager.FLAG_LOCK).let {
                            it > 0 && it != lockBefore
                        }
                        else -> manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM).let {
                            it > 0 && it != homeBefore
                        }
                    }
                    state.currentIsManual && state.currentScene?.id == scene.id &&
                        isApplyDialogDismissed() && changed
                }
                val homeAfter = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
                val lockAfter = manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
                val saved = JSONObject(JSONObject(File(context.filesDir, "yoru-history.json").readText()).getString("payload"))
                val ownership = saved.getJSONObject("wallpaper_ids")
                assertEquals(scene.id, saved.getInt("last_applied"))
                assertEquals(target.name, saved.getString("last_target"))
                assertEquals("The durable lock ID must be the actual Android metadata", lockAfter, ownership.getInt("lock"))
                if (target == WallpaperTarget.LOCK) {
                    assertEquals("Applying only to Lock must preserve the existing Home wallpaper", homeBefore, homeAfter)
                    assertTrue("Android must confirm an independent lock image", lockAfter > 0)
                    assertNotEquals(lockBefore, lockAfter)
                    assertTrue(WallpaperActions.stillOwns(context, mapOf("lock" to lockAfter)))
                } else {
                    assertTrue(homeAfter > 0)
                    assertNotEquals(homeBefore, homeAfter)
                    assertNotEquals("Both must replace the preceding independent lock image", lockBefore, lockAfter)
                    // Android may represent a shared Home/Lock image with a negative lock
                    // ID. Preserve the OS representation; do not invent a positive ID.
                    assertEquals(homeAfter, ownership.getInt("home"))
                    assertTrue(WallpaperActions.stillOwns(context, mapOf("home" to homeAfter, "lock" to lockAfter)))
                }
                assertFalse("A confirmed apply must clear its journal",
                    File(context.filesDir, "yoru-pending-apply.json").exists())
                observations.put(JSONObject().put("surface", target.name).put("scene_id", scene.id)
                    .put("home_before", homeBefore).put("home_after", homeAfter)
                    .put("lock_before", lockBefore).put("lock_after", lockAfter)
                    .put("persisted_ownership", ownership))
                // Persist each accepted result before the next mutation begins.
                File(screenshotDirectory(), "wallpaper-destinations.json").writeText(
                    deviceEvidence().put("applications", observations)
                        .put("existing_wallpaper_pixels_read", false)
                        .put("scope", "Actual static LOCK then BOTH application on an explicitly disposable emulator; no physical-device or OEM claim.")
                        .toString(2),
                )
                compose.onNodeWithTag("nav_tonight").performClick().assertIsSelected()
                awaitArtwork(scene)
                awaitSuccessFeedback(target,
                    if (target == WallpaperTarget.LOCK) "before_explicit_recreation" else "after_apply")
                if (target == WallpaperTarget.LOCK) {
                    // Observe a real message before testing its saved-state restoration.
                    // Keep this controlled recreation separate from HOME's OS overlay update.
                    compose.activityRule.scenario.recreate()
                    awaitTag("nav_tonight")
                    compose.onNodeWithTag("nav_tonight").assertIsSelected()
                    awaitArtwork(scene)
                    awaitSuccessFeedback(target, "after_explicit_recreation")
                }
                capture(if (target == WallpaperTarget.LOCK) "08-after-lock-apply" else "09-after-both-apply")
            }
        } finally {
            runBlocking {
                if (repository.state.value.target != originalTarget) repository.setTarget(originalTarget).getOrThrow()
                if (repository.state.value.autoRotation != originalAutoRotation) {
                    repository.setRotationEnabled(originalAutoRotation).getOrThrow()
                }
            }
        }
    }

    @Test
    fun largeTextAndShortLandscapeKeepControlsReachable() {
        assumeTrue("Device configuration changes require explicit disposable-device opt-in",
            InstrumentationRegistry.getArguments().getString("yoruIsolatedDevice") == "true")
        assumeTrue("Device configuration changes are restricted to an Android emulator", isEmulator())
        enterYoru()
        val originalFontSetting = Settings.System.getString(context.contentResolver, Settings.System.FONT_SCALE)
        val originalFontValue = originalFontSetting?.let { value ->
            requireNotNull(value.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f }) {
                "The existing font-scale setting must be safely restorable"
            }
        }
        val originalFontScale = compose.activity.resources.configuration.fontScale
        val originalOrientation = compose.activity.resources.configuration.orientation
        val originalRequestedOrientation = compose.activity.requestedOrientation
        val probe = LayoutTestProbe(context)
        layoutProbe = probe
        var completed = false
        var primaryFailure: Throwable? = null

        try {
            // Serialize the two actual configuration changes. Native lifecycle/draw
            // readiness must precede Compose synchronization against the new root.
            probe.phase("font_change:start")
            runShell("settings put system font_scale 2.0")
            probe.awaitConfiguration(2f, originalOrientation, "font_change")
            probe.requestOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            val landscape = probe.awaitConfiguration(2f, Configuration.ORIENTATION_LANDSCAPE, "landscape")
            probe.phase("configuration_ready")
            assertTrue("This case must exercise a short landscape viewport",
                landscape.configuration.screenHeightDp < 480)
            probe.phase("compose_ready:start")
            awaitTag("nav_tonight")
            assertFixedDarkThemeInLightSystem()
            probe.phase("compose_ready:complete")
            val scene = currentVisibleScene()

            scrollIntoView(compose.onNodeWithTag("tonight_apply"), "Tonight Apply")
            assertFullyVisible("tonight_apply")
            captureLayout("10-tonight-large-type-landscape")
            scrollIntoView(compose.onNodeWithTag("tonight_artwork"), "Tonight artwork").performClick()
            awaitArtwork(scene)
            assertFullyVisible("detail_apply")
            assertCompleteDetailPortrait(scene)
            captureLayout("11-detail-large-type-landscape")

            compose.onNodeWithTag("detail_apply").performClick()
            awaitTag("apply_confirm")
            // Capture first so a real clipping/reachability failure remains reviewable.
            captureLayout("12-apply-large-type-landscape")
            // The confirmation must not precede a visible destination decision.
            // Check the initial viewport before any reachability scroll or selection.
            assertFullyVisible("apply_confirm")
            for (target in WallpaperTarget.entries) {
                assertFullyVisible(compose.onNodeWithContentDescription(targetDescription(target)),
                    "Initial apply ${target.name} destination")
            }
            compose.onNodeWithContentDescription(targetDescription(repository.state.value.target)).assertIsSelected()
            for (target in WallpaperTarget.entries) {
                val choice = compose.onNodeWithContentDescription(targetDescription(target))
                requireReachable(choice, "Apply ${target.name}")
                choice.assertIsEnabled().performClick().assertIsSelected()
            }
            captureLayout("12b-apply-destinations-large-type-landscape")
            requireReachable(compose.onNodeWithTag("apply_confirm"), "Apply confirmation")
            compose.onNodeWithTag("apply_confirm").assertIsEnabled()
            val cancel = compose.onNodeWithText(text(R.string.cancel))
            requireReachable(cancel, "Apply cancellation")
            cancel.performClick()
            compose.onNodeWithContentDescription(text(R.string.back)).performClick()

            compose.onNodeWithTag("nav_collection").performClick().assertIsSelected()
            scrollIntoView(compose.onNodeWithTag("collection_search"), "Collection search")
            assertFullyVisible("collection_search")
            val themes = compose.onNodeWithText(text(R.string.all_themes))
            requireReachable(themes, "Collection category chooser")
            themes.performClick()
            val category = compose.onNodeWithText(firstRegularScene().category)
            requireReachable(category, "Collection category menu item")
            category.performClick()
            requireReachable(compose.onNodeWithText(text(R.string.saved_only)), "Saved filter")
            captureLayout("13-collection-large-type-landscape")

            compose.onNodeWithTag("nav_settings").performClick().assertIsSelected()
            scrollIntoView(compose.onNodeWithTag("rotation_switch"), "Rotation switch")
            assertFullyVisible("rotation_switch")
            for (target in WallpaperTarget.entries) {
                val choice = compose.onNodeWithContentDescription(targetDescription(target))
                requireReachable(choice, "Settings ${target.name}")
                choice.assertIsEnabled()
            }
            captureLayout("14-settings-large-type-landscape")

            scrollIntoView(compose.onNodeWithText(text(R.string.privacy_title)), "Privacy settings entry").performClick()
            awaitTag("privacy_policy_open")
            val openPolicy = compose.onNodeWithTag("privacy_policy_open")
            requireReachable(openPolicy, "Full privacy policy entry")
            openPolicy.assertIsEnabled().performClick()
            val policy = assertFullPrivacyPolicyLoaded()
            val retention = compose.onNodeWithText("Retention and deletion", useUnmergedTree = true)
            scrollIntoView(retention, "Policy retention heading")
            assertFullyVisible(retention, "Policy retention heading")
            captureLayout("15-policy-retention-large-type-landscape")
            val contact = compose.onNodeWithText("Changes and contact", useUnmergedTree = true)
            scrollIntoView(contact, "Policy contact heading")
            assertFullyVisible(contact, "Policy contact heading")
            val support = compose.onNodeWithTag("privacy_policy_support")
            requireReachable(support, "Policy support button")
            support.assertIsEnabled().assertHasClickAction()
            assertEquals("Support must retain accessible button semantics", Role.Button,
                support.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role))
            val closePolicy = compose.onNodeWithText(text(R.string.close))
            requireReachable(closePolicy, "Policy Close action")
            captureLayout("16-policy-final-controls-large-type-landscape")
            File(screenshotDirectory(), "privacy-policy-large-type.json").writeText(
                deviceEvidence().put("policy", policy)
                    .put("final_section_headings_reached", JSONArray(listOf("Retention and deletion", "Changes and contact")))
                    .put("support_button_visible_enabled_clickable", true)
                    .put("external_service_opened", false)
                    .put("scope", "Actual native policy loading, final-section scrolling and button semantics; no external contact or TalkBack claim.")
                    .toString(2),
            )
            // Verify reachability and semantics without opening the external tracker.
            closePolicy.performClick()
            completed = true
            probe.phase("layout_assertions_completed")
        } catch (failure: Throwable) {
            primaryFailure = failure
            probe.failure(failure)
            throw failure
        } finally {
            val restoration = JSONObject().put("schema_version", 1)
                .put("original_font_setting", originalFontSetting ?: JSONObject.NULL)
                .put("original_requested_orientation", originalRequestedOrientation)
                .put("original_orientation", originalOrientation)
                .put("layout_assertions_completed", completed).put("restoration_completed", false)
                .put("scope", "Actual font and orientation restoration is recorded separately from layout assertions; no TalkBack or error-state claim.")
            val restorationFile = File(screenshotDirectory(), "configuration-restoration.json")
            restorationFile.writeText(restoration.toString(2))
            try {
                probe.phase("restore_font:start")
                // On API26, deleting the setting while the effective scale changes
                // asks ActivityManager to persist the new default configuration and
                // can recreate the row. Restore the effective value first, then
                // remove an originally absent row after the configuration is stable.
                runShell("settings put system font_scale ${originalFontValue ?: originalFontScale}")
                probe.awaitConfiguration(originalFontScale, null, "restore_font")
                probe.requestOrientation(originalRequestedOrientation)
                var restored = probe.awaitConfiguration(originalFontScale, originalOrientation, "restore_orientation")
                if (originalFontValue == null) {
                    runShell("settings delete system font_scale")
                    restored = probe.awaitConfiguration(originalFontScale, originalOrientation, "restore_absent_font_setting")
                }
                val restoredSetting = Settings.System.getString(context.contentResolver, Settings.System.FONT_SCALE)
                restoration.put("restored_font_setting", restoredSetting ?: JSONObject.NULL)
                    .put("restored_frame", restored.json()).put("device_after_restoration", deviceEvidence())
                if (originalFontValue == null) assertTrue("The initially absent setting must be removed", restoredSetting == null)
                else assertEquals(originalFontValue, requireNotNull(restoredSetting).toFloat(), .001f)
                assertEquals(originalRequestedOrientation, restored.requestedOrientation)
                assertEquals(originalFontScale, restored.configuration.fontScale, .01f)
                restoration.put("restoration_completed", true)
                probe.phase("restoration_completed")
            } catch (failure: Throwable) {
                restoration.put("restoration_failure", failure.stackTraceToString())
                probe.failure(failure)
                if (primaryFailure == null) throw failure else primaryFailure.addSuppressed(failure)
            } finally {
                restorationFile.writeText(restoration.toString(2))
                layoutProbe = null
                probe.close()
            }
        }
    }

    private fun enterYoru(captureWelcome: Boolean = true) {
        compose.waitUntil(TIMEOUT) { !repository.state.value.loading }
        assertFalse("The installed catalogue and durable state must load", repository.state.value.stateCorrupt)
        compose.waitUntil(TIMEOUT) { hasTag("welcome_enter") || hasTag("nav_tonight") }
        if (hasTag("welcome_enter")) {
            // The onboarding default must not silently enable automatic wallpaper changes.
            compose.onNodeWithContentDescription(text(R.string.welcome_rotation)).assertIsOff()
            if (Build.VERSION.SDK_INT < 34) {
                compose.onNodeWithContentDescription(text(R.string.welcome_rotation)).assertIsNotEnabled()
                compose.onNodeWithText(text(R.string.welcome_static_setup)).assertIsDisplayed()
            }
            if (captureWelcome) {
                currentVisibleScene().let(::awaitArtwork)
                capture("00-welcome-system-light")
            }
            assertInitialActionVisible("welcome_enter")
            compose.onNodeWithTag("welcome_enter").performScrollTo().performClick()
        }
        awaitTag("nav_tonight")
        compose.onNodeWithTag("nav_tonight").performClick()
        compose.waitUntil(TIMEOUT) { repository.state.value.welcomed }
        assertTrue("Device smoke tests require at least one actual available artwork",
            repository.state.value.scenes.any { it.available && !it.leapDayOnly })
    }

    private fun openScene(scene: YoruScene) {
        compose.onNodeWithTag("nav_collection").performClick()
        compose.onNodeWithTag("scene_${scene.id}").assertIsDisplayed().performClick()
        compose.onNodeWithTag("scene_detail").assertIsDisplayed()
        awaitArtwork(scene)
    }

    private fun currentVisibleScene(): YoruScene = repository.state.value.currentScene?.takeIf { it.available }
        ?: firstRegularScene()

    private fun firstRegularScene(): YoruScene = requireNotNull(
        repository.state.value.scenes.firstOrNull { it.available && !it.leapDayOnly },
    ) { "No real regular artwork was packaged" }

    private fun awaitArtwork(scene: YoruScene) {
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodesWithContentDescription(scene.title, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() &&
                compose.onAllNodesWithText(text(R.string.artwork_loading), useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
        }
        assertTrue("Displayed artwork must decode successfully",
            compose.onAllNodesWithText(text(R.string.artwork_load_error), useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    private fun assertInitialActionVisible(tag: String) {
        val configuration = context.resources.configuration
        // Compact/landscape windows and enlarged type deliberately permit scrolling.
        // The standard portrait baseline must show its primary action without a scroll.
        if (configuration.orientation == Configuration.ORIENTATION_PORTRAIT &&
            configuration.fontScale <= 1.05f && configuration.screenWidthDp >= 360 &&
            configuration.screenHeightDp >= 640) {
            val node = assertFullyVisible(tag)
            if (tag == "tonight_apply") {
                val navigation = compose.onNodeWithTag("nav_tonight").fetchSemanticsNode().boundsInRoot
                assertTrue("The primary action must remain above the bottom navigation",
                    node.boundsInRoot.bottom <= navigation.top + 1f)
            }
        }
    }

    private fun assertCompleteDetailPortrait(scene: YoruScene) {
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodes(
                hasContentDescription(scene.title) and hasAnyAncestor(hasTestTag("scene_detail_artwork")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isNotEmpty()
        }
        val node = assertFullyVisible("scene_detail_artwork")
        assertEquals("Initial detail framing must show the complete 9:20 portrait",
            9f / 20f, node.size.width.toFloat() / node.size.height.toFloat(), .005f)
    }

    private fun assertFullyVisible(tag: String): androidx.compose.ui.semantics.SemanticsNode {
        return assertFullyVisible(compose.onNodeWithTag(tag), tag)
    }

    private fun assertFullyVisible(interaction: SemanticsNodeInteraction, label: String): androidx.compose.ui.semantics.SemanticsNode {
        val node = interaction.assertIsDisplayed().fetchSemanticsNode()
        // SemanticsNode.size is unclipped; boundsInRoot includes ancestor clipping.
        // assertIsDisplayed alone also accepts the partial buttons seen in the baseline.
        assertTrue("$label must have a real layout size", node.size.width > 0 && node.size.height > 0)
        assertEquals("$label must not be clipped horizontally",
            node.size.width.toFloat(), node.boundsInRoot.width, 1f)
        assertEquals("$label must not be clipped vertically",
            node.size.height.toFloat(), node.boundsInRoot.height, 1f)
        return node
    }

    private fun requireReachable(interaction: SemanticsNodeInteraction, label: String) {
        val node = interaction.fetchSemanticsNode()
        if (abs(node.boundsInRoot.width - node.size.width) > 1f ||
            abs(node.boundsInRoot.height - node.size.height) > 1f) {
            // A clipped control must be reachable by an actual scrollable ancestor.
            // A non-scrollable, clipped dialog should fail rather than bypassing its UI.
            scrollIntoView(interaction, label)
        }
        assertFullyVisible(interaction, label)
    }

    /** Bound the test's scroll attempts and require actual movement, including rounding edges. */
    private fun scrollIntoView(interaction: SemanticsNodeInteraction, label: String): SemanticsNodeInteraction {
        val probe = requireNotNull(layoutProbe)
        probe.phase("scroll:$label:start")
        val deadline = SystemClock.uptimeMillis() + TIMEOUT
        fun fullyVisible(node: SemanticsNode): Boolean = node.size.width > 0 && node.size.height > 0 &&
            abs(node.boundsInRoot.width - node.size.width) <= 1f &&
            abs(node.boundsInRoot.height - node.size.height) <= 1f
        repeat(12) { attempt ->
            assertTrue("$label scroll exceeded its deadline", SystemClock.uptimeMillis() < deadline)
            val node = interaction.fetchSemanticsNode()
            if (fullyVisible(node)) {
                probe.phase("scroll:$label:complete", JSONObject().put("attempts", attempt))
                return interaction
            }
            val parent = generateSequence(node.parent) { it.parent }.firstOrNull {
                it.config.getOrNull(SemanticsActions.ScrollBy)?.action != null
            } ?: throw AssertionError("$label is clipped and has no scrollable ancestor")
            val viewport = parent.boundsInRoot
            assertTrue("$label is larger than its scroll viewport", node.size.width <= viewport.width + 1f &&
                node.size.height <= viewport.height + 1f)
            val position = node.positionInRoot
            var dx = when {
                position.x < viewport.left - 1f -> position.x - viewport.left
                position.x + node.size.width > viewport.right + 1f -> position.x + node.size.width - viewport.right
                else -> 0f
            }
            var dy = when {
                position.y < viewport.top - 1f -> position.y - viewport.top
                position.y + node.size.height > viewport.bottom + 1f -> position.y + node.size.height - viewport.bottom
                else -> 0f
            }
            val horizontal = parent.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange)
            val vertical = parent.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
            if (horizontal == null) dx = 0f
            else {
                if (horizontal.reverseScrolling) dx = -dx
                if (parent.layoutInfo.layoutDirection == LayoutDirection.Rtl) dx = -dx
            }
            if (vertical == null) dy = 0f else if (vertical.reverseScrolling) dy = -dy
            assertTrue("$label remains clipped without a supported scroll direction", abs(dx) > .01f || abs(dy) > .01f)
            probe.phase("scroll:$label:action", JSONObject().put("attempt", attempt + 1).put("dx", dx).put("dy", dy))
            val accepted = compose.runOnUiThread { parent.config[SemanticsActions.ScrollBy].action?.invoke(dx, dy) == true }
            assertTrue("$label scroll was rejected", accepted)
            val after = interaction.fetchSemanticsNode()
            if (fullyVisible(after)) {
                probe.phase("scroll:$label:complete", JSONObject().put("attempts", attempt + 1))
                return interaction
            }
            assertTrue("$label remains clipped and its scroll made no progress",
                abs(after.positionInRoot.x - position.x) > .5f || abs(after.positionInRoot.y - position.y) > .5f)
        }
        throw AssertionError("$label did not become fully visible within 12 scroll actions")
    }

    private fun assertFullPrivacyPolicyLoaded(): JSONObject {
        awaitTag("privacy_policy_content")
        val bytes = context.assets.open("privacy-policy.md").use { it.readBytes() }
        val policy = bytes.toString(Charsets.UTF_8).replace("\r\n", "\n").replace('\r', '\n')
        val title = "Orihon Yoru Privacy Policy"
        val sections = listOf("Information used on your device", "Android capabilities",
            "External links and purchases", "Retention and deletion", "Changes and contact")
        assertTrue("The installed document must be the complete Yoru policy", policy.startsWith("# $title\n"))
        compose.onNodeWithText(title, useUnmergedTree = true).assertExists()
        for (heading in sections) {
            assertTrue("The installed policy must contain $heading", "\n## $heading\n" in policy)
            compose.onNodeWithText(heading, useUnmergedTree = true).assertExists()
        }
        val supportUrl = text(R.string.support_url)
        assertTrue("The canonical contact mechanism must match the existing support destination",
            "($supportUrl)" in policy)
        compose.onNodeWithText(supportUrl, substring = true, useUnmergedTree = true).assertExists()
        assertTrue("Full policy loading must succeed",
            compose.onAllNodesWithText(text(R.string.privacy_policy_load_error)).fetchSemanticsNodes().isEmpty())
        return JSONObject().put("asset", "privacy-policy.md").put("bytes", bytes.size)
            .put("sha256", MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
            .put("section_headings", JSONArray(sections)).put("support_url", supportUrl)
    }

    private fun captureLayout(name: String) {
        requireNotNull(layoutProbe).phase("capture:$name:start")
        capture(name)
        requireNotNull(layoutProbe).phase("capture:$name:complete")
    }

    private fun runShell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }

    private fun assertFixedDarkThemeInLightSystem() {
        compose.runOnIdle {
            val activity = compose.activity
            assertEquals("CI must force system light mode before launching the app",
                Configuration.UI_MODE_NIGHT_NO, activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            assertEquals(NIGHT, activity.getColor(R.color.yoru_background))
            for (mode in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val configuration = Configuration(activity.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or mode
                }
                assertEquals("Resource palette must remain dark in both configurations", NIGHT,
                    activity.createConfigurationContext(configuration).getColor(R.color.yoru_background))
            }
            // The runtime navigation-bar flag exists on API26, but its theme XML
            // attribute was added in API27. Query only attributes supported by the
            // device; both actual runtime appearance assertions remain unconditional.
            val attributeIds = if (Build.VERSION.SDK_INT >= 27) {
                intArrayOf(android.R.attr.colorBackground, android.R.attr.windowLightStatusBar,
                    android.R.attr.windowLightNavigationBar)
            } else intArrayOf(android.R.attr.colorBackground, android.R.attr.windowLightStatusBar)
            val attributes = activity.obtainStyledAttributes(attributeIds)
            try {
                assertEquals(NIGHT, attributes.getColor(0, Color.WHITE))
                assertFalse(attributes.getBoolean(1, true))
                if (Build.VERSION.SDK_INT >= 27) assertFalse(attributes.getBoolean(2, true))
            } finally { attributes.recycle() }
            val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            assertFalse(controller.isAppearanceLightStatusBars)
            assertFalse(controller.isAppearanceLightNavigationBars)
        }
    }

    private fun hideKeyboard() {
        compose.runOnIdle {
            val activity = compose.activity
            activity.getSystemService(InputMethodManager::class.java)
                .hideSoftInputFromWindow(activity.window.decorView.windowToken, 0)
            activity.currentFocus?.clearFocus()
        }
        compose.waitUntil(TIMEOUT) {
            compose.runOnIdle {
                ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) != true
            }
        }
    }

    private fun capture(name: String) {
        compose.waitForIdle()
        // DeviceCapture forces current root windows to redraw and waits one display
        // frame before its UiAutomation capture. Compose semantics can be ready before
        // SurfaceFlinger presents that frame; fixed sleeps do not establish readiness.
        val bitmap = takeDeviceScreenshot()
        try {
            assertTrue("Display capture must have real device dimensions", bitmap.width >= 320 && bitmap.height >= 320)
            // App content has a quiet outer gutter. Sample both edges away from status/nav
            // bars, artwork and text to detect a real white surface under system light mode.
            var total = 0
            var dark = 0
            for (x in listOf((bitmap.width * .01).toInt(), (bitmap.width * .99).toInt())) {
                for (y in bitmap.height / 5 until bitmap.height * 4 / 5 step 8) {
                    total++
                    if (Color.luminance(bitmap.getPixel(x, y)) < .18f) dark++
                }
            }
            val file = File(screenshotDirectory(), "$name.png")
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            File(screenshotDirectory(), "$name.json").writeText(
                deviceEvidence().put("file", file.name).put("width", bitmap.width).put("height", bitmap.height)
                    .put("sha256", sha256(file)).put("capture", "AndroidX DeviceCapture / UiAutomation.takeScreenshot")
                    .put("dark_edge_samples", dark).put("total_edge_samples", total).toString(2),
            )
            assertTrue("Actual app surface must remain dark ($dark/$total edge samples)", dark >= total * .9)
        } finally { bitmap.recycle() }
    }

    private fun screenshotDirectory(): File = File(requireNotNull(context.getExternalFilesDir(null)), "screenshots")
        .also { check(it.isDirectory || it.mkdirs()) { "Unable to create screenshot output directory" } }

    private fun deviceEvidence() = JSONObject().put("api", Build.VERSION.SDK_INT)
        .put("model", Build.MODEL).put("fingerprint", Build.FINGERPRINT)
        .put("application_id", context.packageName).put("version", BuildConfig.VERSION_NAME)
        .put("ui_mode", compose.activity.resources.configuration.uiMode)
        .put("font_scale", compose.activity.resources.configuration.fontScale)
        .put("orientation", compose.activity.resources.configuration.orientation)
        .put("screen_width_dp", compose.activity.resources.configuration.screenWidthDp)
        .put("screen_height_dp", compose.activity.resources.configuration.screenHeightDp)
        .put("process_pss_kib", Debug.getPss())
        .put("managed_heap_used_bytes", Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory())
        .put("native_heap_allocated_bytes", Debug.getNativeHeapAllocatedSize())
        .put("memory_measurement_note", "Point-in-time instrumented emulator process; not a release performance profile")

    private fun sha256(file: File): String = MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        .joinToString("") { "%02x".format(it) }

    private fun awaitSuccessFeedback(target: WallpaperTarget, phase: String) {
        val expected = text(when (target) {
            WallpaperTarget.HOME -> R.string.wallpaper_set_home
            WallpaperTarget.LOCK -> R.string.wallpaper_set_lock
            WallpaperTarget.BOTH -> R.string.wallpaper_set_both
        })
        compose.waitUntil(TIMEOUT) {
            compose.onAllNodesWithText(expected)
                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        compose.onNodeWithText(expected).assertIsDisplayed()
        val feedback = assertFullyVisible("feedback_host").boundsInRoot
        val actions = assertFullyVisible("tonight_actions").boundsInRoot
        val navigation = compose.onNodeWithTag("nav_tonight").fetchSemanticsNode().boundsInRoot
        assertTrue("Success feedback must not cover the Set wallpaper or save controls",
            actions.bottom <= feedback.top + 1f)
        assertTrue("Success feedback must remain above bottom navigation",
            feedback.bottom <= navigation.top + 1f)
        val file = File(screenshotDirectory(), "wallpaper-feedback.json")
        val report = if (file.isFile) JSONObject(file.readText()) else deviceEvidence()
            .put("observations", JSONArray())
            .put("scope", "Exact success text was positively displayed with non-overlapping primary controls before capture or explicit recreation. " +
                "This does not measure replacement latency or prove that a prior queued message was interrupted immediately.")
        report.getJSONArray("observations").put(JSONObject().put("surface", target.name)
            .put("phase", phase).put("matched_displayed_text", expected)
            .put("feedback_bounds_in_root_px", JSONArray(listOf(feedback.left, feedback.top, feedback.right, feedback.bottom)))
            .put("primary_controls_bounds_in_root_px", JSONArray(listOf(actions.left, actions.top, actions.right, actions.bottom)))
            .put("navigation_bounds_in_root_px", JSONArray(listOf(navigation.left, navigation.top, navigation.right, navigation.bottom)))
            .put("observed_elapsed_realtime_ms", SystemClock.elapsedRealtime()))
        file.writeText(report.toString(2))
    }

    private fun hasTag(tag: String): Boolean = compose.onAllNodesWithTag(tag)
        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    private fun isApplyDialogDismissed(): Boolean {
        // Android's wallpaper-color overlay can recreate the Activity after an apply.
        // An empty hierarchy means "not ready", never successful modal dismissal.
        // Read the positive anchor and absent dialog from the same semantics snapshot.
        val tags = compose.onAllNodes(hasTestTag("nav_tonight") or hasTestTag("apply_confirm"))
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .mapNotNull { it.config.getOrNull(SemanticsProperties.TestTag) }
        return "nav_tonight" in tags && "apply_confirm" !in tags
    }

    private fun awaitTag(tag: String) = compose.waitUntil(TIMEOUT) { hasTag(tag) }
    private fun text(id: Int): String = context.getString(id)
    private fun detailFavorite(scene: YoruScene, saved: Boolean) = compose.onNode(
        hasContentDescription(favoriteLabel(scene, saved)) and hasAnyAncestor(hasTestTag("scene_detail")),
    )
    private fun favoriteLabel(scene: YoruScene, saved: Boolean): String =
        context.getString(if (saved) R.string.unsave_artwork else R.string.save_artwork, scene.title)
    private fun targetDescription(target: WallpaperTarget): String = text(when (target) {
        WallpaperTarget.HOME -> R.string.target_home_description
        WallpaperTarget.LOCK -> R.string.target_lock_description
        WallpaperTarget.BOTH -> R.string.target_both_description
    })

    private fun isEmulator(): Boolean = Build.FINGERPRINT.startsWith("generic") ||
        Build.FINGERPRINT.contains("emulator", ignoreCase = true) || Build.MODEL.contains("Emulator", ignoreCase = true) ||
        Build.PRODUCT.startsWith("sdk")

    private companion object {
        const val TIMEOUT = 20_000L
        const val APPLY_TIMEOUT = 45_000L
        val NIGHT = 0xFF0D1018.toInt()
    }
}
