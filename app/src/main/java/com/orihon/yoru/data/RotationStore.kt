package com.orihon.yoru.data

import android.util.AtomicFile
import com.orihon.yoru.core.RotationCycle
import com.orihon.yoru.core.RotationEngine
import com.orihon.yoru.core.RotationState
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** History is never replaced with a fresh seed after a decoding/checksum failure. */
internal data class StoredState(
    val seed: Long,
    val rotations: Map<Int, RotationState> = emptyMap(),
    val favorites: Set<Int> = emptySet(),
    val autoRotation: Boolean = false,
    val target: WallpaperTarget = WallpaperTarget.HOME,
    val welcomed: Boolean = false,
    val manualDate: LocalDate? = null,
    val manualSceneId: Int? = null,
    val manualTarget: WallpaperTarget? = null,
    val lastAppliedSceneId: Int? = null,
    val wallpaperIds: Map<String, Int> = emptyMap(),
    val lastLiveSceneId: Int? = null,
    val lastAppliedTarget: WallpaperTarget? = null,
    val transactionId: String? = null,
    val cycle: RotationCycle = RotationCycle(),
    val liveOwnedSurfaces: Set<WallpaperSurface> = emptySet(),
    val liveSceneIds: Map<WallpaperSurface, Int> = emptyMap(),
    val liveDailyRequest: LiveDailyRequest? = null,
    val rotationPauseReason: RotationPauseReason? = null,
)

internal class RotationStore(file: File) {
    private val pending = AtomicFile(File(file.parentFile, "yoru-pending-apply.json"))
    private val file = AtomicFile(file)

    fun exists(): Boolean = exists(file)

    fun read(): StoredState = file.openRead().bufferedReader(Charsets.UTF_8).use {
        RotationCodec.decode(it.readText())
    }

    fun hasPendingApply(): Boolean = exists(pending)

    fun readPendingApply(): StoredState = pending.openRead().bufferedReader(Charsets.UTF_8).use {
        RotationCodec.decode(it.readText())
    }

    /** A committed main state proves OS success; an unconfirmed proposal must stay preserved. */
    fun reconcilePendingApply(committed: StoredState): Boolean {
        if (!hasPendingApply()) return true
        val proposed = readPendingApply()
        val legacyTransaction = schemaVersion(file) < 3 && schemaVersion(pending) < 3
        fun comparable(value: StoredState): StoredState = if (legacyTransaction) {
            // Old journals did not contain live ownership. Migration must not turn a
            // confirmed legacy static write into an ambiguous new transaction merely
            // because its before/after Android IDs imply different migration defaults.
            value.copy(wallpaperIds = emptyMap(), liveOwnedSurfaces = emptySet(),
                liveSceneIds = emptyMap(), liveDailyRequest = null, rotationPauseReason = null)
        } else value.copy(wallpaperIds = emptyMap())
        if (comparable(committed) != comparable(proposed)) return false
        clearPendingApply()
        return true
    }

    fun prepareApply(next: StoredState) = writeAtomic(pending, RotationCodec.encode(next))

    fun clearPendingApply() = pending.delete()

    fun write(state: StoredState) = writeAtomic(file, RotationCodec.encode(state))

    private fun exists(value: AtomicFile): Boolean = value.baseFile.exists() || File(value.baseFile.path + ".bak").exists()

    private fun schemaVersion(value: AtomicFile): Int = value.openRead().bufferedReader(Charsets.UTF_8).use {
        JSONObject(it.readText()).getInt("schema_version")
    }

    private fun writeAtomic(destination: AtomicFile, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        val stream = destination.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
            destination.finishWrite(stream)
            check(destination.openRead().use { it.readBytes() }.contentEquals(bytes)) {
                "The saved history could not be verified after writing"
            }
        } catch (failure: Throwable) {
            destination.failWrite(stream)
            throw failure
        }
    }
}

/** Versioned checksum envelope plus strict field validation; not a secrecy mechanism. */
internal object RotationCodec {
    fun encode(state: StoredState): String {
        val payload = JSONObject()
            .put("seed", state.seed.toString())
            .put("favorites", JSONArray(state.favorites.sorted()))
            .put("auto", state.autoRotation).put("target", state.target.name)
            .put("welcomed", state.welcomed)
            .put("manual_date", state.manualDate?.toString() ?: JSONObject.NULL)
            .put("manual_scene", state.manualSceneId ?: JSONObject.NULL)
            .put("manual_target", state.manualTarget?.name ?: JSONObject.NULL)
            .put("last_applied", state.lastAppliedSceneId ?: JSONObject.NULL)
            .put("last_live", state.lastLiveSceneId ?: JSONObject.NULL)
            .put("last_target", state.lastAppliedTarget?.name ?: JSONObject.NULL)
            .put("transaction_id", state.transactionId ?: JSONObject.NULL)
        val years = JSONObject()
        state.rotations.toSortedMap().forEach { (year, value) ->
            years.put(year.toString(), JSONObject().put("year", value.year)
                .put("seed", value.seed.toString()).put("used", JSONArray(value.usedIds.sorted()))
                .put("date", value.lastDate?.toString() ?: JSONObject.NULL)
                .put("scene", value.lastSceneId ?: JSONObject.NULL))
        }
        payload.put("years", years)
        val wallpaperIds = JSONObject()
        state.wallpaperIds.forEach { (key, id) -> wallpaperIds.put(key, id) }
        payload.put("wallpaper_ids", wallpaperIds)
        payload.put("cycle", JSONObject().put("generation", state.cycle.generation.toString())
            .put("used", JSONArray(state.cycle.usedIds.sorted()))
            .put("scene", state.cycle.lastSceneId ?: JSONObject.NULL))
        payload.put("live_owned", JSONArray(state.liveOwnedSurfaces.sortedBy { it.key }.map { it.key }))
        payload.put("live_scenes", JSONObject().also { value ->
            state.liveSceneIds.toSortedMap(compareBy { it.key }).forEach { (surface, id) -> value.put(surface.key, id) }
        })
        payload.put("live_request", state.liveDailyRequest?.let { request ->
            JSONObject().put("id", request.id).put("date", request.date.toString()).put("scene", request.sceneId)
                .put("surfaces", JSONArray(request.surfaces.sortedBy { it.key }.map { it.key }))
        } ?: JSONObject.NULL)
        payload.put("pause_reason", state.rotationPauseReason?.key ?: JSONObject.NULL)
        val text = payload.toString()
        return JSONObject().put("schema_version", 3).put("payload", text)
            .put("sha256", digest(text)).toString()
    }

    fun decode(text: String): StoredState {
        val envelope = JSONObject(text)
        val version = envelope.strictInt("schema_version")
        require(version in 1..3) { "Unsupported saved-state version" }
        val maxId = if (version == 1) 366 else RotationEngine.COLLECTION_SIZE
        val payloadText = envelope.strictString("payload")
        require(envelope.strictString("sha256") == digest(payloadText)) { "Saved history checksum mismatch" }
        val payload = JSONObject(payloadText)
        val seed = payload.strictString("seed").toLong()
        val yearsJson = payload.getJSONObject("years")
        val years = buildMap {
            for (key in yearsJson.keys()) {
                val year = key.toInt()
                val item = yearsJson.getJSONObject(key)
                require(item.strictInt("year") == year) { "Year ledger identity mismatch" }
                val rotation = RotationState(year, item.strictString("seed").toLong(),
                    item.ids("used", maxId), item.optionalString("date")?.let(LocalDate::parse), item.optionalId("scene", maxId))
                require(rotation.seed == seed) { "Installation seed changed inside saved history" }
                if (version == 1) {
                    val lastDate = rotation.lastDate
                    require(366 !in rotation.usedIds || java.time.Year.isLeap(year.toLong())) { "Invalid legacy leap history" }
                    require(rotation.lastSceneId != 366 ||
                        (lastDate?.monthValue == 2 && lastDate.dayOfMonth == 29)) { "Invalid legacy leap date" }
                }
                put(year, rotation)
            }
        }
        val manualDate = payload.optionalString("manual_date")?.let(LocalDate::parse)
        val manualScene = payload.optionalId("manual_scene", maxId)
        val manualTarget = payload.optionalString("manual_target")?.let(WallpaperTarget::valueOf)
        require((manualDate == null) == (manualScene == null) && (manualScene == null) == (manualTarget == null)) {
            "Incomplete manual-selection record"
        }
        require(version != 1 || manualScene != 366 || (manualDate?.monthValue == 2 && manualDate.dayOfMonth == 29)) {
            "Leap scene was selected outside its date"
        }
        val wallpaperIds = payload.getJSONObject("wallpaper_ids")
        val ownership = buildMap {
            for (key in wallpaperIds.keys()) {
                require(key == "home" || key == "lock") { "Unknown wallpaper surface" }
                put(key, wallpaperIds.strictInt(key))
            }
        }
        // Legacy leap ownership is intentionally retired: every artwork is now available on
        // every date. Updating the app must never clear a wallpaper chosen under the old rules.
        val cycle = if (version == 1) {
            val last = years.values.filter { it.lastDate != null }.maxByOrNull { it.lastDate!! }?.lastSceneId
            RotationCycle(usedIds = years.values.flatMapTo(mutableSetOf()) { it.usedIds }, lastSceneId = last)
        } else {
            val value = payload.getJSONObject("cycle")
            RotationCycle(value.strictString("generation").toLong(), value.ids("used", maxId), value.optionalId("scene", maxId))
        }
        val transactionId = payload.optionalString("transaction_id")
        require(transactionId == null || UUID.fromString(transactionId).toString() == transactionId) {
            "Invalid wallpaper transaction identity"
        }
        val lastLive = payload.optionalId("last_live", maxId)
        val liveOwned: Set<WallpaperSurface>
        val liveScenes: Map<WallpaperSurface, Int>
        val liveRequest: LiveDailyRequest?
        val pauseReason: RotationPauseReason?
        if (version < 3) {
            // The old single live identity referred to home. Keep a conservative
            // ownership marker when no static home ID can detect an outside change.
            liveOwned = if (lastLive != null && "home" !in ownership) setOf(WallpaperSurface.HOME) else emptySet()
            liveScenes = lastLive?.let { mapOf(WallpaperSurface.HOME to it) }.orEmpty()
            liveRequest = null
            pauseReason = null
        } else {
            liveOwned = payload.surfaces("live_owned")
            val values = payload.getJSONObject("live_scenes")
            liveScenes = buildMap {
                for (key in values.keys()) {
                    val surface = WallpaperSurface.fromKey(key)
                    put(surface, requireNotNull(values.optionalId(key, maxId)))
                }
            }
            require(payload.has("live_request")) { "Missing explicit live request field" }
            liveRequest = if (payload.isNull("live_request")) null else payload.getJSONObject("live_request").let { request ->
                require(request.keys().asSequence().toSet() == setOf("id", "date", "scene", "surfaces")) {
                    "Unknown or incomplete explicit live request"
                }
                val id = request.strictString("id")
                require(UUID.fromString(id).toString() == id) { "Invalid explicit live request identity" }
                val requested = request.surfaces("surfaces")
                require(requested.isNotEmpty()) { "An explicit live request needs a destination" }
                LiveDailyRequest(id, LocalDate.parse(request.strictString("date")),
                    requireNotNull(request.optionalId("scene", maxId)), requested)
            }
            require(payload.has("pause_reason")) { "Missing daily rotation pause reason" }
            pauseReason = payload.optionalString("pause_reason")?.let(RotationPauseReason::fromKey)
        }
        val target = WallpaperTarget.valueOf(payload.strictString("target"))
        require(liveRequest == null || target.surfaces().containsAll(liveRequest.surfaces)) {
            "Explicit live request exceeds its selected destinations"
        }
        require(pauseReason == null || !payload.strictBoolean("auto")) { "Paused rotation cannot be enabled" }
        return StoredState(seed, years, payload.ids("favorites", maxId), payload.strictBoolean("auto"),
            target, payload.strictBoolean("welcomed"),
            manualDate, manualScene, manualTarget, payload.optionalId("last_applied", maxId), ownership,
            lastLive, payload.optionalString("last_target")?.let(WallpaperTarget::valueOf), transactionId, cycle,
            liveOwned, liveScenes, liveRequest, pauseReason)
    }

    private fun JSONObject.surfaces(key: String): Set<WallpaperSurface> {
        val array = getJSONArray(key)
        val values = (0 until array.length()).map { index ->
            val value = array.get(index)
            require(value is String) { "Invalid wallpaper surface" }
            WallpaperSurface.fromKey(value)
        }
        require(values.distinct().size == values.size) { "Duplicate wallpaper surfaces" }
        return values.toSet()
    }

    private fun JSONObject.ids(key: String, maxId: Int): Set<Int> {
        val array = getJSONArray(key)
        val values = (0 until array.length()).map { index ->
            val value = array.get(index)
            require(value is Int && value in 1..maxId) { "Invalid scene identity" }
            value
        }
        require(values.distinct().size == values.size) { "Duplicate scene identities in saved history" }
        return values.toSet()
    }

    private fun JSONObject.strictInt(key: String): Int {
        val value = get(key)
        require(value is Int) { "Invalid integer: $key" }
        return value
    }

    private fun JSONObject.strictString(key: String): String {
        val value = get(key)
        require(value is String) { "Invalid text: $key" }
        return value
    }

    private fun JSONObject.strictBoolean(key: String): Boolean {
        val value = get(key)
        require(value is Boolean) { "Invalid flag: $key" }
        return value
    }

    private fun JSONObject.optionalString(key: String): String? =
        if (isNull(key)) null else strictString(key)

    private fun JSONObject.optionalId(key: String, maxId: Int): Int? = if (isNull(key)) null else strictInt(key).also {
        require(it in 1..maxId) { "Invalid scene identity" }
    }

    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
