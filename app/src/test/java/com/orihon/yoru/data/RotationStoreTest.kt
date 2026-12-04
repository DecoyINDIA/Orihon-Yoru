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
        val envelope = JSONObject(RotationCodec.encode(state())).put("schema_version", 3)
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
        assertEquals(state(), migrated)
        assertEquals(setOf(1, 2, 9, 366), migrated.cycle.usedIds)
        assertEquals(366, migrated.cycle.lastSceneId)
        val upgraded = RotationCodec.encode(migrated)
        assertEquals(2, JSONObject(upgraded).getInt("schema_version"))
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
