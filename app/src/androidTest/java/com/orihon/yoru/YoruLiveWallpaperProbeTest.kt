package com.orihon.yoru

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.WallpaperManager
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.orihon.yoru.data.WallpaperTarget
import com.orihon.yoru.platform.RotationScheduler
import com.orihon.yoru.platform.WallpaperActions
import com.orihon.yoru.platform.YoruWallpaperService
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Separate, disposable API 36 scenario. The system picker installs the actual
 * component; no hidden setter, shell permission adoption, fake Engine, clock
 * fixture, direct render callback or history write is used.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class YoruLiveWallpaperProbeTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val automation get() = instrumentation.uiAutomation
    private val repository get() = (context.applicationContext as YoruApplication).repository
    private val manager get() = WallpaperManager.getInstance(context)
    private val component get() = ComponentName(context, YoruWallpaperService::class.java)
    private val history get() = File(context.filesDir, "yoru-history.json")
    private val evidence get() = File(context.getExternalFilesDir(null), "live-probe")
        .also { check(it.isDirectory || it.mkdirs()) }
    private val observations = JSONArray()
    private val surfaceObservations = JSONArray()
    private val activities = mutableListOf<Activity>()
    private var sceneA = -1
    private var sceneB = -1
    private var sceneC = -1

    @Test
    fun realPickerFramesHoldExcludedHomeAndOutsideReplacementPausesDailyWork() {
        requireIsolatedDevice()
        val oldFlags = automation.serviceInfo.flags
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        var complete = false
        try {
            await("The repository must load actual packaged artwork") { !repository.state.value.loading }
            assertFalse(repository.state.value.stateCorrupt)
            val initial = payload()
            assertEquals("Use a fresh emulator; never reset existing history for this probe", 0,
                initial.getJSONObject("years").length())
            assertEquals(0, initial.getJSONObject("cycle").getJSONArray("used").length())
            assertFalse(initial.getBoolean("auto"))
            assertEquals(0, initial.getJSONArray("live_owned").length())
            assertEquals(0, initial.getJSONObject("live_scenes").length())
            assertTrue(initial.isNull("live_request") && initial.isNull("pause_reason"))
            assertTrue(manager.isWallpaperSupported && manager.isSetWallpaperAllowed)

            val installed = repository.state.value.scenes.filter { it.available }
            assertTrue("Three distinct accepted artworks are required", installed.size >= 3)
            sceneA = requireNotNull(repository.state.value.currentScene).id
            sceneB = installed.first { it.id != sceneA }.id
            sceneC = installed.first { it.id != sceneA && it.id != sceneB }.id
            // Establish two independent surfaces through ordinary manual applies;
            // fresh emulator defaults do not guarantee a separate Lock record.
            runBlocking { repository.applyScene(sceneA, WallpaperTarget.LOCK).getOrThrow() }
            val staticLockId = manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
            assertTrue("Manual Lock setup must establish a positive platform identity", staticLockId > 0)
            assertEquals(staticLockId, payload().getJSONObject("wallpaper_ids").getInt("lock"))
            assertNotEquals(component, manager.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component)
            runBlocking {
                repository.setTarget(WallpaperTarget.HOME).getOrThrow()
                repository.applyScene(sceneB, WallpaperTarget.HOME).getOrThrow()
            }
            assertEquals("Manual Home setup must preserve the established Lock", staticLockId,
                manager.getWallpaperId(WallpaperManager.FLAG_LOCK))
            assertEquals(staticLockId, payload().getJSONObject("wallpaper_ids").getInt("lock"))
            assertDailyCount(0)
            val beforePicker = bytes()
            val staticHomeId = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            capture("01-before-picker")

            val activity = launchActivity()
            val previewRequestedAt = System.nanoTime()
            instrumentation.runOnMainSync { activity.startActivity(WallpaperActions.livePickerIntent(context)) }
            val setButton = awaitNode("The real AOSP live picker must expose its Set wallpaper button") {
                it.packageName?.toString() == PICKER &&
                    it.viewIdResourceName == "$PICKER:id/preview_attribution_pane_set_wallpaper_button" &&
                    it.isVisibleToUser && it.isEnabled
            }
            assertEquals(PICKER, automation.rootInActiveWindow?.packageName?.toString())
            awaitFreshPresentation("preview", previewRequestedAt)
            runBlocking { repository.refresh() }
            assertEquals(PICKER, automation.rootInActiveWindow?.packageName?.toString())
            assertEquals(staticHomeId, manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
            assertNotEquals(component, manager.wallpaperInfo?.component)
            capture("02-system-picker-preview")
            assertEquals("A picker preview must not rewrite history", sha256(beforePicker), sha256(bytes()))
            click(setButton)
            val pickerResources = context.packageManager.getResourcesForApplication(PICKER)
            val optionId = pickerResources.getIdentifier("which_wallpaper_option_home_screen", "string", PICKER)
            assertTrue("The observed picker must expose its source-defined Home option", optionId != 0)
            val homeLabel = pickerResources.getString(optionId)
            val homeOption = awaitNode("The system destination dialog must expose Home screen") {
                it.packageName?.toString() == PICKER && it.text?.toString() == homeLabel &&
                    it.isVisibleToUser && it.isEnabled
            }
            capture("03-system-picker-destination")
            click(homeOption)
            assertTrue(automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
            await("The actual live Home component must post the paused manual artwork") {
                val value = payload()
                manager.wallpaperInfo?.component == component &&
                    manager.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component != component &&
                    value.getJSONObject("live_scenes").optInt("home", -1) == sceneB &&
                    value.optInt("last_live", -1) == sceneB && !pendingTransaction()
            }
            awaitLauncher()
            assertDailyCount(0)
            assertEquals("Selecting live Home must preserve the established Lock", staticLockId,
                manager.getWallpaperId(WallpaperManager.FLAG_LOCK))
            assertEquals(staticLockId, payload().getJSONObject("wallpaper_ids").getInt("lock"))
            val liveHomeId = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
            assertTrue(liveHomeId > 0)
            assertTrue(payload().getJSONArray("live_owned").toStrings().contains("home"))
            assertServerHomeFlags(1)
            capture("04-live-home-posted")

            runBlocking { repository.applyScene(sceneC, WallpaperTarget.LOCK).getOrThrow() }
            assertEquals(sceneC, payload().getInt("last_applied"))
            assertEquals("LOCK", payload().getString("manual_target"))
            assertEquals(manager.getWallpaperId(WallpaperManager.FLAG_LOCK),
                payload().getJSONObject("wallpaper_ids").getInt("lock"))
            confirmHeldHomeAfterRefresh(sceneB, liveHomeId, "manual-lock")
            assertDailyCount(0)
            capture("05-manual-lock-home-held")

            // Today A differs from held Home B. This would catch a renderer that
            // ignores the selected destination and unconditionally draws A.
            runBlocking {
                repository.setTarget(WallpaperTarget.LOCK).getOrThrow()
                repository.applyToday().getOrThrow()
                repository.setRotationEnabled(true).getOrThrow()
            }
            val lockFuture = awaitFutureWork()
            assertTrue("Destination hold must also apply while automatic rotation is enabled", payload().getBoolean("auto"))
            assertEquals(sceneA, payload().getInt("last_applied"))
            assertEquals("LOCK", payload().getString("last_target"))
            confirmHeldHomeAfterRefresh(sceneB, liveHomeId, "daily-lock")
            assertTrue(payload().getBoolean("auto"))
            assertDailyCount(1)
            capture("06-daily-lock-home-held", lockFuture)

            runBlocking {
                repository.setRotationEnabled(false).getOrThrow()
                repository.setTarget(WallpaperTarget.HOME).getOrThrow()
                repository.applyToday().getOrThrow()
            }
            await("Explicit Today must be consumed only after the real live frame posts") {
                val value = payload()
                value.getJSONObject("live_scenes").optInt("home", -1) == sceneA &&
                    value.optInt("last_live", -1) == sceneA && value.isNull("live_request") &&
                    !pendingTransaction()
            }
            confirmHeldHomeAfterRefresh(sceneA, liveHomeId, "explicit-home")
            assertDailyCount(1)
            assertFalse(repository.state.value.liveApplyPending)
            capture("07-explicit-today-posted")

            runBlocking { repository.setRotationEnabled(true).getOrThrow() }
            val future = awaitFutureWork()
            assertDailyCount(1)
            capture("08-automatic-live-ready", future)

            // Keep the live engine invisible and drain the repository operation
            // before replacing its wallpaper. The ordinary worker must detect
            // the subsequent outside change; no direct repository apply is used.
            launchActivity()
            await("The app must cover Home before the outside replacement") {
                automation.rootInActiveWindow?.packageName?.toString() == context.packageName
            }
            await("The real Home engine must report invisible before its replacement") {
                val dump = shellRead("dumpsys activity service ${context.packageName}/com.orihon.yoru.platform.YoruWallpaperService")
                dump.contains("mReportedVisible=false") && !dump.contains("mReportedVisible=true")
            }
            runBlocking { repository.refresh() }
            assertTrue(payload().getBoolean("auto"))
            val beforeOutside = payload()
            val oldWorkIds = work().map { it.id }.toSet()
            val replacement = Bitmap.createBitmap(96, 192, Bitmap.Config.ARGB_8888)
            val outsideId = try {
                replacement.eraseColor(Color.rgb(71, 83, 89))
                // This ordinary platform call deliberately bypasses Yoru's
                // repository, as another wallpaper app's accepted change would.
                manager.setBitmap(replacement, null, false, WallpaperManager.FLAG_SYSTEM)
            } finally {
                replacement.recycle()
            }
            assertTrue(outsideId > 0)
            assertNotEquals(liveHomeId, outsideId)
            await("Android must confirm the outside static Home replacement") {
                manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM) == outsideId &&
                    manager.wallpaperInfo?.component != component
            }
            assertTrue("The worker scenario requires rotation still enabled before enqueue", payload().getBoolean("auto"))
            capture("09-outside-replacement-before-worker")
            RotationScheduler.reschedule(context, enabled = true, immediate = true)
            await("The actual daily worker must pause after losing its former live surface") {
                val value = payload()
                !value.getBoolean("auto") && value.optString("pause_reason") == "wallpaper_changed" &&
                    work().any { it.id !in oldWorkIds && it.runAttemptCount > 0 && it.state.isFinished }
            }
            val executed = work().filter { it.id !in oldWorkIds && it.runAttemptCount > 0 }
            assertEquals("One newly executed daily worker must establish the observed pause", 1, executed.size)
            assertTrue(executed.single().tags.contains("com.orihon.yoru.platform.RotationWorker"))
            val paused = payload()
            assertEquals(beforeOutside.getJSONObject("years").toString(), paused.getJSONObject("years").toString())
            assertEquals(beforeOutside.getJSONObject("cycle").toString(), paused.getJSONObject("cycle").toString())
            assertEquals(sceneA, paused.getJSONObject("live_scenes").getInt("home"))
            assertTrue(paused.isNull("live_request"))
            assertFalse(pendingTransaction())
            assertFalse(repository.state.value.stateCorrupt)
            assertFalse(repository.state.value.autoRotation)
            assertTrue(requireNotNull(repository.state.value.lastError).contains("changed outside"))
            assertEquals("The worker must not overwrite the outside wallpaper", outsideId,
                manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
            assertTrue("Paused rotation must leave no unfinished daily work", work().all { it.state.isFinished })
            capture("10-worker-paused-without-overwrite", executed.single())
            complete = true
        } finally {
            runCatching { capture(if (complete) "11-complete" else "11-failed") }
                .onFailure { File(evidence, "final-capture-error.txt").writeText(it.stackTraceToString()) }
            JSONObject().put("schema_version", 1).put("complete", complete)
                .put("api", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT)
                .put("scene_a_daily", sceneA).put("scene_b_held_home", sceneB).put("scene_c_manual_lock", sceneC)
                .put("observations", observations)
                .put("surface_observations", surfaceObservations)
                .put("scope", "Actual AOSP API36 picker, live post state, destination hold and ordinary worker ownership scenario. No OEM, reboot, exact-midnight or release-performance guarantee.")
                .also { File(evidence, "result.json").writeText(it.toString(2)) }
            automation.serviceInfo = automation.serviceInfo.apply { flags = oldFlags }
            instrumentation.runOnMainSync { activities.forEach { it.finish() } }
        }
    }

    private fun launchActivity(): Activity = instrumentation.startActivitySync(
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    ).also(activities::add)

    private fun assertDailyCount(count: Int) {
        val value = payload()
        assertEquals(count, value.getJSONObject("cycle").getJSONArray("used").length())
        val years = value.getJSONObject("years")
        if (count == 0) assertEquals(0, years.length())
        else {
            assertEquals(1, years.length())
            val annual = years.getJSONObject(LocalDate.now().year.toString())
            assertEquals(count, annual.getJSONArray("used").length())
            assertEquals(sceneA, annual.getInt("scene"))
            assertEquals(LocalDate.now().toString(), annual.getString("date"))
        }
    }

    private fun assertHeldHome(id: Int, homeId: Int) {
        assertEquals(component, manager.wallpaperInfo?.component)
        assertEquals(homeId, manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
        assertEquals(id, payload().getJSONObject("live_scenes").getInt("home"))
        assertFalse(pendingTransaction())
    }

    private fun confirmHeldHomeAfterRefresh(id: Int, homeId: Int, phase: String) {
        val requestedAt = System.nanoTime()
        // This is the ordinary production refresh broadcast. Its renderer still
        // has to acquire its real Surface, draw, post and commit successfully.
        YoruWallpaperService.refresh(context)
        awaitFreshPresentation(phase, requestedAt)
        // Serialize after the real render operation so its post-time history
        // update cannot still be in flight when the held-scene check passes.
        runBlocking { repository.refresh() }
        assertHeldHome(id, homeId)
    }

    private fun awaitFreshPresentation(phase: String, requestedAt: Long) {
        var attempt = 0
        await("A newly completed Yoru buffer presentation must precede the $phase assertion") {
            val directory = File(evidence, "surface-$phase-${++attempt}")
                .also { check(it.isDirectory || it.mkdirs()) }
            val inventory = shellRead("dumpsys SurfaceFlinger --list")
            File(directory, "layers.txt").writeText(inventory)
            val layer = LiveSurfaceEvidence.ownWallpaperLayer(inventory)
            val latency = layer?.let {
                shellRead("dumpsys SurfaceFlinger --latency " + shellArgument(it.name))
                    .also { raw -> File(directory, "latency.txt").writeText(raw) }
            }
            val frame = latency?.let(LiveSurfaceEvidence::completedFrames)
                ?.filter { it.readyNs >= requestedAt && it.actualNs >= requestedAt }
                ?.maxByOrNull { it.actualNs }
            val observation = JSONObject().put("phase", phase).put("attempt", attempt)
                .put("requested_at_monotonic_ns", requestedAt).put("layer_name", layer?.name ?: JSONObject.NULL)
                .put("layer_id", layer?.id ?: JSONObject.NULL).put("inventory_sha256", sha256(inventory.toByteArray()))
                .put("latency_sha256", latency?.let { sha256(it.toByteArray()) } ?: JSONObject.NULL)
                .put("presented_ns", frame?.actualNs ?: JSONObject.NULL).put("ready_ns", frame?.readyNs ?: JSONObject.NULL)
                .put("accepted", frame != null)
            File(directory, "observation.json").writeText(observation.toString(2))
            surfaceObservations.put(observation)
            frame != null
        }
    }

    private fun work(): List<WorkInfo> = WorkManager.getInstance(context)
        .getWorkInfosForUniqueWork("yoru.daily.rotation").get(5, TimeUnit.SECONDS)

    private fun awaitFutureWork(): WorkInfo {
        var found: WorkInfo? = null
        await("The ordinary live daily chain must retain a future OS-backed request") {
            val active = work().filterNot { it.state.isFinished }
            val candidate = active.singleOrNull()?.takeIf {
                it.state == WorkInfo.State.ENQUEUED && it.nextScheduleTimeMillis > System.currentTimeMillis()
            }
            val jobs = context.getSystemService(JobScheduler::class.java)
                .forNamespace("androidx.work.systemjobscheduler").allPendingJobs
            val job = candidate?.let { expected -> jobs.singleOrNull {
                it.extras.getString("EXTRA_WORK_SPEC_ID") == expected.id.toString() &&
                    it.extras.containsKey("EXTRA_WORK_SPEC_GENERATION") &&
                    it.extras.getInt("EXTRA_WORK_SPEC_GENERATION") == expected.generation
            } }
            if (job != null) {
                assertEquals("androidx.work.impl.background.systemjob.SystemJobService", job.service.className)
                assertFalse(job.isExpedited)
                assertTrue(job.requiredNetwork == null)
            }
            found = candidate.takeIf { job != null }
            found != null
        }
        return requireNotNull(found)
    }

    private fun assertServerHomeFlags(expected: Int) {
        val dump = shellRead("dumpsys wallpaper")
        val system = dump.substringAfter("System wallpaper state:", "").substringBefore("Lock wallpaper state:")
        assertTrue("The actual OS Home record must identify the selected destination",
            Regex("(?m)^ User 0: id=\\d+: mWhich=$expected:").containsMatchIn(system))
        assertTrue(system.contains("mWallpaperComponent=ComponentInfo{${component.flattenToString()}}"))
    }

    private fun awaitLauncher() = await("The actual launcher must expose the installed Home wallpaper") {
        automation.rootInActiveWindow?.packageName?.toString() == "com.android.launcher3"
    }

    private fun awaitNode(reason: String, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        var found: AccessibilityNodeInfo? = null
        await(reason) { found = automation.rootInActiveWindow?.let { findNode(it, matches) }; found != null }
        return requireNotNull(found)
    }

    private fun findNode(root: AccessibilityNodeInfo, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (matches(root)) return root
        for (index in 0 until root.childCount) {
            root.getChild(index)?.let { child -> findNode(child, matches)?.let { return it } }
        }
        return null
    }

    private fun click(node: AccessibilityNodeInfo) {
        var target: AccessibilityNodeInfo? = node
        repeat(8) {
            val current = target ?: error("The observed picker control has no clickable ancestor")
            if (current.isClickable && current.isEnabled && current.isVisibleToUser) {
                assertTrue("Android must accept the observed picker click",
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                return
            }
            target = current.parent
        }
        error("The observed picker control is not clickable")
    }

    private fun hierarchy(node: AccessibilityNodeInfo?): JSONObject {
        if (node == null) return JSONObject().put("missing", true)
        val children = JSONArray()
        for (index in 0 until node.childCount) children.put(hierarchy(node.getChild(index)))
        return JSONObject().put("package", node.packageName?.toString())
            .put("class", node.className?.toString()).put("id", node.viewIdResourceName)
            .put("text", node.text?.toString()).put("description", node.contentDescription?.toString())
            .put("visible", node.isVisibleToUser).put("enabled", node.isEnabled)
            .put("clickable", node.isClickable).put("children", children)
    }

    private fun capture(label: String, observedWork: WorkInfo? = null) {
        val directory = File(evidence, label).also { check(it.isDirectory || it.mkdirs()) }
        val raw = bytes()
        val value = payload(raw)
        File(directory, "history.json").writeBytes(raw)
        File(directory, "hierarchy.json").writeText(hierarchy(automation.rootInActiveWindow).toString(2))
        File(directory, "wallpaper.txt").writeText(shellRead("dumpsys wallpaper"))
        File(directory, "service.txt").writeText(shellRead(
            "dumpsys activity service ${context.packageName}/com.orihon.yoru.platform.YoruWallpaperService"))
        val screenshot = requireNotNull(automation.takeScreenshot()) { "No real device screenshot was returned" }
        try {
            File(directory, "screen.png").outputStream().use {
                check(screenshot.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { screenshot.recycle() }
        val record = JSONObject().put("phase", label).put("history_sha256", sha256(raw))
            .put("elapsed_realtime_ms", SystemClock.elapsedRealtime()).put("local_date", LocalDate.now().toString())
            .put("home_id", manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM))
            .put("lock_id", manager.getWallpaperId(WallpaperManager.FLAG_LOCK))
            .put("home_component", manager.wallpaperInfo?.component?.flattenToString() ?: JSONObject.NULL)
            .put("lock_component", manager.getWallpaperInfo(WallpaperManager.FLAG_LOCK)?.component?.flattenToString() ?: JSONObject.NULL)
            .put("pending_transaction", pendingTransaction()).put("live_scenes", value.getJSONObject("live_scenes"))
            .put("last_live", value.opt("last_live")).put("auto", value.getBoolean("auto"))
            .put("pause_reason", value.opt("pause_reason"))
            .put("files", JSONArray(directory.listFiles().orEmpty().sortedBy { it.name }.map {
                JSONObject().put("name", it.name).put("bytes", it.length()).put("sha256", sha256(it.readBytes()))
            }))
        observedWork?.let { record.put("work", JSONObject().put("id", it.id.toString())
            .put("generation", it.generation).put("state", it.state.name).put("attempts", it.runAttemptCount)
            .put("next_schedule_time_ms", it.nextScheduleTimeMillis).put("tags", JSONArray(it.tags.sorted()))) }
        File(directory, "observation.json").writeText(record.toString(2))
        observations.put(record)
    }

    private fun shellRead(command: String): String {
        require(command.startsWith("dumpsys "))
        // UiAutomationConnection passes its command to Runtime.exec(String),
        // which does not parse shell quotes. Feed the read-only command through
        // an actual shell's stdin so a layer name containing spaces stays one
        // argument. This grants no shell permission identity to application code.
        val pipes = automation.executeShellCommandRw("sh")
        try {
            ParcelFileDescriptor.AutoCloseOutputStream(pipes[1]).use {
                it.write((command + " 2>&1\n").toByteArray(Charsets.UTF_8))
            }
            return ParcelFileDescriptor.AutoCloseInputStream(pipes[0]).bufferedReader().use { it.readText() }
        } finally {
            pipes.forEach { runCatching { it.close() } }
        }
    }

    private fun shellArgument(value: String): String {
        require('\n' !in value && '\r' !in value && '\u0000' !in value)
        return "'" + value.replace("'", "'\"'\"'") + "'"
    }

    // Observe the committed inode without AtomicFile.openRead(): a separate
    // AtomicFile reader can delete the production writer's active .new file.
    // Atomic rename yields a complete old/new snapshot; absence fails closed.
    private fun bytes(): ByteArray = history.readBytes()

    private fun payload(raw: ByteArray = bytes()): JSONObject {
        val envelope = JSONObject(raw.toString(Charsets.UTF_8))
        assertEquals(3, envelope.getInt("schema_version"))
        val text = envelope.getString("payload")
        assertEquals(envelope.getString("sha256"), sha256(text.toByteArray(Charsets.UTF_8)))
        return JSONObject(text).also { value ->
            for (key in listOf("live_owned", "live_scenes", "live_request", "pause_reason")) assertTrue(value.has(key))
            value.optString("transaction_id").takeUnless { it == "null" || it.isEmpty() }?.let {
                assertEquals(it, UUID.fromString(it).toString())
            }
        }
    }

    private fun pendingTransaction(): Boolean = File(context.filesDir, "yoru-pending-apply.json").exists() ||
        File(context.filesDir, "yoru-pending-apply.json.bak").exists()

    private fun JSONArray.toStrings(): Set<String> = (0 until length()).map { getString(it) }.toSet()

    @Suppress("DEPRECATION")
    private fun requireIsolatedDevice() {
        assertEquals("true", InstrumentationRegistry.getArguments().getString("yoruIsolatedDevice"))
        assertEquals("This scenario is defined for the hosted API36 configuration", 36, Build.VERSION.SDK_INT)
        assertTrue(Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator", true) ||
            Build.MODEL.contains("Emulator", true) || Build.PRODUCT.startsWith("sdk"))
        val permissions = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions.orEmpty().toSet()
        assertTrue("android.permission.SET_WALLPAPER" in permissions)
        for (permission in listOf("android.permission.SET_WALLPAPER_COMPONENT", "android.permission.QUERY_ALL_PACKAGES",
                "android.permission.READ_WALLPAPER_INTERNAL", "android.permission.MANAGE_EXTERNAL_STORAGE")) {
            assertFalse("The app must not gain a privileged wallpaper test bypass", permission in permissions)
        }
    }

    private fun await(reason: String, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 90_000L
        while (!predicate()) {
            assertTrue(reason, SystemClock.elapsedRealtime() < deadline)
            SystemClock.sleep(250)
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

    companion object { private const val PICKER = "com.android.wallpaper.livepicker" }
}
