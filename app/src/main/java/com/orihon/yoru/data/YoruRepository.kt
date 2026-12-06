package com.orihon.yoru.data

import android.content.Context
import com.orihon.yoru.core.ClockSettings
import com.orihon.yoru.core.RotationEngine
import com.orihon.yoru.core.RotationResult
import com.orihon.yoru.core.RotationStatus
import com.orihon.yoru.platform.ArtworkLoader
import com.orihon.yoru.platform.RotationScheduler
import com.orihon.yoru.platform.WallpaperActions
import com.orihon.yoru.platform.WallpaperSnapshot
import com.orihon.yoru.platform.WallpaperObservation
import com.orihon.yoru.platform.WallpaperPreflightException
import com.orihon.yoru.platform.YoruWallpaperService
import java.io.File
import java.security.SecureRandom
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One application-owned instance serializes every selection, OS apply and atomic state write.
 * Per-year ledgers survive correcting an accidentally advanced device year without forgetting
 * that year's earlier scenes. Manual gallery choices do not consume annual selections.
 */
class YoruRepository(context: Context) {
    private val context = context.applicationContext
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Unit>()
    private val store = RotationStore(File(this.context.filesDir, "yoru-history.json"))
    private val loader = ArtworkLoader(this.context)
    private var saved: StoredState? = null
    private var scenes: List<YoruScene> = emptyList()
    private var corrupt = false
    private val mutableState = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = mutableState.asStateFlow()
    private val clockStore = ClockStore(this.context)
    private val mutableClock = MutableStateFlow(ClockSettings())
    /** The live wallpaper clock shown on Home. Static wallpapers stay artwork-only. */
    val clock: StateFlow<ClockSettings> = mutableClock.asStateFlow()

    init {
        scope.launch {
            mutableClock.value = clockStore.read()
            mutex.withLock {
                try {
                    scenes = readCatalogue(this@YoruRepository.context)
                    check(store.exists() || !store.hasPendingApply()) { "Saved history is missing after an interrupted change" }
                    saved = if (store.exists()) store.read() else StoredState(SecureRandom().nextLong()).also(store::write)
                    if (store.hasPendingApply()) {
                        check(store.reconcilePendingApply(requireNotNull(saved))) {
                            "Previous wallpaper application was not confirmed"
                        }
                        // The main state commits only after OS success. A crash between that
                        // commit and journal deletion needs cleanup, not a new selection.
                    }
                    expireLiveRequest(LocalDate.now())
                    publish()
                } catch (_: Exception) {
                    corrupt = true
                    publish(CORRUPT_MESSAGE)
                } finally {
                    ready.complete(Unit)
                }
            }
            RotationScheduler.ensureScheduled(this@YoruRepository.context, schedulingRequired())
        }
    }

    /** Saves the clock and redraws a visible live wallpaper. Returns false if it was not saved. */
    suspend fun setClock(value: ClockSettings): Boolean {
        ready.await()
        val next = value.normalized()
        val saved = withContext(Dispatchers.IO) { runCatching { clockStore.write(next) }.getOrDefault(false) }
        if (saved) {
            mutableClock.value = next
            YoruWallpaperService.refresh(context)
        }
        return saved
    }

    suspend fun markWelcomed(): Result<Unit> = change { copy(welcomed = true) }

    suspend fun toggleFavorite(id: Int): Result<Unit> = change {
        require(scenes.any { it.id == id && it.available }) { "This artwork is not installed." }
        copy(favorites = if (id in favorites) favorites - id else favorites + id)
    }

    suspend fun setTarget(target: WallpaperTarget): Result<Unit> = change {
        copy(target = target, liveDailyRequest = null)
    }.also {
        if (it.isSuccess) RotationScheduler.reschedule(context, schedulingRequired(), immediate = true)
    }

    suspend fun setRotationEnabled(enabled: Boolean): Result<Unit> = operation {
        healthy()
        val current = requireNotNull(saved)
        val observed = if (enabled) WallpaperActions.observe(context) else null
        if (observed != null) {
            requireLegacyDestinationProof(current, current.target.surfaces(), observed)
        }
        persist(current.copy(autoRotation = enabled,
            wallpaperIds = if (enabled && WallpaperActions.supportsLiveRotation) emptyMap() else current.wallpaperIds,
            manualDate = null, manualSceneId = null, manualTarget = null,
            liveOwnedSurfaces = observed?.liveSurfaces ?: current.liveOwnedSurfaces,
            liveDailyRequest = null, rotationPauseReason = null))
    }.also {
        if (it.isSuccess) {
            RotationScheduler.reschedule(context, schedulingRequired(), immediate = enabled)
            YoruWallpaperService.refresh(context)
        }
    }

    suspend fun refresh() {
        operation {
            if (!corrupt) expireLiveRequest(LocalDate.now())
            publish(if (corrupt) CORRUPT_MESSAGE else state.value.lastError)
        }
    }

    /** A deliberate gallery selection may repeat. It pauses the daily change for this civil day. */
    suspend fun applyScene(id: Int, target: WallpaperTarget = state.value.target): Result<Unit> = operation {
        val date = LocalDate.now()
        val scene = availableScene(id) ?: error("This artwork is not installed.")
        if (corrupt) {
            applyStatic(scene, target, date)
            mutableState.value = state.value.copy(currentScene = scene, lastError = CORRUPT_MESSAGE, currentIsManual = true)
        } else {
            val current = requireNotNull(saved)
            // A deliberate static Home change may move the previous shared live
            // engine to Lock. Preserve that excluded surface's known ownership
            // and held image, including legacy histories that named Home only.
            // Failure to read metadata cannot forbid an explicit manual action.
            val observed = try { WallpaperActions.observe(context) } catch (_: Exception) { null }
            val next = current.copy(manualDate = date, manualSceneId = id, manualTarget = target,
                lastAppliedSceneId = id, lastAppliedTarget = target, transactionId = UUID.randomUUID().toString(),
                liveOwnedSurfaces = (current.liveOwnedSurfaces + observed?.liveSurfaces.orEmpty()) - target.surfaces(),
                liveSceneIds = if (observed?.sharedLiveEngine == true)
                    rememberSharedLiveScene(current.liveSceneIds, current.lastLiveSceneId)
                    else current.liveSceneIds,
                liveDailyRequest = null,
                rotationPauseReason = null)
            val ownership = applyStatic(scene, target, date) { store.prepareApply(next) }
            commitApplied(recordStaticApplication(next, target, ownership))
        }
        YoruWallpaperService.refresh(context)
    }.also { if (it.isSuccess) RotationScheduler.reschedule(context, schedulingRequired()) }

    /** Explicitly set the proposed daily artwork and record the draw only after Android accepts it. */
    suspend fun applyToday(): Result<Unit> = operation {
        healthy()
        applyDaily(automatic = false)
    }.also { if (it.isSuccess) RotationScheduler.reschedule(context, schedulingRequired()) }

    /** Worker entry point; a disabled/corrupt history cannot silently restart rotation. */
    suspend fun runAutomaticRotation(): Result<Unit> = operation {
        healthy()
        if (requireNotNull(saved).autoRotation) applyDaily(automatic = true)
    }

    suspend fun schedulingRequired(): Boolean {
        ready.await()
        return mutex.withLock { !corrupt && saved?.autoRotation == true }
    }

    /**
     * The live renderer supplies a callback which returns true only after unlockCanvasAndPost.
     * Picker previews never persist. The same mutex also guards static workers and gallery actions.
     */
    suspend fun presentLiveFrame(preview: Boolean, wallpaperFlags: () -> Int? = { null },
                                 render: (YoruScene?) -> Boolean): Result<Unit> = operation {
        val date = LocalDate.now()
        val initial = saved
        if (preview || corrupt || initial == null) {
            val scene = if (preview && !corrupt && initial != null) proposal(date, initial).sceneId?.let(::availableScene)
                else initial?.lastLiveSceneId?.let(::availableScene)
            check(render(scene)) { "Wallpaper surface is temporarily unavailable." }
            return@operation
        }
        expireLiveRequest(date)
        var current = requireNotNull(saved)
        if (!WallpaperActions.supportsLiveRotation) {
            presentLegacyHeldFrame(date, current, render)
            return@operation
        }
        val observed = WallpaperActions.observe(context)
        val engine = WallpaperActions.engineSurfaces(observed, wallpaperFlags())
        if (current.autoRotation && ownershipLost(current, current.target.surfaces(), observed)) {
            pauseAutomatic(RotationPauseReason.WALLPAPER_CHANGED)
            current = requireNotNull(saved)
        }
        if (engine.isEmpty() || !observed.liveSurfaces.containsAll(engine)) {
            // An unbound/retired engine may still receive a callback. It cannot
            // claim ownership or consume history, even if its surface accepts pixels.
            check(render(heldCompatibilityScene(current, date))) { "Wallpaper surface is temporarily unavailable." }
            return@operation
        }
        // Component metadata confirms installation separately from presentation.
        // Persist it before the first draw so an intervening outside replacement
        // cannot turn the next worker into an unguarded first static application.
        val ownership = current.copy(liveOwnedSurfaces = current.liveOwnedSurfaces + engine,
            wallpaperIds = current.wallpaperIds.filterKeys { key -> engine.none { it.key == key } })
        if (ownership != current) { persist(ownership); current = ownership }
        if ((current.autoRotation || current.liveDailyRequest != null) &&
            sharedDestinationConflict(engine, current.target.surfaces())) {
            pauseAutomatic(RotationPauseReason.SHARED_LIVE_DESTINATION)
            current = requireNotNull(saved)
        }
        val result = proposal(date, current)
        val choice = chooseLiveScene(date, engine, false,
            LiveSelectionState(current.autoRotation, current.target, current.liveSceneIds,
                current.manualDate, current.manualSceneId, current.manualTarget, current.liveDailyRequest),
            scenes.filter { it.available }.mapTo(mutableSetOf()) { it.id }, result.sceneId,
            result.status in setOf(RotationStatus.SELECTED, RotationStatus.ALREADY_SELECTED))
        val scene = choice.sceneId?.let(::availableScene)
        val sceneChanged = scene != null && engine.any { current.liveSceneIds[it] != scene.id }
        val remainingRequest = current.liveDailyRequest?.let { request ->
            (request.surfaces - choice.completedRequestSurfaces).takeIf { it.isNotEmpty() }
                ?.let { request.copy(surfaces = it) }
        }
        val candidate = current.copy(
            rotations = if (choice.recordDaily) current.rotations + (date.year to result.state) else current.rotations,
            cycle = if (choice.recordDaily) result.cycle else current.cycle,
            lastLiveSceneId = if (sceneChanged || choice.reason == LiveSelectionReason.EXPLICIT)
                scene?.id ?: current.lastLiveSceneId else current.lastLiveSceneId,
            liveSceneIds = if (scene != null) current.liveSceneIds + engine.associateWith { scene.id } else current.liveSceneIds,
            liveDailyRequest = remainingRequest,
            manualDate = if (choice.reason == LiveSelectionReason.EXPLICIT) null else current.manualDate,
            manualSceneId = if (choice.reason == LiveSelectionReason.EXPLICIT) null else current.manualSceneId,
            manualTarget = if (choice.reason == LiveSelectionReason.EXPLICIT) null else current.manualTarget,
            rotationPauseReason = if (choice.reason == LiveSelectionReason.EXPLICIT) null else current.rotationPauseReason,
        )
        val pending = scene != null && candidate != current
        val next = if (pending) candidate.copy(transactionId = UUID.randomUUID().toString()) else candidate
        if (pending) store.prepareApply(next)
        if (!render(scene)) {
            if (pending) store.clearPendingApply()
            error("Wallpaper surface is temporarily unavailable.")
        }
        val afterPost = WallpaperActions.observe(context)
        val componentInstanceChanged = lostWallpaperOwnership(engine, emptySet(),
            mapOf("home" to observed.ids.homeId, "lock" to observed.ids.lockId), emptySet(),
            afterPost.ids.homeId, afterPost.ids.lockId).isNotEmpty()
        if (!afterPost.liveSurfaces.containsAll(engine) ||
            WallpaperActions.engineSurfaces(afterPost, wallpaperFlags()) != engine ||
            componentInstanceChanged ||
            (current.autoRotation && ownershipLost(current, current.target.surfaces(), afterPost))) {
            // A positive post followed by lost ownership is an ambiguous apply.
            // Preserve its journal rather than clearing a possibly shown daily draw.
            if (pending) error("Live wallpaper ownership changed during presentation; its transaction is unconfirmed.")
            pauseAutomatic(RotationPauseReason.WALLPAPER_CHANGED)
            return@operation
        }
        if (pending) commitApplied(next) else publish()
        if (choice.reason == LiveSelectionReason.SHARED_DESTINATION) publish(SHARED_LIVE_MESSAGE)
        else if (choice.reason == LiveSelectionReason.REQUEST_UNAVAILABLE) publish("The requested daily artwork is unavailable. Its live request has not been consumed.")
        if (LocalDate.now() != date) YoruWallpaperService.refresh(context)
    }

    /** Retains an already-selected legacy engine without claiming it is the current OS wallpaper. */
    private fun presentLegacyHeldFrame(date: LocalDate, initial: StoredState, render: (YoruScene?) -> Boolean) {
        var current = initial
        if (current.autoRotation) {
            val observed = try { WallpaperActions.observe(context) } catch (_: Exception) { null }
            val reason = if (observed == null) RotationPauseReason.WALLPAPER_UNVERIFIED
                else legacyDestinationFailure(current, current.target.surfaces(), observed)
            if (reason != null) {
                pauseAutomatic(reason)
                current = requireNotNull(saved)
            }
        }
        if (current.liveDailyRequest != null) {
            pauseAutomatic(RotationPauseReason.LEGACY_LIVE_UNAVAILABLE)
            current = requireNotNull(saved)
        }
        val scene = heldCompatibilityScene(current, date)
        // last_live is only a compatibility hold here. It is not a component/ID
        // binding, and schema3 never infers ownership from it. All daily state,
        // surface ownership, live_scenes and pending requests remain unchanged.
        val candidate = current.copy(lastLiveSceneId = scene?.id ?: current.lastLiveSceneId)
        val pending = scene != null && candidate != current
        val next = if (pending) candidate.copy(transactionId = UUID.randomUUID().toString()) else candidate
        if (pending) store.prepareApply(next)
        if (!render(scene)) {
            if (pending) store.clearPendingApply()
            error("Wallpaper surface is temporarily unavailable.")
        }
        if (pending) commitApplied(next) else publish()
    }

    private fun heldCompatibilityScene(current: StoredState, date: LocalDate): YoruScene? {
        val manual = current.manualSceneId.takeIf { current.manualDate == date && current.manualTarget != WallpaperTarget.LOCK }
        return legacyHeldScene(current.liveSceneIds[WallpaperSurface.HOME], current.lastLiveSceneId, manual,
            proposal(date, current).sceneId, scenes.filter { it.available }.mapTo(mutableSetOf()) { it.id })?.let(::availableScene)
    }

    private suspend fun change(transform: StoredState.() -> StoredState): Result<Unit> = operation {
        healthy()
        persist(requireNotNull(saved).transform())
    }

    private suspend fun operation(block: suspend () -> Unit): Result<Unit> {
        ready.await()
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                // Cancellation after Android applies a bitmap must not skip its history commit.
                withContext(NonCancellable) {
                    val hadPending = store.hasPendingApply()
                    try {
                        block()
                        Result.success(Unit)
                    } catch (failure: Exception) {
                        if (!hadPending && failure is WallpaperPreflightException) store.clearPendingApply()
                        if (store.hasPendingApply()) corrupt = true
                        publish(if (corrupt) CORRUPT_MESSAGE else failure.message ?: "The wallpaper could not be changed.")
                        Result.failure(failure)
                    }
                }
            }
        }
    }

    private fun healthy() = check(!corrupt && saved != null) { CORRUPT_MESSAGE }

    private fun availableScene(id: Int): YoruScene? = scenes.firstOrNull {
        it.id == id && it.available
    }

    private fun proposal(date: LocalDate, current: StoredState): RotationResult = RotationEngine.advance(
        date, scenes.filter { it.available }.mapTo(mutableSetOf()) { it.id }, current.seed, current.rotations[date.year], current.cycle,
    )

    private fun applyDaily(automatic: Boolean) {
        repeat(2) {
            val date = LocalDate.now()
            expireLiveRequest(date)
            val current = requireNotNull(saved)
            if (automatic && current.manualDate == date) return
            val observed = WallpaperActions.observe(context)
            val targeted = current.target.surfaces()
            requireLegacyDestinationProof(current, targeted, observed)
            if (automatic && ownershipLost(current, targeted, observed)) {
                pauseAutomatic(RotationPauseReason.WALLPAPER_CHANGED)
                return
            }
            if (observed.sharedLiveEngine && sharedDestinationConflict(WallpaperSurface.entries.toSet(), targeted)) {
                pauseAutomatic(RotationPauseReason.SHARED_LIVE_DESTINATION)
                if (automatic) return
                error(SHARED_LIVE_MESSAGE)
            }
            val selection = proposal(date, current)
            val scene = selection.sceneId?.let { availableScene(it) }
            if (scene == null) {
                error("No unused artwork is installed for this date. Daily history is unchanged.")
            }
            val liveTargets = targeted.intersect(observed.liveSurfaces)
            val staticTargets = targeted - liveTargets
            val request = if (!automatic && liveTargets.isNotEmpty()) LiveDailyRequest(
                UUID.randomUUID().toString(), date, scene.id, liveTargets) else current.liveDailyRequest
            val routed = current.copy(liveOwnedSurfaces = current.liveOwnedSurfaces + liveTargets,
                wallpaperIds = current.wallpaperIds.filterKeys { key -> liveTargets.none { it.key == key } },
                liveDailyRequest = request)
            if (staticTargets.isEmpty()) {
                if (routed != current) persist(routed)
                YoruWallpaperService.refresh(context)
                return
            }
            val target = staticTargets.target()
            val expected = routed.wallpaperIds.filterKeys { key -> staticTargets.any { it.key == key } }
            if (automatic && selection.status != RotationStatus.SELECTED &&
                current.lastAppliedSceneId == scene.id && current.lastAppliedTarget == target && expected.isNotEmpty()) {
                if (routed != current) persist(routed)
                if (liveTargets.isNotEmpty()) YoruWallpaperService.refresh(context)
                if (selection.status != RotationStatus.ALREADY_SELECTED) publish("No unused artwork is installed for this date. The current artwork is held.")
                return
            }
            // The draw really was shown. Record it in its own year's ledger even if the civil
            // date crossed midnight during the OS call; then immediately select the new day.
            val next = routed.copy(rotations = current.rotations + (date.year to selection.state), cycle = selection.cycle,
                manualDate = null, manualSceneId = null, manualTarget = null,
                lastAppliedSceneId = scene.id, lastAppliedTarget = target, transactionId = UUID.randomUUID().toString(),
                liveOwnedSurfaces = routed.liveOwnedSurfaces - staticTargets,
                rotationPauseReason = if (!automatic) null else routed.rotationPauseReason)
            val ownership = applyStatic(scene, target, date) {
                if (automatic) {
                    val latest = WallpaperActions.observe(context)
                    val changedDuringDecode = lostWallpaperOwnership(staticTargets, emptySet(),
                        mapOf("home" to observed.ids.homeId, "lock" to observed.ids.lockId), emptySet(),
                        latest.ids.homeId, latest.ids.lockId).isNotEmpty()
                    if (ownershipLost(current, targeted, latest) || changedDuringDecode) {
                        pauseAutomatic(RotationPauseReason.WALLPAPER_CHANGED)
                        error(OWNERSHIP_MESSAGE)
                    }
                    check(latest.liveSurfaces.intersect(targeted) == liveTargets &&
                        latest.sharedLiveEngine == observed.sharedLiveEngine) { "Wallpaper destinations changed before application. No daily draw was consumed." }
                }
                store.prepareApply(next)
            }
            commitApplied(recordStaticApplication(next, target, ownership))
            if (liveTargets.isNotEmpty()) YoruWallpaperService.refresh(context)
            if (LocalDate.now() == date) return
        }
        error("The date changed during the wallpaper update. The next check will reconcile it.")
    }

    private fun ownershipLost(current: StoredState, targeted: Set<WallpaperSurface>, observed: WallpaperObservation): Boolean =
        lostWallpaperOwnership(targeted, current.liveOwnedSurfaces, current.wallpaperIds,
            observed.liveSurfaces, observed.ids.homeId, observed.ids.lockId).isNotEmpty()

    private fun legacyDestinationFailure(current: StoredState, targeted: Set<WallpaperSurface>,
                                         observed: WallpaperObservation): RotationPauseReason? =
        legacyDestinationPauseReason(targeted, observed.unverifiedSurfaces, observed.unsupportedLiveSurfaces,
            current.wallpaperIds, current.liveOwnedSurfaces, observed.ids.homeId, observed.ids.lockId)

    private fun requireLegacyDestinationProof(current: StoredState, targeted: Set<WallpaperSurface>,
                                              observed: WallpaperObservation) {
        val reason = legacyDestinationFailure(current, targeted, observed) ?: return
        pauseAutomatic(reason)
        error(reason.message())
    }

    private fun pauseAutomatic(reason: RotationPauseReason) {
        val current = requireNotNull(saved)
        val next = current.copy(autoRotation = false, rotationPauseReason = reason,
            liveDailyRequest = if (reason == RotationPauseReason.WALLPAPER_CHANGED) null else current.liveDailyRequest)
        if (next != current) {
            persist(next)
            RotationScheduler.reschedule(context, false)
        }
        publish()
    }

    /** Date expiry is a cancellation, never evidence that an invisible frame was presented. */
    private fun expireLiveRequest(date: LocalDate) {
        val current = saved ?: return
        if (current.liveDailyRequest?.date?.let { it != date } == true) {
            persist(current.copy(liveDailyRequest = null))
        }
    }

    private fun applyStatic(scene: YoruScene?, target: WallpaperTarget, expectedDate: LocalDate,
                            beforeApply: () -> Unit = {}): WallpaperSnapshot {
        WallpaperActions.requireCanApply(context)
        val metrics = context.resources.displayMetrics
        val width = minOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(360)
        val height = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(800)
        val scale = minOf(1.0, 1440.0 / width, 3200.0 / height)
        val image = loader.render(scene, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1))
        return try {
            check(LocalDate.now() == expectedDate) { "The date changed before the wallpaper could be applied. Please try again." }
            beforeApply()
            WallpaperActions.apply(context, image, target)
        } finally {
            image.recycle()
        }
    }

    private fun persist(next: StoredState) {
        store.write(next)
        saved = next
        publish()
    }

    private fun recordStaticApplication(next: StoredState, target: WallpaperTarget,
                                        snapshot: WallpaperSnapshot): StoredState = next.copy(
        wallpaperIds = updateWallpaperOwnership(next.wallpaperIds, target, snapshot.homeId, snapshot.lockId),
    )

    private fun commitApplied(next: StoredState) {
        store.write(next)
        saved = next
        store.clearPendingApply()
        publish()
    }

    private fun publish(error: String? = null) {
        val date = LocalDate.now()
        val value = saved
        val manual = value?.takeIf { it.manualDate == date }?.manualSceneId?.let { availableScene(it) }
        val proposed = if (!corrupt && value != null) proposal(date, value).sceneId?.let { availableScene(it) } else null
        mutableState.value = AppState(scenes, manual ?: proposed,
            value?.favorites.orEmpty().toSet(), value?.autoRotation == true && !corrupt,
            value?.target ?: WallpaperTarget.HOME, value?.welcomed ?: false,
            error ?: value?.rotationPauseReason?.message(), corrupt, loading = false, currentIsManual = manual != null,
            liveApplyPending = !corrupt && value?.liveDailyRequest?.date == date)
    }

    private fun RotationPauseReason.message(): String = when (this) {
        RotationPauseReason.WALLPAPER_CHANGED -> OWNERSHIP_MESSAGE
        RotationPauseReason.SHARED_LIVE_DESTINATION -> SHARED_LIVE_MESSAGE
        RotationPauseReason.WALLPAPER_UNVERIFIED -> UNVERIFIED_MESSAGE
        RotationPauseReason.LEGACY_LIVE_UNAVAILABLE -> LEGACY_LIVE_MESSAGE
    }

    companion object {
        private const val CORRUPT_MESSAGE = "Saved rotation history could not be confirmed. Daily rotation is paused to protect your no-repeat history. Manual wallpapers remain available."
        private const val OWNERSHIP_MESSAGE = "Daily rotation paused because the wallpaper was changed outside Orihon Yoru."
        private const val SHARED_LIVE_MESSAGE = "Daily rotation is paused because Android shares one live wallpaper between Home and Lock. Choose Both and enable daily rotation, or separate the wallpapers in Android before choosing one screen. Manual static wallpapers remain available."
        private const val UNVERIFIED_MESSAGE = "Android cannot confirm the current wallpaper. Set a static wallpaper from the gallery first, then enable daily rotation. Your history is unchanged."
        private const val LEGACY_LIVE_MESSAGE = "Daily live wallpaper needs Android 14 or later. This live wallpaper keeps its artwork. Set a static wallpaper from the gallery to use daily rotation on this phone."
    }
}
