package com.orihon.yoru.core

import java.time.LocalDate
import java.time.Year

/**
 * A proposed annual rotation ledger. Store it only after a wallpaper is applied successfully.
 *
 * Stable PRNG and transactional selection principles adapted from DecoyINDIA/orihon,
 * core/Shuffle.kt at d49bd0d978f559fd26abb6ab06570c283563e08f. Yoru's catalogue,
 * leap-day exclusivity and failure semantics are independent of the original almanac.
 */
data class RotationState(
    val year: Int,
    val seed: Long,
    val usedIds: Set<Int> = emptySet(),
    val lastDate: LocalDate? = null,
    val lastSceneId: Int? = null,
) {
    init {
        require(year in Year.MIN_VALUE..Year.MAX_VALUE) { "Invalid calendar year" }
        require(usedIds.all { it in 1..366 }) { "Unknown scene ID in rotation ledger" }
        require((lastDate == null) == (lastSceneId == null)) { "Last date and scene must be stored together" }
        require(lastDate == null || lastDate.year == year) { "Last date belongs to another annual ledger" }
        require(lastSceneId == null || lastSceneId in usedIds) { "Last scene must be recorded as used" }
        require(366 !in usedIds || Year.isLeap(year.toLong())) { "Leap scene cannot belong to a common year" }
        require(lastSceneId != 366 || lastDate?.isLeapDay() == true) { "Leap scene was selected outside February 29" }
    }
}

enum class RotationStatus {
    SELECTED, ALREADY_SELECTED, DATE_ROLLED_BACK, WAITING_FOR_CONTENT, EXHAUSTED,
}

data class RotationResult(
    val sceneId: Int?,
    val state: RotationState,
    val status: RotationStatus,
)

object RotationEngine {
    const val REGULAR_SCENE_COUNT = 365
    const val LEAP_SCENE_ID = 366

    /**
     * Choose one scene for a local civil date without performing I/O or mutating [previous].
     *
     * Missed dates do not consume regular scenes. Repeated calls for the same successful date
     * return its existing scene. A forward calendar-year transition starts a fresh permutation;
     * a backward date change cannot reset a used ledger. A new, empty ledger can recover from
     * a corrected device clock. The seed of a used/current ledger remains authoritative.
     *
     * February 29 selects only scene 366, and never draws from the regular deck. Missing art
     * leaves the ledger unchanged. A previous regular scene may remain displayed while content
     * is unavailable, but a leap scene is never returned as a fallback on another date.
     * A missing same-day scene is not replaced by another draw.
     */
    fun advance(
        date: LocalDate,
        availableIds: Set<Int>,
        installSeed: Long,
        previous: RotationState? = null,
    ): RotationResult {
        require(availableIds.all { it in 1..LEAP_SCENE_ID }) { "Unknown available scene ID" }

        if (previous != null && (
                (previous.lastDate != null && date < previous.lastDate) ||
                    (date.year < previous.year && previous.usedIds.isNotEmpty())
                )) {
            return RotationResult(heldScene(previous, date, availableIds), previous, RotationStatus.DATE_ROLLED_BACK)
        }

        val current = when {
            previous == null || date.year > previous.year -> RotationState(date.year, installSeed)
            date.year < previous.year && previous.usedIds.isEmpty() -> RotationState(date.year, installSeed)
            else -> previous
        }

        if (current.lastDate == date) {
            val held = heldScene(current, date, availableIds)
            return RotationResult(held, current,
                if (held != null) RotationStatus.ALREADY_SELECTED else RotationStatus.WAITING_FOR_CONTENT)
        }

        val candidate = if (date.isLeapDay()) {
            LEAP_SCENE_ID.takeIf { it in availableIds && it !in current.usedIds }
        } else {
            order(current.year, current.seed).firstOrNull { it in availableIds && it !in current.usedIds }
        }

        if (candidate == null) {
            val exhausted = if (date.isLeapDay()) LEAP_SCENE_ID in current.usedIds
                else current.usedIds.count { it != LEAP_SCENE_ID } == REGULAR_SCENE_COUNT
            return RotationResult(
                heldScene(current, date, availableIds), current,
                if (exhausted) RotationStatus.EXHAUSTED else RotationStatus.WAITING_FOR_CONTENT,
            )
        }

        return RotationResult(
            candidate,
            current.copy(usedIds = current.usedIds + candidate, lastDate = date, lastSceneId = candidate),
            RotationStatus.SELECTED,
        )
    }

    /** Stable Fisher–Yates permutation of the 365 regular scene identities only. */
    fun order(year: Int, seed: Long): List<Int> {
        require(year in Year.MIN_VALUE..Year.MAX_VALUE) { "Invalid calendar year" }
        val random = SplitMix64(seed xor (year.toLong() shl 32) xor 0x594f5255L)
        val ids = (1..REGULAR_SCENE_COUNT).toMutableList()
        for (index in ids.lastIndex downTo 1) {
            val other = random.nextIndex(index + 1)
            val value = ids[index]
            ids[index] = ids[other]
            ids[other] = value
        }
        return ids
    }

    private fun heldScene(state: RotationState, date: LocalDate, availableIds: Set<Int>): Int? =
        state.lastSceneId?.takeIf { it in availableIds && (it != LEAP_SCENE_ID || date.isLeapDay()) }

    /** Explicit algorithm keeps saved installation seeds compatible across Kotlin upgrades. */
    private class SplitMix64(private var state: Long) {
        private fun nextLong(): Long {
            state += -7046029254386353131L
            var value = state
            value = (value xor (value ushr 30)) * -4658895280553007687L
            value = (value xor (value ushr 27)) * -7723592293110705685L
            return value xor (value ushr 31)
        }

        fun nextIndex(bound: Int): Int {
            var bits: Long
            var remainder: Long
            do {
                bits = nextLong() ushr 1
                remainder = bits % bound
            } while (bits - remainder + bound - 1L < 0L)
            return remainder.toInt()
        }
    }
}

private fun LocalDate.isLeapDay(): Boolean = monthValue == 2 && dayOfMonth == 29
