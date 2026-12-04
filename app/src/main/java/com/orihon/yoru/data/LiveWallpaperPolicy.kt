package com.orihon.yoru.data

import java.time.LocalDate

/** Logical destinations, not an assertion that Android supplies two independent engines. */
internal enum class WallpaperSurface(val key: String) {
    HOME("home"), LOCK("lock");

    companion object {
        fun fromKey(key: String): WallpaperSurface = entries.firstOrNull { it.key == key }
            ?: error("Unknown wallpaper surface")
    }
}

internal fun WallpaperTarget.surfaces(): Set<WallpaperSurface> = when (this) {
    WallpaperTarget.HOME -> setOf(WallpaperSurface.HOME)
    WallpaperTarget.LOCK -> setOf(WallpaperSurface.LOCK)
    WallpaperTarget.BOTH -> WallpaperSurface.entries.toSet()
}

internal fun Set<WallpaperSurface>.target(): WallpaperTarget = when (this) {
    setOf(WallpaperSurface.HOME) -> WallpaperTarget.HOME
    setOf(WallpaperSurface.LOCK) -> WallpaperTarget.LOCK
    WallpaperSurface.entries.toSet() -> WallpaperTarget.BOTH
    else -> error("A wallpaper operation needs at least one known destination")
}

/** A deferred explicit Today action; successful posts remove only the surfaces they present. */
internal data class LiveDailyRequest(
    val id: String,
    val date: LocalDate,
    val sceneId: Int,
    val surfaces: Set<WallpaperSurface>,
)

internal enum class RotationPauseReason(val key: String) {
    WALLPAPER_CHANGED("wallpaper_changed"), SHARED_LIVE_DESTINATION("shared_live_destination"),
    WALLPAPER_UNVERIFIED("wallpaper_unverified"), LEGACY_LIVE_UNAVAILABLE("legacy_live_unavailable");

    companion object {
        fun fromKey(key: String): RotationPauseReason = entries.firstOrNull { it.key == key }
            ?: error("Unknown daily rotation pause reason")
    }
}

internal data class LiveSelectionState(
    val autoRotation: Boolean,
    val target: WallpaperTarget,
    val heldScenes: Map<WallpaperSurface, Int>,
    val manualDate: LocalDate? = null,
    val manualSceneId: Int? = null,
    val manualTarget: WallpaperTarget? = null,
    val request: LiveDailyRequest? = null,
)

internal enum class LiveSelectionReason { PREVIEW, DAILY, EXPLICIT, HELD, BOOTSTRAP, SHARED_DESTINATION, REQUEST_UNAVAILABLE }

internal data class LiveSceneChoice(
    val sceneId: Int?,
    val recordDaily: Boolean = false,
    val completedRequestSurfaces: Set<WallpaperSurface> = emptySet(),
    val reason: LiveSelectionReason,
)

internal fun sharedDestinationConflict(engine: Set<WallpaperSurface>, requested: Set<WallpaperSurface>): Boolean =
    engine.size > 1 && engine.any { it in requested } && !requested.containsAll(engine)

/** Only a negative lock ID denotes an absent independent record; default Lock may have ID zero. */
internal fun lockInheritsLiveHome(homeIsOurs: Boolean, lockId: Int, differentLockComponent: Boolean): Boolean =
    homeIsOurs && lockId < 0 && !differentLockComponent

/** Carry the shared Home scene to Lock before Android splits that engine for a static action. */
internal fun rememberSharedLiveScene(held: Map<WallpaperSurface, Int>, legacyLastScene: Int?): Map<WallpaperSurface, Int> {
    val shared = held[WallpaperSurface.HOME] ?: held[WallpaperSurface.LOCK] ?: legacyLastScene ?: return held
    return held + WallpaperSurface.entries.associateWith { shared }
}

/** A null legacy component response cannot establish static ownership; a prior accepted ID can. */
internal fun hasStaticWallpaperProof(surface: WallpaperSurface, recordedIds: Map<String, Int>,
                                     liveOwned: Set<WallpaperSurface>, homeId: Int, lockId: Int): Boolean {
    if (surface in liveOwned) return false
    val expected = recordedIds[surface.key] ?: return false
    if (expected != if (surface == WallpaperSurface.HOME) homeId else lockId) return false
    if (expected > 0) return true
    return surface == WallpaperSurface.LOCK && expected < 0 && WallpaperSurface.HOME !in liveOwned &&
        recordedIds["home"]?.let { it > 0 && it == homeId } == true
}

internal fun legacyDestinationPauseReason(targeted: Set<WallpaperSurface>, unverified: Set<WallpaperSurface>,
                                         unsupportedLive: Set<WallpaperSurface>, recordedIds: Map<String, Int>,
                                         liveOwned: Set<WallpaperSurface>, homeId: Int, lockId: Int): RotationPauseReason? = when {
    targeted.any { it in unsupportedLive } -> RotationPauseReason.LEGACY_LIVE_UNAVAILABLE
    targeted.any { it in unverified && !hasStaticWallpaperProof(it, recordedIds, liveOwned, homeId, lockId) } ->
        RotationPauseReason.WALLPAPER_UNVERIFIED
    else -> null
}

/** Compatibility rendering is a held image only, with no claim about the current OS component. */
internal fun legacyHeldScene(heldHome: Int?, lastLive: Int?, manual: Int?, proposal: Int?, available: Set<Int>): Int? {
    val held = heldHome ?: lastLive
    if (held != null) return held.takeIf { it in available }
    return (manual ?: proposal)?.takeIf { it in available }
}

/** Pure selection policy. Rendering and persistence are deliberately outside this function. */
internal fun chooseLiveScene(
    date: LocalDate,
    engine: Set<WallpaperSurface>,
    preview: Boolean,
    state: LiveSelectionState,
    availableIds: Set<Int>,
    proposedScene: Int?,
    proposalRecordable: Boolean,
): LiveSceneChoice {
    val heldId = WallpaperSurface.entries.firstNotNullOfOrNull { surface ->
        state.heldScenes[surface].takeIf { surface in engine }
    }
    val held = heldId?.takeIf { it in availableIds }
    val proposal = proposedScene?.takeIf { it in availableIds }
    fun hold(reason: LiveSelectionReason = LiveSelectionReason.HELD): LiveSceneChoice {
        // An unavailable held artwork is not permission to substitute a fresh draw.
        if (heldId != null) return LiveSceneChoice(held, reason = reason)
        val manual = state.manualSceneId?.takeIf {
            state.manualDate == date && state.manualTarget?.surfaces()?.containsAll(engine) == true && it in availableIds
        }
        return LiveSceneChoice(manual ?: proposal, reason = if (reason == LiveSelectionReason.HELD)
            LiveSelectionReason.BOOTSTRAP else reason)
    }
    if (preview) return LiveSceneChoice(proposal ?: held, reason = LiveSelectionReason.PREVIEW)
    if (engine.isEmpty()) return hold()

    val request = state.request?.takeIf { it.date == date && it.surfaces.any { surface -> surface in engine } }
    if (request != null) {
        // The request retains only unfinished destinations. The selected target
        // is its authorization scope; changing that target cancels the request.
        if (sharedDestinationConflict(engine, state.target.surfaces())) return hold(LiveSelectionReason.SHARED_DESTINATION)
        if (request.sceneId != proposal) return hold(LiveSelectionReason.REQUEST_UNAVAILABLE)
        return LiveSceneChoice(proposal, proposalRecordable, request.surfaces.intersect(engine), LiveSelectionReason.EXPLICIT)
    }
    if (state.manualDate == date) return hold()
    if (!state.autoRotation || engine.none { it in state.target.surfaces() }) return hold()
    if (sharedDestinationConflict(engine, state.target.surfaces())) return hold(LiveSelectionReason.SHARED_DESTINATION)
    return LiveSceneChoice(proposal, proposalRecordable, reason = LiveSelectionReason.DAILY)
}

/** An inherited lock image also depends on the recorded home ID. New Yoru live selection is explicit ownership. */
internal fun lostWallpaperOwnership(
    targeted: Set<WallpaperSurface>,
    liveOwned: Set<WallpaperSurface>,
    staticIds: Map<String, Int>,
    currentLive: Set<WallpaperSurface>,
    currentHomeId: Int,
    currentLockId: Int,
): Set<WallpaperSurface> = targeted.filterTo(mutableSetOf()) { surface ->
    when {
        surface in currentLive -> false
        surface in liveOwned -> true
        surface == WallpaperSurface.HOME -> staticIds["home"]?.let { it != currentHomeId } == true
        else -> staticIds["lock"]?.let { expected ->
            expected != currentLockId || (expected < 0 && staticIds["home"]?.let { it != currentHomeId } == true)
        } == true
    }
}
