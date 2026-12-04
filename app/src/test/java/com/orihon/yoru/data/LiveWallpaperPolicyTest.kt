package com.orihon.yoru.data

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class LiveWallpaperPolicyTest {
    private val date = LocalDate.of(2026, 12, 4)
    private val home = setOf(WallpaperSurface.HOME)
    private val lock = setOf(WallpaperSurface.LOCK)
    private val both = WallpaperSurface.entries.toSet()
    private val held = mapOf(WallpaperSurface.HOME to 101, WallpaperSurface.LOCK to 102)
    private val available = setOf(101, 102, 103)
    private fun request(surfaces: Set<WallpaperSurface> = home) = LiveDailyRequest(
        "00000000-0000-0000-0000-000000000001", date, 103, surfaces)
    private fun state(auto: Boolean = true, target: WallpaperTarget = WallpaperTarget.HOME) =
        LiveSelectionState(auto, target, held)
    private fun choose(engine: Set<WallpaperSurface>, state: LiveSelectionState, preview: Boolean = false,
                       ids: Set<Int> = available, proposal: Int? = 103) =
        chooseLiveScene(date, engine, preview, state, ids, proposal, proposalRecordable = true)

    @Test fun formerLiveHomeCannotBecomeAnUnownedFirstStaticApply() {
        assertEquals(home, lostWallpaperOwnership(home, home, emptyMap(), emptySet(), 500, 501))
    }

    @Test fun aSeparateDefaultLockWithIdZeroIsNotAnInheritedLiveSurface() {
        assertFalse(lockInheritsLiveHome(true, 0, false))
        assertFalse(lockInheritsLiveHome(true, 23, false))
        assertFalse(lockInheritsLiveHome(false, -1, false))
        assertFalse(lockInheritsLiveHome(true, -1, true))
        assertTrue(lockInheritsLiveHome(true, -1, false))
        assertTrue(lostWallpaperOwnership(lock, emptySet(), mapOf("home" to 10, "lock" to 0),
            emptySet(), 11, 0).isEmpty())
    }

    @Test fun firstLegacyEnableOrTodayWithRedactedMetadataRequiresAnExplicitStaticApply() {
        assertEquals(RotationPauseReason.WALLPAPER_UNVERIFIED,
            legacyDestinationPauseReason(home, both, emptySet(), emptyMap(), emptySet(), 10, 0))
        assertEquals(RotationPauseReason.WALLPAPER_UNVERIFIED,
            legacyDestinationPauseReason(lock, both, emptySet(), mapOf("lock" to 0), emptySet(), 10, 0))
    }

    @Test fun confirmedLegacyStaticOwnershipCanContinueUntilItsIdsChange() {
        val known = mapOf("home" to 10, "lock" to -1)
        assertNull(legacyDestinationPauseReason(both, both, emptySet(), known, emptySet(), 10, -1))
        assertEquals(RotationPauseReason.WALLPAPER_UNVERIFIED,
            legacyDestinationPauseReason(both, both, emptySet(), known, emptySet(), 11, -1))
        assertNull(legacyDestinationPauseReason(lock, both, emptySet(), mapOf("lock" to 12), emptySet(), 99, 12))
    }

    @Test fun aPositivelyIdentifiedLegacyLiveComponentCannotRouteToStatic() {
        assertEquals(RotationPauseReason.LEGACY_LIVE_UNAVAILABLE,
            legacyDestinationPauseReason(home, emptySet(), home, mapOf("home" to 10), emptySet(), 10, 12))
        assertNull(legacyDestinationPauseReason(lock, lock, home, mapOf("lock" to 12), home, 10, 12))
        assertFalse(hasStaticWallpaperProof(WallpaperSurface.HOME, mapOf("home" to 10), home, 10, 12))
    }

    @Test fun legacyCompatibilityFrameHoldsAnImageWithoutFollowingNewDailyProposals() {
        assertEquals(101, legacyHeldScene(null, 101, null, 103, available))
        assertEquals(102, legacyHeldScene(102, 101, null, 103, available))
        assertEquals(103, legacyHeldScene(null, null, null, 103, available))
        assertEquals(102, legacyHeldScene(null, null, 102, 103, available))
        assertNull(legacyHeldScene(101, 102, null, 103, setOf(102, 103)))
    }

    @Test fun independentLiveLockLossIsDetectedWithoutReadingHomePixelsOrIds() {
        assertEquals(lock, lostWallpaperOwnership(lock, lock, emptyMap(), home, 500, 501))
        assertTrue(lostWallpaperOwnership(lock, home, emptyMap(), emptySet(), 500, 501).isEmpty())
    }

    @Test fun independentLockOwnershipDoesNotDependOnAnExcludedHome() {
        assertTrue(lostWallpaperOwnership(lock, home, mapOf("lock" to 501), emptySet(), 999, 501).isEmpty())
        assertEquals(lock, lostWallpaperOwnership(lock, home, mapOf("lock" to 501), emptySet(), 999, 502))
    }

    @Test fun inheritedStaticLockStillDependsOnItsRecordedHome() {
        assertEquals(lock, lostWallpaperOwnership(lock, emptySet(), mapOf("home" to 10, "lock" to -1),
            emptySet(), 11, -1))
    }

    @Test fun explicitlyInstalledYoruLiveComponentSupersedesOldStaticOwnership() {
        assertTrue(lostWallpaperOwnership(both, emptySet(), mapOf("home" to 1, "lock" to 2), both, 10, -1).isEmpty())
    }

    @Test fun homeEngineHoldsWhileIndependentLockReceivesTheDailyDraw() {
        val input = state(target = WallpaperTarget.LOCK)
        val homeFrame = choose(home, input)
        assertEquals(101, homeFrame.sceneId)
        assertFalse(homeFrame.recordDaily)
        val lockFrame = choose(lock, input)
        assertEquals(103, lockFrame.sceneId)
        assertTrue(lockFrame.recordDaily)
    }

    @Test fun lockEngineHoldsWhenOnlyHomeWasRequested() {
        val result = choose(lock, state())
        assertEquals(102, result.sceneId)
        assertFalse(result.recordDaily)
    }

    @Test fun aSharedEngineCannotHonorEitherSingleDestination() {
        for (target in listOf(WallpaperTarget.HOME, WallpaperTarget.LOCK)) {
            val result = choose(both, state(target = target))
            assertEquals(LiveSelectionReason.SHARED_DESTINATION, result.reason)
            assertEquals(101, result.sceneId)
            assertFalse(result.recordDaily)
        }
        assertTrue(choose(both, state(target = WallpaperTarget.BOTH)).recordDaily)
    }

    @Test fun excludedOrPausedInitialFrameBootstrapsWithoutConsumingDailyHistory() {
        for (input in listOf(state(auto = false), state(target = WallpaperTarget.LOCK),
                state().copy(manualDate = date, manualSceneId = 102, manualTarget = WallpaperTarget.LOCK))) {
            val result = choose(home, input.copy(heldScenes = emptyMap()))
            assertEquals(103, result.sceneId)
            assertEquals(LiveSelectionReason.BOOTSTRAP, result.reason)
            assertFalse(result.recordDaily)
        }
    }

    @Test fun anyManualChoicePausesAutomaticLiveSelectionForThatDate() {
        for (target in WallpaperTarget.entries) {
            val result = choose(home, state().copy(manualDate = date, manualSceneId = 102, manualTarget = target))
            assertEquals(101, result.sceneId)
            assertFalse(result.recordDaily)
        }
    }

    @Test fun explicitTodayIsDistinctFromBootstrapEvenWithAutomaticModeOff() {
        val result = choose(home, state(auto = false).copy(request = request()))
        assertEquals(103, result.sceneId)
        assertTrue(result.recordDaily)
        assertEquals(home, result.completedRequestSurfaces)
        assertEquals(LiveSelectionReason.EXPLICIT, result.reason)
    }

    @Test fun independentEngineCompletesOnlyItsPartOfAnExplicitBothRequest() {
        val input = state(auto = false, target = WallpaperTarget.BOTH).copy(request = request(both))
        assertEquals(home, choose(home, input).completedRequestSurfaces)
        assertEquals(lock, choose(lock, input).completedRequestSurfaces)
    }

    @Test fun anExplicitRequestCanOverrideTheManualPauseOnlyForItsProposedFrame() {
        val input = state(auto = false).copy(manualDate = date, manualSceneId = 102,
            manualTarget = WallpaperTarget.LOCK, request = request())
        val result = choose(home, input)
        assertEquals(103, result.sceneId)
        assertEquals(LiveSelectionReason.EXPLICIT, result.reason)
        assertTrue(result.recordDaily)
        assertEquals(home, result.completedRequestSurfaces)
        // The caller still has the original pause until a successful post commits.
        assertEquals(date, input.manualDate)
        assertEquals(request(), input.request)
    }

    @Test fun completedPartOfBothRequestDoesNotShrinkItsAuthorizedScope() {
        val input = state(auto = false, target = WallpaperTarget.BOTH).copy(request = request(home))
        val result = choose(both, input)
        assertEquals(103, result.sceneId)
        assertEquals(home, result.completedRequestSurfaces)
        assertEquals(LiveSelectionReason.EXPLICIT, result.reason)
    }

    @Test fun explicitSingleSurfaceRequestWaitsIfItsEngineBecomesShared() {
        val input = state(auto = false).copy(request = request())
        val result = choose(both, input)
        assertEquals(101, result.sceneId)
        assertEquals(LiveSelectionReason.SHARED_DESTINATION, result.reason)
        assertTrue(result.completedRequestSurfaces.isEmpty())
        assertFalse(result.recordDaily)
        assertEquals(request(), input.request)
    }

    @Test fun initialManualFrameForTheActualEngineDoesNotConsumeDailyHistory() {
        val input = state().copy(heldScenes = emptyMap(), manualDate = date, manualSceneId = 102,
            manualTarget = WallpaperTarget.HOME)
        val result = choose(home, input)
        assertEquals(102, result.sceneId)
        assertEquals(LiveSelectionReason.BOOTSTRAP, result.reason)
        assertFalse(result.recordDaily)
    }

    @Test fun aManualHomeSplitPreservesTheLegacySharedSceneOnTheRemainingLockEngine() {
        val carried = rememberSharedLiveScene(mapOf(WallpaperSurface.HOME to 101), 101)
        val input = state(target = WallpaperTarget.LOCK).copy(heldScenes = carried,
            manualDate = date, manualSceneId = 103, manualTarget = WallpaperTarget.HOME)
        val lockFrame = choose(lock, input)
        assertEquals(101, lockFrame.sceneId)
        assertFalse(lockFrame.recordDaily)
        assertEquals(LiveSelectionReason.HELD, lockFrame.reason)
    }

    @Test fun previewCannotConsumeAnExplicitRequestOrDailyDraw() {
        val result = choose(home, state().copy(request = request()), preview = true)
        assertEquals(103, result.sceneId)
        assertFalse(result.recordDaily)
        assertTrue(result.completedRequestSurfaces.isEmpty())
    }

    @Test fun aChangedProposalCannotSilentlyFulfillAnOlderExplicitRequest() {
        val result = choose(home, state(auto = false).copy(request = request()), proposal = 102)
        assertEquals(101, result.sceneId)
        assertEquals(LiveSelectionReason.REQUEST_UNAVAILABLE, result.reason)
        assertFalse(result.recordDaily)
        assertTrue(result.completedRequestSurfaces.isEmpty())
    }

    @Test fun missingHeldArtworkDoesNotAuthorizeSubstitutionWhilePaused() {
        val result = choose(home, state(auto = false), ids = setOf(102, 103))
        assertNull(result.sceneId)
        assertFalse(result.recordDaily)
    }

    @Test fun unknownEngineDestinationCannotConsumeHistoryOrAnExplicitRequest() {
        val result = choose(emptySet(), state().copy(request = request()))
        assertFalse(result.recordDaily)
        assertTrue(result.completedRequestSurfaces.isEmpty())
    }

    @Test fun yesterdayRequestCannotOverrideTodaysPausedSelection() {
        val result = choose(home, state(auto = false).copy(request = request().copy(date = date.minusDays(1))))
        assertEquals(101, result.sceneId)
        assertFalse(result.recordDaily)
        assertTrue(result.completedRequestSurfaces.isEmpty())
    }
}
