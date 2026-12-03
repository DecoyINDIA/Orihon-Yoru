package com.orihon.yoru.data

import android.content.Context
import com.orihon.yoru.core.RotationEngine
import com.orihon.yoru.core.RotationResult
import com.orihon.yoru.core.RotationStatus
import com.orihon.yoru.platform.ArtworkLoader
import com.orihon.yoru.platform.RotationScheduler
import com.orihon.yoru.platform.WallpaperActions
import com.orihon.yoru.platform.WallpaperSnapshot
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

    init {
        scope.launch {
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

    suspend fun markWelcomed(): Result<Unit> = change { copy(welcomed = true) }

    suspend fun toggleFavorite(id: Int): Result<Unit> = change {
        require(id in 1..366)
        copy(favorites = if (id in favorites) favorites - id else favorites + id)
    }

    suspend fun setTarget(target: WallpaperTarget): Result<Unit> = change {
        copy(target = target)
    }.also {
        if (it.isSuccess) RotationScheduler.reschedule(context, schedulingRequired(), immediate = true)
    }

    suspend fun setRotationEnabled(enabled: Boolean): Result<Unit> = change {
        copy(autoRotation = enabled, wallpaperIds = if (enabled) emptyMap() else wallpaperIds,
            manualDate = null, manualSceneId = null, manualTarget = null)
    }.also {
        if (it.isSuccess) {
            RotationScheduler.reschedule(context, schedulingRequired(), immediate = enabled)
            YoruWallpaperService.refresh(context)
        }
    }

    suspend fun refresh() {
        ready.await()
        withContext(Dispatchers.IO) { mutex.withLock { publish(if (corrupt) CORRUPT_MESSAGE else state.value.lastError) } }
    }

    /** A deliberate gallery selection may repeat. It pauses the daily change for this civil day. */
    suspend fun applyScene(id: Int, target: WallpaperTarget = state.value.target): Result<Unit> = operation {
        val date = LocalDate.now()
        val scene = availableScene(id, date) ?: error("This artwork is unavailable on this date.")
        if (corrupt) {
            check(id != 366) { "The leap artwork needs a healthy saved history for automatic expiry." }
            applyStatic(scene, target, date)
            mutableState.value = state.value.copy(currentScene = scene, lastError = CORRUPT_MESSAGE, currentIsManual = true)
        } else {
            val current = requireNotNull(saved)
            val next = current.copy(manualDate = date, manualSceneId = id, manualTarget = target,
                lastAppliedSceneId = id, lastAppliedTarget = target, transactionId = UUID.randomUUID().toString())
            val ownership = applyStatic(scene, target, date) { store.prepareApply(next) }
            commitApplied(recordStaticApplication(next, id, target, ownership))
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
        if (!isLeapDay(LocalDate.now())) expireStaticLeapSurfaces()
        if (requireNotNull(saved).autoRotation) applyDaily(automatic = true)
    }

    suspend fun schedulingRequired(): Boolean {
        ready.await()
        return mutex.withLock { !corrupt && saved?.let { it.autoRotation || it.leapWallpapers.isNotEmpty() } == true }
    }

    /**
     * The live renderer supplies a callback which returns true only after unlockCanvasAndPost.
     * Picker previews never persist. The same mutex also guards static workers and gallery actions.
     */
    suspend fun presentLiveFrame(preview: Boolean, render: (YoruScene?) -> Boolean): Result<Unit> = operation {
        val date = LocalDate.now()
        val current = saved
        val manual = current?.takeIf { it.manualDate == date && it.manualTarget != WallpaperTarget.LOCK }
            ?.manualSceneId?.let { availableScene(it, date) }
        val result = if (!corrupt && current != null) proposal(date, current) else null
        val held = current?.lastLiveSceneId?.let { availableScene(it, date) }
        val scene = when {
            manual != null -> manual
            preview -> result?.sceneId?.let { availableScene(it, date) }
            current?.autoRotation == false && held != null -> held
            else -> result?.sceneId?.let { availableScene(it, date) }
        }
        val shouldRecord = manual == null && scene != null && result?.sceneId == scene.id &&
            result.status in setOf(RotationStatus.SELECTED, RotationStatus.ALREADY_SELECTED)
        val candidateState = current?.copy(
            rotations = if (shouldRecord) current.rotations + (date.year to requireNotNull(result).state) else current.rotations,
            lastLiveSceneId = scene?.id,
        )
        val pending = !preview && !corrupt && scene != null && current != null && candidateState != current
        val next = if (pending) candidateState?.copy(transactionId = UUID.randomUUID().toString()) else candidateState
        if (pending) store.prepareApply(requireNotNull(next))
        if (!render(scene)) {
            if (pending) store.clearPendingApply()
            error("Wallpaper surface is temporarily unavailable.")
        }
        if (!preview && !corrupt && current != null && scene != null) {
            if (pending) commitApplied(requireNotNull(next))
        }
        if (LocalDate.now() != date) YoruWallpaperService.refresh(context)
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

    private fun availableScene(id: Int, date: LocalDate): YoruScene? = scenes.firstOrNull {
        it.id == id && it.available && (!it.leapDayOnly || isLeapDay(date))
    }

    private fun proposal(date: LocalDate, current: StoredState): RotationResult = RotationEngine.advance(
        date, scenes.filter { it.available }.mapTo(mutableSetOf()) { it.id }, current.seed, current.rotations[date.year],
    )

    private fun applyDaily(automatic: Boolean) {
        repeat(2) {
            val current = requireNotNull(saved)
            val date = LocalDate.now()
            if (automatic && current.manualDate == date) return
            val selection = proposal(date, current)
            val scene = selection.sceneId?.let { availableScene(it, date) }
            val liveHome = WallpaperActions.isOurLiveWallpaper(context)
            if (liveHome && current.target == WallpaperTarget.HOME) {
                // Let the service confirm its draw only after the real surface is posted.
                if (!automatic && scene != null) {
                    // An explicit Today action overrides a paused live selection without
                    // prematurely consuming its annual draw; the renderer records it.
                    persist(current.copy(lastLiveSceneId = null, manualDate = null, manualSceneId = null, manualTarget = null))
                }
                YoruWallpaperService.refresh(context)
                if (scene == null) publish("No unused artwork is installed for this date.")
                return
            }
            val target = if (liveHome && current.target == WallpaperTarget.BOTH) WallpaperTarget.LOCK else current.target
            val expected = current.wallpaperIds.filterKeys { key ->
                target == WallpaperTarget.BOTH || (target == WallpaperTarget.HOME && key == "home") ||
                    (target == WallpaperTarget.LOCK && key == "lock")
                    || (target == WallpaperTarget.LOCK && (current.wallpaperIds["lock"] ?: 0) < 0 && key == "home")
            }
            if (automatic && expected.isNotEmpty() && !WallpaperActions.stillOwns(context, expected)) {
                persist(current.copy(autoRotation = false, wallpaperIds = emptyMap()))
                publish("Daily rotation paused because the wallpaper was changed outside Orihon Yoru.")
                return
            }
            if (scene == null) {
                error("No unused artwork is installed for this date. Daily history is unchanged.")
            }
            if (automatic && selection.status != RotationStatus.SELECTED &&
                current.lastAppliedSceneId == scene.id && current.lastAppliedTarget == target && expected.isNotEmpty()) {
                if (selection.status != RotationStatus.ALREADY_SELECTED) publish("No unused artwork is installed for this date. The current regular scene is held.")
                return
            }
            // The draw really was shown. Record it in its own year's ledger even if the civil
            // date crossed midnight during the OS call; then immediately select the new day.
            val next = current.copy(rotations = current.rotations + (date.year to selection.state),
                manualDate = null, manualSceneId = null, manualTarget = null,
                lastAppliedSceneId = scene.id, lastAppliedTarget = target, transactionId = UUID.randomUUID().toString())
            val ownership = applyStatic(scene, target, date) { store.prepareApply(next) }
            commitApplied(recordStaticApplication(next, scene.id, target, ownership))
            if (liveHome) YoruWallpaperService.refresh(context)
            if (LocalDate.now() == date) return
        }
        error("The date changed during the wallpaper update. The next check will reconcile it.")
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

    private fun recordStaticApplication(next: StoredState, id: Int?, target: WallpaperTarget,
                                        snapshot: WallpaperSnapshot): StoredState = next.copy(
        wallpaperIds = updateWallpaperOwnership(next.wallpaperIds, target, snapshot.homeId, snapshot.lockId),
        leapWallpapers = updateLeapOwnership(next.leapWallpapers, id, target, snapshot.homeId, snapshot.lockId),
    )

    private fun expireStaticLeapSurfaces() {
        for (surface in listOf("home", "lock")) {
            val current = requireNotNull(saved)
            if (surface !in current.leapWallpapers) continue
            val now = LocalDate.now()
            if (isLeapDay(now)) return
            val snapshot = WallpaperActions.snapshot(context)
            if (!leapSurfaceStillOwned(current.leapWallpapers, surface, snapshot.homeId, snapshot.lockId)) {
                val remaining = current.leapWallpapers.toMutableMap().apply {
                    remove(surface)
                    if (surface == "lock") remove("lock_home")
                }.toMap()
                persist(current.copy(leapWallpapers = remaining,
                    lastAppliedSceneId = if (remaining.isEmpty() && current.lastAppliedSceneId == 366) null else current.lastAppliedSceneId))
                continue
            }
            // Android may keep lock shared or migrate the old home image to an independent
            // lock. Update ownership for either transition, then recheck the lock's actual ID.
            val target = if (surface == "home") WallpaperTarget.HOME else WallpaperTarget.LOCK
            val next = current.copy(lastAppliedSceneId = null, lastAppliedTarget = target, transactionId = UUID.randomUUID().toString())
            val changed = applyStatic(null, target, now) { store.prepareApply(next) }
            commitApplied(recordStaticApplication(next, null, target, changed))
        }
    }

    private fun commitApplied(next: StoredState) {
        store.write(next)
        saved = next
        store.clearPendingApply()
        publish()
    }

    private fun publish(error: String? = null) {
        val date = LocalDate.now()
        val value = saved
        val manual = value?.takeIf { it.manualDate == date }?.manualSceneId?.let { availableScene(it, date) }
        val proposed = if (!corrupt && value != null) proposal(date, value).sceneId?.let { availableScene(it, date) } else null
        mutableState.value = AppState(scenes, manual ?: proposed,
            value?.favorites.orEmpty().toSet(), value?.autoRotation == true && !corrupt,
            value?.target ?: WallpaperTarget.HOME, value?.welcomed ?: false,
            error, corrupt, loading = false, currentIsManual = manual != null)
    }

    private fun isLeapDay(date: LocalDate): Boolean = date.monthValue == 2 && date.dayOfMonth == 29

    companion object {
        private const val CORRUPT_MESSAGE = "Saved rotation history could not be confirmed. Daily rotation is paused to protect your no-repeat history. Manual regular wallpapers remain available."
    }
}
