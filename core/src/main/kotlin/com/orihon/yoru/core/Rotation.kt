package com.orihon.yoru.core

import java.time.LocalDate
import java.time.Year

/** Annual history survives clock corrections. Commit only after successful wallpaper presentation. */
data class RotationState(
    val year: Int,
    val seed: Long,
    val usedIds: Set<Int> = emptySet(),
    val lastDate: LocalDate? = null,
    val lastSceneId: Int? = null,
) {
    init {
        require(year in Year.MIN_VALUE..Year.MAX_VALUE) { "Invalid calendar year" }
        require(usedIds.all { it in 1..RotationEngine.COLLECTION_SIZE }) { "Unknown scene ID in rotation ledger" }
        require((lastDate == null) == (lastSceneId == null)) { "Last date and scene must be stored together" }
        require(lastDate == null || lastDate.year == year) { "Last date belongs to another annual ledger" }
        require(lastSceneId == null || lastSceneId in usedIds) { "Last scene must be recorded as used" }
    }
}

/** A shuffled collection cycle spans calendar years; manual gallery choices do not consume it. */
data class RotationCycle(
    val generation: Long = 0,
    val usedIds: Set<Int> = emptySet(),
    val lastSceneId: Int? = null,
) {
    init {
        require(generation >= 0) { "Invalid collection cycle" }
        require(usedIds.all { it in 1..RotationEngine.COLLECTION_SIZE }) { "Unknown scene ID in collection cycle" }
        require(lastSceneId == null || lastSceneId in usedIds) { "Last scene must belong to the collection cycle" }
    }
}

enum class RotationStatus {
    SELECTED, ALREADY_SELECTED, DATE_ROLLED_BACK, WAITING_FOR_CONTENT, EXHAUSTED,
}

data class RotationResult(
    val sceneId: Int?,
    val state: RotationState,
    val status: RotationStatus,
    val cycle: RotationCycle,
)

object RotationEngine {
    const val COLLECTION_SIZE = 730

    /**
     * Propose one artwork for a civil date, without I/O or mutation. Persist [RotationResult.state]
     * and [RotationResult.cycle] together only after the image was actually presented.
     *
     * Every installed artwork is eligible on every date, including February 29. A full collection
     * completes all 730 artworks before starting its next shuffle. Each year's separate exclusion
     * ledger takes precedence even where a cycle ends midyear. Missing dates consume nothing.
     * An underfilled collection holds its last available image when the annual choices run out;
     * it never silently repeats to simulate a complete collection. Newly installed artwork joins
     * the current cycle without resetting either history.
     *
     * Callers retain annual ledgers and supply the ledger for the requested year, plus the latest
     * global cycle. This permits an accidentally advanced clock to recover its original annual
     * ledger. A backward date within that ledger holds the last selection until the date catches up.
     */
    fun advance(
        date: LocalDate,
        availableIds: Set<Int>,
        installSeed: Long,
        previous: RotationState? = null,
        cycle: RotationCycle = RotationCycle(usedIds = previous?.usedIds.orEmpty(), lastSceneId = previous?.lastSceneId),
    ): RotationResult {
        require(availableIds.all { it in 1..COLLECTION_SIZE }) { "Unknown available scene ID" }

        if (previous != null && (
                (previous.lastDate != null && date < previous.lastDate) ||
                    (date.year < previous.year && previous.usedIds.isNotEmpty())
                )) {
            return RotationResult(heldScene(previous, availableIds), previous, RotationStatus.DATE_ROLLED_BACK, cycle)
        }

        val current = when {
            previous == null -> RotationState(date.year, installSeed)
            date.year != previous.year -> RotationState(date.year, previous.seed)
            else -> previous
        }

        if (current.lastDate == date) {
            val held = heldScene(current, availableIds)
            return RotationResult(held, current,
                if (held != null) RotationStatus.ALREADY_SELECTED else RotationStatus.WAITING_FOR_CONTENT, cycle)
        }

        // A cycle may restart only when every currently installed artwork has been presented.
        // Do not write an empty new cycle when annual exclusions still prohibit any new draw.
        val deck = if (availableIds.isNotEmpty() && availableIds.all { it in cycle.usedIds }) {
            check(cycle.generation != Long.MAX_VALUE) { "Collection cycle counter is exhausted" }
            RotationCycle(cycle.generation + 1)
        } else cycle
        val candidates = order(deck.generation, current.seed).asSequence().filter {
            it in availableIds && it !in current.usedIds && it !in deck.usedIds
        }.toList()
        // Avoid an immediate repeat at a year/cycle boundary whenever another candidate exists.
        val candidate = candidates.firstOrNull { it != cycle.lastSceneId } ?: candidates.firstOrNull()

        if (candidate == null) {
            return RotationResult(
                heldScene(current, availableIds) ?: cycle.lastSceneId?.takeIf { it in availableIds }, current,
                if (current.usedIds.size == COLLECTION_SIZE) RotationStatus.EXHAUSTED else RotationStatus.WAITING_FOR_CONTENT,
                cycle,
            )
        }

        return RotationResult(
            candidate,
            current.copy(usedIds = current.usedIds + candidate, lastDate = date, lastSceneId = candidate),
            RotationStatus.SELECTED,
            deck.copy(usedIds = deck.usedIds + candidate, lastSceneId = candidate),
        )
    }

    /** Stable Fisher–Yates permutation of all collection identities, independent of the date. */
    fun order(cycle: Long, seed: Long): List<Int> {
        require(cycle >= 0) { "Invalid collection cycle" }
        val random = SplitMix64(seed xor (cycle * -7046029254386353131L) xor 0x594f525534L)
        val ids = (1..COLLECTION_SIZE).toMutableList()
        for (index in ids.lastIndex downTo 1) {
            val other = random.nextIndex(index + 1)
            val value = ids[index]
            ids[index] = ids[other]
            ids[other] = value
        }
        return ids
    }

    private fun heldScene(state: RotationState, availableIds: Set<Int>): Int? =
        state.lastSceneId?.takeIf { it in availableIds }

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
