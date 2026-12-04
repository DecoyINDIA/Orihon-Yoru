package com.orihon.yoru

import android.app.WallpaperManager
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.orihon.yoru.data.WallpaperTarget
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Invoked one method at a time by the host's real reboot/timezone probe on a fresh
 * disposable API 36 emulator. It is deliberately excluded from the UI smoke plan.
 * The host captures history and registered OS jobs before starting each verifier;
 * their identities must still match here, so repository startup cannot repair a
 * missing background recovery and turn it into a passing observation.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 36, maxSdkVersion = 36)
class YoruRecoveryProbeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val arguments get() = InstrumentationRegistry.getArguments()
    private val repository get() = (context.applicationContext as YoruApplication).repository
    private val history get() = File(context.filesDir, "yoru-history.json")

    @Test
    fun prepareAutomaticRecovery() {
        requireIsolatedDevice()
        assertEquals("Pacific/Honolulu", ZoneId.systemDefault().id)
        await("Repository must load real packaged artwork") { !repository.state.value.loading }
        assertFalse(repository.state.value.stateCorrupt)
        assertTrue("The probe needs at least two actual accepted artworks",
            repository.state.value.scenes.count { it.available } > 1)
        val initial = payload()
        assertEquals("Use a fresh emulator; never erase existing rotation history for this test",
            0, initial.getJSONObject("years").length())
        assertEquals(0, initial.getJSONObject("cycle").getJSONArray("used").length())
        assertFalse(initial.getBoolean("auto"))
        val wallpaper = WallpaperManager.getInstance(context)
        assertTrue(wallpaper.isWallpaperSupported && wallpaper.isSetWallpaperAllowed)
        runBlocking {
            repository.setTarget(WallpaperTarget.HOME).getOrThrow()
            repository.setRotationEnabled(true).getOrThrow()
        }
        // No applyToday/runAutomaticRotation call: the real scheduled worker must draw.
        await("The automatic worker must commit the first real daily wallpaper") {
            val value = payload()
            val annual = value.getJSONObject("years").optJSONObject(LocalDate.now().year.toString())
            annual != null && annual.optString("date") == LocalDate.now().toString() &&
                annual.optJSONArray("used")?.length() == 1 &&
                value.getJSONObject("cycle").getJSONArray("used").length() == 1 &&
                value.getJSONObject("wallpaper_ids").optInt("home", -1) ==
                wallpaper.getWallpaperId(WallpaperManager.FLAG_SYSTEM) &&
                wallpaper.getWallpaperId(WallpaperManager.FLAG_SYSTEM) > 0 && !pendingTransaction()
        }
        val (work, job) = awaitNextJob()
        writeObservation("baseline", work, job, sha256(history.readBytes()))
    }

    @Test
    fun verifyAutomaticRecovery() {
        requireIsolatedDevice()
        val phase = requireNotNull(arguments.getString("recoveryPhase"))
        require(phase in setOf("timezone-deadline", "timezone-forward", "after-reboot", "timezone-rollback"))
        val expectedHash = requireNotNull(arguments.getString("expectedHistorySha256"))
        require(expectedHash.matches(Regex("[0-9a-f]{64}")))
        val expectedZone = requireNotNull(arguments.getString("expectedTimeZone"))
        val capturedJobs = requireNotNull(arguments.getString("preExistingJobs")).split(',').map { encoded ->
            val fields = encoded.split(':')
            require(fields.size == 3)
            Triple(fields[0].toInt(), java.util.UUID.fromString(fields[1]).toString(), fields[2].toInt())
        }.toSet()
        require(capturedJobs.isNotEmpty() && capturedJobs.all { it.first >= 0 && it.third >= 0 })
        val expectedMidnight = requireNotNull(arguments.getString("expectedNextMidnightMs")).toLong()
        assertEquals("The host must observe recovery before starting this verifier",
            expectedHash, sha256(history.readBytes()))
        assertEquals(expectedZone, ZoneId.systemDefault().id)
        await("Repository must read the previously captured durable state") { !repository.state.value.loading }
        assertFalse(repository.state.value.stateCorrupt)
        assertTrue(repository.state.value.autoRotation)
        val (work, job) = awaitNextJob()
        assertTrue("The exact OS job and WorkSpec generation must predate the verifier launch",
            Triple(job.id, work.id.toString(), work.generation) in capturedJobs)
        assertTrue("The next request must match the host's pre-launch UTC deadline",
            kotlin.math.abs(work.nextScheduleTimeMillis - expectedMidnight) <= 60_000L)
        assertEquals("Verification/startup must not draw or rewrite history",
            expectedHash, sha256(history.readBytes()))
        val observation = writeObservation(phase, work, job, expectedHash)
        if (arguments.getString("disableAfterVerification") == "true") {
            // Only after the final accepted observation, stop the disposable probe's
            // rotation through the ordinary setting before the host restores timezone.
            runBlocking { repository.setRotationEnabled(false).getOrThrow() }
            assertFalse(repository.state.value.autoRotation)
            observation.put("rotation_disabled_after_verification", true)
                .put("cleanup_history_sha256", sha256(history.readBytes()))
            observationFile(phase).writeText(observation.toString(2))
        }
    }

    private fun writeObservation(phase: String, work: WorkInfo, job: JobInfo, expectedHash: String): JSONObject {
        val value = payload()
        val manager = WallpaperManager.getInstance(context)
        val home = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
        val lock = manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
        assertTrue(home > 0)
        assertEquals(home, value.getJSONObject("wallpaper_ids").getInt("home"))
        assertEquals("HOME", value.getString("last_target"))
        assertTrue(value.getBoolean("auto"))
        assertFalse(pendingTransaction())
        val nextMidnight = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertTrue("The next ordinary job must be scheduled for the next local day",
            kotlin.math.abs(work.nextScheduleTimeMillis - nextMidnight) <= 60_000L)
        assertEquals(expectedHash, sha256(history.readBytes()))
        return JSONObject().put("schema_version", 1).put("phase", phase)
            .put("api", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT)
            .put("supported_abis", JSONArray(Build.SUPPORTED_ABIS.toList()))
            .put("time_zone", ZoneId.systemDefault().id).put("local_date", LocalDate.now().toString())
            .put("observed_at", ZonedDateTime.now().toString()).put("history_sha256", expectedHash)
            .put("actual_home_wallpaper_id", home).put("actual_lock_wallpaper_id", lock)
            .put("scene_id", value.getInt("last_applied"))
            .put("annual_history", value.getJSONObject("years")).put("cycle", value.getJSONObject("cycle"))
            .put("work_id", work.id.toString()).put("work_state", work.state.name)
            .put("work_generation", work.generation)
            .put("next_schedule_time_ms", work.nextScheduleTimeMillis)
            .put("next_local_midnight_ms", nextMidnight).put("platform_job_id", job.id)
            .put("job_namespace", "androidx.work.systemjobscheduler")
            .put("job_service", job.service.flattenToString())
            .put("rotation_disabled_after_verification", false)
            .put("scope", "Real disposable-device observations; not an exact-midnight, Doze, OEM or release-performance guarantee.")
            .also { observationFile(phase).writeText(it.toString(2)) }
    }

    private fun awaitNextJob(): Pair<WorkInfo, JobInfo> {
        val manager = WorkManager.getInstance(context)
        val scheduler = requireNotNull(context.getSystemService(JobScheduler::class.java))
            .forNamespace("androidx.work.systemjobscheduler")
        var matched: Pair<WorkInfo, JobInfo>? = null
        await("The daily chain must retain one future ordinary JobScheduler request") {
            val pending = manager.getWorkInfosForUniqueWork("yoru.daily.rotation").get(5, TimeUnit.SECONDS)
                .filterNot { it.state.isFinished }
            val work = pending.singleOrNull()?.takeIf {
                it.state == WorkInfo.State.ENQUEUED && it.nextScheduleTimeMillis > System.currentTimeMillis()
            }
            val job = work?.let { selected -> scheduler.allPendingJobs.firstOrNull {
                it.extras.getString("EXTRA_WORK_SPEC_ID") == selected.id.toString()
            } }
            matched = if (work != null && job != null) work to job else null
            matched != null
        }
        return requireNotNull(matched).also { (work, job) ->
            assertEquals("androidx.work.impl.background.systemjob.SystemJobService", job.service.className)
            assertTrue(job.extras.containsKey("EXTRA_WORK_SPEC_GENERATION"))
            assertEquals(work.generation, job.extras.getInt("EXTRA_WORK_SPEC_GENERATION"))
            assertTrue(job.requiredNetwork == null)
            assertFalse(job.isExpedited)
        }
    }

    private fun payload(): JSONObject {
        val envelope = JSONObject(history.readText())
        assertEquals(3, envelope.getInt("schema_version"))
        val text = envelope.getString("payload")
        assertEquals(envelope.getString("sha256"), sha256(text.toByteArray(Charsets.UTF_8)))
        return JSONObject(text).also { value ->
            assertEquals(0, value.getJSONArray("live_owned").length())
            assertEquals(0, value.getJSONObject("live_scenes").length())
            assertTrue(value.has("live_request") && value.isNull("live_request"))
            assertTrue(value.has("pause_reason") && value.isNull("pause_reason"))
        }
    }

    private fun pendingTransaction(): Boolean =
        File(context.filesDir, "yoru-pending-apply.json").exists() || File(context.filesDir, "yoru-pending-apply.json.bak").exists()

    private fun observationFile(phase: String): File = File(context.filesDir, "yoru-recovery-probe")
        .also { check(it.isDirectory || it.mkdirs()) }.let { File(it, "$phase.json") }

    private fun requireIsolatedDevice() {
        assertEquals("true", arguments.getString("yoruIsolatedDevice"))
        assertEquals("Recovery probe is defined for the hosted API 36 configuration", 36, Build.VERSION.SDK_INT)
        assertTrue("This probe may only alter a disposable emulator",
            Build.FINGERPRINT.startsWith("generic") || Build.FINGERPRINT.contains("emulator", true) ||
                Build.MODEL.contains("Emulator", true) || Build.PRODUCT.startsWith("sdk"))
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
}
