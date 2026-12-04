package com.orihon.yoru.core

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class RotationTest {
    private val all = (1..730).toSet()

    @Test fun `complete collection has no annual or cycle repeats across ordinary leap and century years`() {
        for (startYear in listOf(2026, 2099, 2399)) {
            for (seed in listOf(0L, 781L, Long.MIN_VALUE, Long.MAX_VALUE)) {
                val start = LocalDate.of(startYear, 1, 1)
                val finish = start.plusYears(4)
                val history = mutableMapOf<Int, RotationState>()
                var cycle = RotationCycle()
                val cycles = mutableMapOf<Long, MutableSet<Int>>()
                var date = start
                while (date < finish) {
                    val result = RotationEngine.advance(date, all, seed, history[date.year], cycle)
                    assertEquals("$date seed=$seed", RotationStatus.SELECTED, result.status)
                    val scene = requireNotNull(result.sceneId)
                    assertFalse("Annual repeat $scene on $date", scene in history[date.year]?.usedIds.orEmpty())
                    assertTrue("Cycle repeat $scene on $date", cycles.getOrPut(result.cycle.generation) { mutableSetOf() }.add(scene))
                    if (result.cycle.generation != cycle.generation) assertEquals(all, cycles[cycle.generation])
                    val retry = RotationEngine.advance(date, all, seed + 1, result.state, result.cycle)
                    assertEquals(RotationStatus.ALREADY_SELECTED, retry.status)
                    assertEquals(result.sceneId, retry.sceneId)
                    assertEquals(result.state, retry.state)
                    assertEquals(result.cycle, retry.cycle)
                    history[date.year] = result.state
                    cycle = result.cycle
                    date = date.plusDays(1)
                }
                assertTrue("Whole catalogue must remain reachable", cycles.values.any { it == all })
            }
        }
    }

    @Test fun `first 730 successful days reach every artwork exactly once across year boundaries`() {
        val history = mutableMapOf<Int, RotationState>()
        var cycle = RotationCycle()
        val sequence = mutableListOf<Int>()
        val first = LocalDate.of(2028, 2, 28)
        repeat(730) { index ->
            val date = first.plusDays(index.toLong())
            val result = RotationEngine.advance(date, all, 99L, history[date.year], cycle)
            assertEquals(RotationStatus.SELECTED, result.status)
            sequence += requireNotNull(result.sceneId)
            history[date.year] = result.state
            cycle = result.cycle
        }
        assertEquals(all, sequence.toSet())
        assertEquals(730, sequence.size)
        assertEquals(0L, cycle.generation)
        assertEquals(RotationEngine.order(0L, 99L), sequence)
        val date = first.plusDays(730)
        val next = RotationEngine.advance(date, all, 99L, history[date.year], cycle)
        assertEquals(1L, next.cycle.generation)
        assertNotEquals(sequence.last(), next.sceneId)
        assertFalse(next.sceneId in history[date.year]?.usedIds.orEmpty())
    }

    @Test fun `permutations contain all 730 identities and differ by seed and cycle`() {
        for (generation in listOf(0L, 1L, 2L, 999L, Long.MAX_VALUE)) {
            val order = RotationEngine.order(generation, -985465L)
            assertEquals(730, order.size)
            assertEquals(all, order.toSet())
            assertEquals(order, RotationEngine.order(generation, -985465L))
        }
        assertNotEquals(RotationEngine.order(0, 1), RotationEngine.order(1, 1))
        assertNotEquals(RotationEngine.order(0, 1), RotationEngine.order(0, 2))
    }

    @Test fun `saved installation ordering remains stable across compiler upgrades`() {
        assertEquals(listOf(301, 123, 12, 708, 119, 79, 729, 408, 230, 164,
            509, 69, 303, 323, 457, 390, 50, 324, 547, 60),
            RotationEngine.order(0, 99L).take(20))
    }

    @Test fun `February 29 and former scene 366 have no exclusive eligibility`() {
        for (date in listOf(LocalDate.of(2027, 1, 1), LocalDate.of(2028, 2, 29), LocalDate.of(2100, 3, 1))) {
            val result = RotationEngine.advance(date, setOf(366), 7L)
            assertEquals(366, result.sceneId)
            assertEquals(RotationStatus.SELECTED, result.status)
        }
        val leap = RotationEngine.advance(LocalDate.of(2028, 2, 29), setOf(730), 7L)
        assertEquals(730, leap.sceneId)
    }

    @Test fun `underfilled collection holds without consuming or repeating and accepts new content`() {
        val date = LocalDate.of(2027, 1, 1)
        val first = RotationEngine.advance(date, setOf(10, 20), 4L)
        val second = RotationEngine.advance(date.plusDays(1), setOf(10, 20), 4L, first.state, first.cycle)
        val waiting = RotationEngine.advance(date.plusDays(2), setOf(10, 20), 4L, second.state, second.cycle)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, waiting.status)
        assertEquals(second.sceneId, waiting.sceneId)
        assertEquals(second.state, waiting.state)
        assertEquals(second.cycle, waiting.cycle)
        val added = RotationEngine.advance(date.plusDays(2), setOf(10, 20, 700), 4L, waiting.state, waiting.cycle)
        assertEquals(700, added.sceneId)
        assertEquals(setOf(10, 20, 700), added.state.usedIds)
        assertEquals(setOf(10, 20, 700), added.cycle.usedIds)
        assertEquals(0L, added.cycle.generation)
    }

    @Test fun `underfilled collection resumes next year and avoids immediate boundary repeat`() {
        val before = RotationState(2027, 10L, setOf(1, 700), LocalDate.of(2027, 12, 31), 700)
        val cycle = RotationCycle(0, setOf(1, 700), 700)
        val result = RotationEngine.advance(LocalDate.of(2028, 1, 1), setOf(1, 700), 10L, before, cycle)
        assertEquals(1, result.sceneId)
        assertEquals(2028, result.state.year)
        assertEquals(setOf(1), result.state.usedIds)
        assertEquals(1L, result.cycle.generation)
    }

    @Test fun `removing installed artwork never fabricates a replacement for an already selected date`() {
        val date = LocalDate.of(2028, 5, 10)
        val first = RotationEngine.advance(date, all, 6L)
        val missing = RotationEngine.advance(date, all - first.sceneId!!, 6L, first.state, first.cycle)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, missing.status)
        assertNull(missing.sceneId)
        assertEquals(first.state, missing.state)
        assertEquals(first.cycle, missing.cycle)
        assertEquals(RotationStatus.ALREADY_SELECTED,
            RotationEngine.advance(date, all, 6L, missing.state, missing.cycle).status)
    }

    @Test fun `missed dates and years do not consume unseen artwork or reset the collection`() {
        val first = RotationEngine.advance(LocalDate.of(2026, 1, 1), all, 27L)
        val later = RotationEngine.advance(LocalDate.of(2030, 7, 20), all, 27L, null, first.cycle)
        assertEquals(1, later.state.usedIds.size)
        assertEquals(2, later.cycle.usedIds.size)
        assertEquals(RotationEngine.order(0, 27L)[1], later.sceneId)
    }

    @Test fun `failed applies can retry identical proposals without mutating either history`() {
        val date = LocalDate.of(2028, 8, 2)
        val prior = RotationEngine.advance(date.minusDays(1), all, 200L)
        val failed = RotationEngine.advance(date, all, 200L, prior.state, prior.cycle)
        val retried = RotationEngine.advance(date, all, 200L, prior.state, prior.cycle)
        assertEquals(failed, retried)
        assertEquals(1, prior.state.usedIds.size)
        assertEquals(1, prior.cycle.usedIds.size)
        assertEquals(2, retried.state.usedIds.size)
    }

    @Test fun `date rollback inside a stored year holds without consuming or resetting seed`() {
        val date = LocalDate.of(2028, 7, 2)
        val prior = RotationEngine.advance(date, all, 101L)
        val back = RotationEngine.advance(date.minusDays(1), all, 202L, prior.state, prior.cycle)
        assertEquals(RotationStatus.DATE_ROLLED_BACK, back.status)
        assertEquals(prior.sceneId, back.sceneId)
        assertEquals(prior.state, back.state)
        assertEquals(prior.cycle, back.cycle)
    }

    @Test fun `correcting an accidentally advanced year reuses its own annual exclusions`() {
        val original = RotationEngine.advance(LocalDate.of(2028, 5, 1), all, 31L)
        val future = RotationEngine.advance(LocalDate.of(2038, 5, 1), all, 31L, null, original.cycle)
        val restored = RotationEngine.advance(LocalDate.of(2028, 5, 2), all, 31L, original.state, future.cycle)
        assertEquals(RotationStatus.SELECTED, restored.status)
        assertFalse(restored.sceneId in original.state.usedIds)
        assertFalse(restored.sceneId in future.cycle.usedIds)
        assertEquals(3, restored.cycle.usedIds.size)
    }

    @Test fun `passing a used future ledger cannot reset it by rolling back the year`() {
        val prior = RotationEngine.advance(LocalDate.of(2029, 1, 1), all, 45L)
        val back = RotationEngine.advance(LocalDate.of(2028, 12, 31), all, 56L, prior.state, prior.cycle)
        assertEquals(RotationStatus.DATE_ROLLED_BACK, back.status)
        assertEquals(prior.state, back.state)
        assertEquals(prior.cycle, back.cycle)
    }

    @Test fun `empty future ledger recovers after a clock correction`() {
        val empty = RotationEngine.advance(LocalDate.of(2030, 1, 1), emptySet(), 6L)
        val corrected = RotationEngine.advance(LocalDate.of(2026, 12, 3), all, 6L, empty.state, empty.cycle)
        assertEquals(RotationStatus.SELECTED, corrected.status)
        assertEquals(2026, corrected.state.year)
    }

    @Test fun `empty installed content never consumes a scene`() {
        val result = RotationEngine.advance(LocalDate.of(2028, 1, 1), emptySet(), 2L)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, result.status)
        assertNull(result.sceneId)
        assertTrue(result.state.usedIds.isEmpty())
        assertTrue(result.cycle.usedIds.isEmpty())
        assertNull(result.state.lastDate)
    }

    @Test fun `annual history takes priority when a new cycle begins`() {
        val annual = RotationState(2028, 5L, (1..366).toSet(), LocalDate.of(2028, 12, 30), 366)
        val completed = RotationCycle(0L, all, 730)
        val next = RotationEngine.advance(LocalDate.of(2028, 12, 31), all, 5L, annual, completed)
        assertEquals(RotationStatus.SELECTED, next.status)
        assertTrue(next.sceneId in 367..730)
        assertEquals(1L, next.cycle.generation)
    }

    @Test fun `caller owned sets are not mutated`() {
        val used = mutableSetOf(1)
        val available = mutableSetOf(1, 2, 3, 730)
        val prior = RotationState(2028, 5L, used, LocalDate.of(2028, 1, 1), 1)
        val cycle = RotationCycle(0, used, 1)
        RotationEngine.advance(LocalDate.of(2028, 1, 2), available, 5L, prior, cycle)
        assertEquals(setOf(1), used)
        assertEquals(setOf(1, 2, 3, 730), available)
    }

    @Test fun `invalid identities history and cycle values are rejected`() {
        val invalid = listOf<() -> Any>(
            { RotationEngine.advance(LocalDate.of(2028, 1, 1), setOf(0, 1, 731), 2L) },
            { RotationState(2028, 1L, setOf(0)) },
            { RotationState(2028, 1L, setOf(731)) },
            { RotationState(2028, 1L, lastDate = LocalDate.of(2028, 1, 1)) },
            { RotationState(2028, 1L, setOf(1), lastSceneId = 1) },
            { RotationState(2028, 1L, setOf(1), LocalDate.of(2029, 1, 1), 1) },
            { RotationState(2028, 1L, setOf(1), LocalDate.of(2028, 1, 1), 2) },
            { RotationCycle(-1) },
            { RotationCycle(0, setOf(731)) },
            { RotationCycle(0, setOf(1), 2) },
        )
        for (create in invalid) {
            try {
                create()
                fail("Invalid persisted rotation state was accepted")
            } catch (_: IllegalArgumentException) {
                // Invalid history must pause rotation rather than erase exclusions.
            }
        }
    }
}
