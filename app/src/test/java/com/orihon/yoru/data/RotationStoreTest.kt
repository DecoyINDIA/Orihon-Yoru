package com.orihon.yoru.data

import android.app.Application
import com.orihon.yoru.core.RotationCycle
import com.orihon.yoru.core.RotationState
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, application = Application::class)
class RotationStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun state() = StoredState(72L,
        rotations = mapOf(
            2027 to RotationState(2027, 72L, setOf(1, 2), LocalDate.of(2027, 6, 2), 2),
            2028 to RotationState(2028, 72L, setOf(9, 366), LocalDate.of(2028, 2, 29), 366),
        ), favorites = setOf(3, 17), autoRotation = true, target = WallpaperTarget.BOTH, welcomed = true,
        manualDate = LocalDate.of(2028, 3, 1), manualSceneId = 3, manualTarget = WallpaperTarget.LOCK,
        lastAppliedSceneId = 3, wallpaperIds = mapOf("home" to 101, "lock" to 102), lastLiveSceneId = 9,
        lastAppliedTarget = WallpaperTarget.HOME, cycle = RotationCycle(0, setOf(1, 2, 9, 366), 366))

    @Test fun checksumRoundTripPreservesEveryYearAndPreference() {
        assertEquals(state(), RotationCodec.decode(RotationCodec.encode(state())))
    }

    @Test fun correctedYearCanRecoverItsOwnEarlierUsedIds() {
        val decoded = RotationCodec.decode(RotationCodec.encode(state()))
        assertEquals(setOf(1, 2), decoded.rotations.getValue(2027).usedIds)
        assertEquals(setOf(9, 366), decoded.rotations.getValue(2028).usedIds)
        assertEquals(72L, decoded.seed)
    }

    @Test fun modifiedPayloadFailsChecksum() {
        val envelope = JSONObject(RotationCodec.encode(state()))
        envelope.put("payload", envelope.getString("payload").replace("72", "73"))
        rejected { RotationCodec.decode(envelope.toString()) }
    }

    @Test fun malformedAndUnsupportedVersionsAreRejected() {
        rejected { RotationCodec.decode("{broken}") }
        val envelope = JSONObject(RotationCodec.encode(state())).put("schema_version", 4)
        rejected { RotationCodec.decode(envelope.toString()) }
    }

    @Test fun duplicateUsedScenesCannotSilentlyBecomeASet() {
        rejected { RotationCodec.decode(rewrite { payload ->
            payload.getJSONObject("years").getJSONObject("2027").put("used", JSONArray(listOf(1, 1, 2)))
        }) }
    }

    @Test fun outOfRangeSceneAndChangedSeedAreRejected() {
        rejected { RotationCodec.decode(rewrite { payload -> payload.put("favorites", JSONArray(listOf(731))) }) }
        rejected { RotationCodec.decode(rewrite { payload ->
            payload.getJSONObject("years").getJSONObject("2027").put("seed", "73")
        }) }
    }

    @Test fun partialManualRecordIsRejectedAndFormerLeapArtIsAvailableEveryDay() {
        rejected { RotationCodec.decode(rewrite { it.put("manual_scene", JSONObject.NULL) }) }
        assertEquals(366, RotationCodec.decode(rewrite { it.put("manual_scene", 366) }).manualSceneId)
    }

    @Test fun nullableAndBooleanFieldsDoNotCoerceWrongTypes() {
        rejected { RotationCodec.decode(rewrite { it.put("auto", "true") }) }
        rejected { RotationCodec.decode(rewrite { it.put("manual_scene", "3") }) }
        rejected { RotationCodec.decode(rewrite { it.put("seed", 72) }) }
    }

    @Test fun decodedSetsDoNotShareMutableCallerInputs() {
        val used = mutableSetOf(1)
        val input = StoredState(1L, mapOf(2028 to RotationState(2028, 1L, used, LocalDate.of(2028, 1, 1), 1)))
        val decoded = RotationCodec.decode(RotationCodec.encode(input))
        used += 2
        assertEquals(setOf(1), decoded.rotations.getValue(2028).usedIds)
    }

    @Test fun interruptedApplyDoesNotConsumeHistoryAndRemainsDetectableAfterRestart() {
        val file = File(temporary.root, "history.json")
        val store = RotationStore(file)
        val before = StoredState(9L)
        val proposed = before.copy(rotations = mapOf(2028 to RotationState(2028, 9L, setOf(3), LocalDate.of(2028, 1, 1), 3)))
        store.write(before)
        store.prepareApply(proposed)
        val recreated = RotationStore(file)
        assertEquals(before, recreated.read())
        assertTrue(recreated.hasPendingApply())
        assertFalse(recreated.reconcilePendingApply(recreated.read()))
        assertEquals(proposed, recreated.readPendingApply())
        assertTrue(recreated.hasPendingApply())
    }

    @Test fun committedApplyWithStaleJournalIsRecoveredWithoutDrawingAgain() {
        val store = RotationStore(File(temporary.root, "history.json"))
        val proposed = state().copy(wallpaperIds = emptyMap())
        store.prepareApply(proposed)
        store.write(state())
        assertTrue(store.reconcilePendingApply(store.read()))
        assertFalse(store.hasPendingApply())
        assertEquals(state(), store.read())
    }

    @Test fun idempotentReapplyCannotBeMistakenForAnAlreadyCommittedTransaction() {
        val store = RotationStore(File(temporary.root, "history.json"))
        val before = state().copy(transactionId = "00000000-0000-0000-0000-000000000001")
        val proposed = before.copy(transactionId = "00000000-0000-0000-0000-000000000002")
        store.write(before)
        store.prepareApply(proposed)
        assertFalse(store.reconcilePendingApply(store.read()))
        assertTrue(store.hasPendingApply())
        assertEquals(before, store.read())
    }

    @Test fun sameSceneReapplyRecoversOnlyAfterItsOwnTransactionWasCommitted() {
        val store = RotationStore(File(temporary.root, "history.json"))
        val before = state().copy(transactionId = "00000000-0000-0000-0000-000000000001")
        val proposed = before.copy(transactionId = "00000000-0000-0000-0000-000000000002")
        store.write(before)
        store.prepareApply(proposed)
        val confirmed = proposed.copy(wallpaperIds = mapOf("home" to 301, "lock" to 302))
        store.write(confirmed)
        assertTrue(store.reconcilePendingApply(store.read()))
        assertFalse(store.hasPendingApply())
        assertEquals(confirmed, store.read())
    }

    @Test fun corruptHistoryIsPreservedInsteadOfResettingItsSeed() {
        val file = File(temporary.root, "history.json")
        val store = RotationStore(file)
        store.write(state())
        file.writeText("damaged")
        rejected { store.read() }
        assertEquals("damaged", file.readText())
    }

    @Test fun expandedCollectionIdsAndCycleSurviveRestart() {
        val expanded = state().copy(favorites = setOf(367, 730), manualSceneId = 730,
            lastAppliedSceneId = 730, lastLiveSceneId = 367,
            cycle = RotationCycle(4, setOf(367, 730), 730),
            rotations = state().rotations + (2029 to RotationState(2029, 72L, setOf(730), LocalDate.of(2029, 1, 1), 730)))
        val store = RotationStore(File(temporary.root, "expanded.json"))
        store.write(expanded)
        assertEquals(expanded, RotationStore(File(temporary.root, "expanded.json")).read())
    }

    @Test fun legacyHistoryMigratesWithoutLosingYearExclusionsSeedFavoritesOrOwnership() {
        val legacy = JSONObject(rewrite { payload ->
            payload.remove("cycle")
            payload.put("leap_wallpapers", JSONObject().put("lock", 102))
        }).put("schema_version", 1).toString()
        val migrated = RotationCodec.decode(legacy)
        assertEquals(state().copy(liveSceneIds = mapOf(WallpaperSurface.HOME to 9)), migrated)
        assertEquals(setOf(1, 2, 9, 366), migrated.cycle.usedIds)
        assertEquals(366, migrated.cycle.lastSceneId)
        val upgraded = RotationCodec.encode(migrated)
        assertEquals(3, JSONObject(upgraded).getInt("schema_version"))
        assertEquals(migrated, RotationCodec.decode(upgraded))
    }

    @Test fun malformedCycleCannotSilentlyResetLongTermHistory() {
        rejected { RotationCodec.decode(rewrite { it.remove("cycle") }) }
        rejected { RotationCodec.decode(rewrite { it.getJSONObject("cycle").put("generation", "-1") }) }
        rejected { RotationCodec.decode(rewrite { it.getJSONObject("cycle").put("used", JSONArray(listOf(1, 1))) }) }
        rejected { RotationCodec.decode(rewrite { it.getJSONObject("cycle").put("scene", 730) }) }
    }

    @Test fun interruptedCycleAdvanceRemainsUnconfirmedAfterProcessRestart() {
        val file = File(temporary.root, "cycle.json")
        val store = RotationStore(file)
        val before = state()
        val after = before.copy(cycle = RotationCycle(1, setOf(730), 730))
        store.write(before)
        store.prepareApply(after)
        val recreated = RotationStore(file)
        assertEquals(before, recreated.read())
        assertFalse(recreated.reconcilePendingApply(recreated.read()))
        assertEquals(after, recreated.readPendingApply())
    }

    @Test fun separateLiveSurfacesAndExplicitRequestSurviveProcessReconstruction() {
        val live = state().copy(manualDate = null, manualSceneId = null, manualTarget = null,
            liveOwnedSurfaces = WallpaperSurface.entries.toSet(),
            liveSceneIds = mapOf(WallpaperSurface.HOME to 367, WallpaperSurface.LOCK to 730),
            liveDailyRequest = LiveDailyRequest("00000000-0000-0000-0000-000000000123",
                LocalDate.of(2028, 3, 2), 17, WallpaperSurface.entries.toSet()))
        val file = File(temporary.root, "live.json")
        RotationStore(file).write(live)
        assertEquals(live, RotationStore(file).read())
        assertEquals(3, JSONObject(file.readText()).getInt("schema_version"))
    }

    @Test fun schemaThreeRequiresEveryLiveFieldAndRejectsUnknownOrDuplicateSurfaces() {
        for (key in listOf("live_owned", "live_scenes", "live_request", "pause_reason")) {
            rejected { RotationCodec.decode(rewrite { it.remove(key) }) }
        }
        rejected { RotationCodec.decode(rewrite { it.put("live_owned", JSONArray(listOf("home", "home"))) }) }
        rejected { RotationCodec.decode(rewrite { it.put("live_owned", JSONArray(listOf("both"))) }) }
        rejected { RotationCodec.decode(rewrite { it.put("live_owned", JSONArray(listOf(1))) }) }
        rejected { RotationCodec.decode(rewrite { it.put("live_scenes", JSONObject().put("other", 1)) }) }
        rejected { RotationCodec.decode(rewrite { it.put("live_scenes", JSONObject().put("home", "1")) }) }
        rejected { RotationCodec.decode(rewrite { it.put("live_scenes", JSONObject().put("home", 731)) }) }
    }

    @Test fun pauseReasonSurvivesRestartAndCannotBeUnknownOrContradictEnabledRotation() {
        val file = File(temporary.root, "paused-live.json")
        for (reason in RotationPauseReason.entries) {
            val paused = state().copy(autoRotation = false, rotationPauseReason = reason,
                liveOwnedSurfaces = setOf(WallpaperSurface.HOME))
            RotationStore(file).write(paused)
            assertEquals(paused, RotationStore(file).read())
        }
        rejected { RotationCodec.decode(rewrite { it.put("pause_reason", "unknown") }) }
        rejected { RotationCodec.decode(rewrite { it.put("pause_reason", false) }) }
        rejected { RotationCodec.decode(rewrite { it.put("pause_reason", "wallpaper_changed") }) }
    }

    @Test fun schemaThreeLegacyHeldImageCannotBecomeOwnershipDuringRestart() {
        val compatible = StoredState(72L, lastLiveSceneId = 17,
            rotationPauseReason = RotationPauseReason.LEGACY_LIVE_UNAVAILABLE)
        val decoded = RotationCodec.decode(RotationCodec.encode(compatible))
        assertEquals(17, decoded.lastLiveSceneId)
        assertTrue(decoded.liveOwnedSurfaces.isEmpty())
        assertTrue(decoded.liveSceneIds.isEmpty())
        assertTrue(decoded.rotations.isEmpty())
        assertEquals(RotationCycle(), decoded.cycle)
        assertFalse(decoded.autoRotation)
    }

    @Test fun failedLegacyCompatibilityFramePreservesRequestAndDailyHistory() {
        val file = File(temporary.root, "legacy-frame.json")
        val before = state().copy(autoRotation = false, lastLiveSceneId = null,
            liveDailyRequest = LiveDailyRequest("00000000-0000-0000-0000-000000000123",
                LocalDate.of(2028, 3, 2), 17, setOf(WallpaperSurface.HOME)),
            rotationPauseReason = RotationPauseReason.LEGACY_LIVE_UNAVAILABLE)
        val candidate = before.copy(lastLiveSceneId = 17, transactionId = "00000000-0000-0000-0000-000000000124")
        val store = RotationStore(file)
        store.write(before)
        store.prepareApply(candidate)
        assertFalse(store.reconcilePendingApply(store.read()))
        store.clearPendingApply()
        assertEquals(before, RotationStore(file).read())
        store.prepareApply(candidate)
        store.write(candidate)
        assertTrue(store.reconcilePendingApply(store.read()))
        assertEquals(before.rotations, store.read().rotations)
        assertEquals(before.cycle, store.read().cycle)
        assertEquals(before.liveDailyRequest, store.read().liveDailyRequest)
        assertEquals(before.liveOwnedSurfaces, store.read().liveOwnedSurfaces)
        assertEquals(before.liveSceneIds, store.read().liveSceneIds)
    }

    @Test fun explicitRequestIsStrictlyTypedCompleteAndBoundToKnownDestinations() {
        fun request() = JSONObject().put("id", "00000000-0000-0000-0000-000000000123")
            .put("date", "2028-03-02").put("scene", 17).put("surfaces", JSONArray(listOf("lock")))
        for (key in listOf("id", "date", "scene", "surfaces")) {
            rejected { RotationCodec.decode(rewrite { it.put("live_request", request().also { value -> value.remove(key) }) }) }
        }
        for (bad in listOf(request().put("surfaces", JSONArray()), request().put("scene", "17"),
                request().put("scene", 731), request().put("id", "invalid"), request().put("date", "2028-02-30"),
                request().put("extra", true), request().put("surfaces", JSONArray(listOf("lock", "lock"))))) {
            rejected { RotationCodec.decode(rewrite { it.put("live_request", bad) }) }
        }
        rejected { RotationCodec.decode(rewrite {
            it.put("target", "HOME").put("live_request", request())
        }) }
    }

    @Test fun schemaTwoMigrationRetainsHistoryAndConservativelyTracksUnboundLiveHome() {
        for (ids in listOf(emptyMap(), mapOf("lock" to 100), mapOf("home" to 101))) {
            val before = state().copy(wallpaperIds = ids)
            val migrated = RotationCodec.decode(legacy(before))
            assertEquals(before.rotations, migrated.rotations)
            assertEquals(before.cycle, migrated.cycle)
            assertEquals(before.seed, migrated.seed)
            assertEquals(before.favorites, migrated.favorites)
            assertEquals(ids, migrated.wallpaperIds)
            assertEquals(mapOf(WallpaperSurface.HOME to 9), migrated.liveSceneIds)
            assertEquals(if ("home" in ids) emptySet() else setOf(WallpaperSurface.HOME), migrated.liveOwnedSurfaces)
            assertNull(migrated.liveDailyRequest)
        }
    }

    @Test fun unconfirmedLivePostPreservesExplicitRequestAndBothHistoriesAfterRestart() {
        val file = File(temporary.root, "pending-live.json")
        val store = RotationStore(file)
        val before = state().copy(liveOwnedSurfaces = setOf(WallpaperSurface.HOME),
            autoRotation = false, rotationPauseReason = RotationPauseReason.SHARED_LIVE_DESTINATION,
            liveSceneIds = mapOf(WallpaperSurface.HOME to 9),
            liveDailyRequest = LiveDailyRequest("00000000-0000-0000-0000-000000000123",
                LocalDate.of(2028, 3, 2), 17, setOf(WallpaperSurface.HOME)))
        val proposed = before.copy(liveSceneIds = mapOf(WallpaperSurface.HOME to 17), liveDailyRequest = null,
            manualDate = null, manualSceneId = null, manualTarget = null, rotationPauseReason = null,
            rotations = before.rotations + (2028 to RotationState(2028, before.seed,
                before.rotations.getValue(2028).usedIds + 17, LocalDate.of(2028, 3, 2), 17)),
            cycle = before.cycle.copy(usedIds = before.cycle.usedIds + 17, lastSceneId = 17),
            transactionId = "00000000-0000-0000-0000-000000000124")
        store.write(before)
        store.prepareApply(proposed)
        val recreated = RotationStore(file)
        assertEquals(before, recreated.read())
        assertFalse(recreated.reconcilePendingApply(recreated.read()))
        assertEquals(before.liveDailyRequest, recreated.read().liveDailyRequest)
        assertEquals(before.rotations, recreated.read().rotations)
        assertEquals(before.cycle, recreated.read().cycle)
        assertEquals(before.manualDate, recreated.read().manualDate)
        assertEquals(before.rotationPauseReason, recreated.read().rotationPauseReason)
    }

    @Test fun completedLiveRequestWithStaleJournalRecoversExactlyOnce() {
        val store = RotationStore(File(temporary.root, "confirmed-live.json"))
        val confirmed = state().copy(liveOwnedSurfaces = setOf(WallpaperSurface.HOME),
            liveSceneIds = mapOf(WallpaperSurface.HOME to 17), liveDailyRequest = null,
            transactionId = "00000000-0000-0000-0000-000000000124")
        store.prepareApply(confirmed)
        store.write(confirmed)
        assertTrue(store.reconcilePendingApply(store.read()))
        assertFalse(store.hasPendingApply())
        assertEquals(confirmed, store.read())
    }

    @Test fun schemaThreeJournalCannotIgnoreMismatchedLiveOwnershipOrRequest() {
        val store = RotationStore(File(temporary.root, "mismatched-live.json"))
        val proposed = state().copy(transactionId = "00000000-0000-0000-0000-000000000124")
        store.prepareApply(proposed)
        store.write(proposed.copy(liveOwnedSurfaces = setOf(WallpaperSurface.HOME)))
        assertFalse(store.reconcilePendingApply(store.read()))
        store.write(proposed.copy(liveDailyRequest = LiveDailyRequest("00000000-0000-0000-0000-000000000123",
            LocalDate.of(2028, 3, 2), 17, setOf(WallpaperSurface.HOME))))
        assertFalse(store.reconcilePendingApply(store.read()))
    }

    @Test fun pauseReasonIsPartOfTheExactNewTransactionIdentity() {
        val store = RotationStore(File(temporary.root, "pause-journal.json"))
        val proposed = state().copy(autoRotation = false,
            rotationPauseReason = RotationPauseReason.SHARED_LIVE_DESTINATION,
            transactionId = "00000000-0000-0000-0000-000000000124")
        store.prepareApply(proposed)
        store.write(proposed.copy(rotationPauseReason = null))
        assertFalse(store.reconcilePendingApply(store.read()))
        store.write(proposed)
        assertTrue(store.reconcilePendingApply(store.read()))
    }

    @Test fun mixedVersionJournalMustNotIgnoreAChangedNewPauseOrOwnershipField() {
        val file = File(temporary.root, "mixed-journal.json")
        val before = state().copy(autoRotation = false,
            transactionId = "00000000-0000-0000-0000-000000000124")
        file.writeText(legacy(before))
        val store = RotationStore(file)
        store.prepareApply(store.read().copy(rotationPauseReason = RotationPauseReason.SHARED_LIVE_DESTINATION))
        assertFalse(store.reconcilePendingApply(store.read()))
        store.prepareApply(store.read().copy(liveOwnedSurfaces = setOf(WallpaperSurface.LOCK)))
        assertFalse(store.reconcilePendingApply(store.read()))
    }

    @Test fun legacyConfirmedStaticJournalSurvivesDifferentLiveMigrationDefaults() {
        val file = File(temporary.root, "legacy-journal.json")
        val proposed = state().copy(wallpaperIds = emptyMap(),
            transactionId = "00000000-0000-0000-0000-000000000124")
        val committed = proposed.copy(wallpaperIds = mapOf("home" to 201))
        file.writeText(legacy(committed))
        File(temporary.root, "yoru-pending-apply.json").writeText(legacy(proposed))
        val store = RotationStore(file)
        assertNotEquals(store.read().liveOwnedSurfaces, store.readPendingApply().liveOwnedSurfaces)
        assertTrue(store.reconcilePendingApply(store.read()))
        assertFalse(store.hasPendingApply())
        assertEquals(committed.rotations, store.read().rotations)
    }

    private fun legacy(state: StoredState): String {
        val envelope = JSONObject(RotationCodec.encode(state)).put("schema_version", 2)
        val payload = JSONObject(envelope.getString("payload"))
        listOf("live_owned", "live_scenes", "live_request", "pause_reason").forEach(payload::remove)
        val text = payload.toString()
        val checksum = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return envelope.put("payload", text).put("sha256", checksum).toString()
    }

    private fun rewrite(change: (JSONObject) -> Unit): String {
        val envelope = JSONObject(RotationCodec.encode(state()))
        val payload = JSONObject(envelope.getString("payload"))
        change(payload)
        val text = payload.toString()
        val checksum = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return envelope.put("payload", text).put("sha256", checksum).toString()
    }

    private fun rejected(action: () -> Unit) {
        try {
            action()
            fail("Invalid saved history was accepted")
        } catch (expected: Exception) {
            // JSON/format/validation failures must leave repair and recovery explicit.
        }
    }
}
