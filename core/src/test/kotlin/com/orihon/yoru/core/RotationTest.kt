package com.orihon.yoru.core

import java.time.LocalDate
import java.time.Year
import org.junit.Assert.*
import org.junit.Test

class RotationTest {
    private val regular = (1..365).toSet()
    private val all = (1..366).toSet()

    @Test fun `complete ordinary leap and century calendars never repeat a scene`() {
        for (year in listOf(2026, 2027, 2028, 2029, 2030, 2100, 2400)) {
            for (seed in listOf(0L, 1L, 781L, Long.MIN_VALUE, Long.MAX_VALUE)) {
                val start = LocalDate.of(year, 1, 1)
                var state: RotationState? = null
                val seen = mutableSetOf<Int>()
                val regularSequence = mutableListOf<Int>()
                repeat(Year.of(year).length()) { index ->
                    val date = start.plusDays(index.toLong())
                    val result = RotationEngine.advance(date, all, seed, state)
                    assertEquals("$date seed=$seed", RotationStatus.SELECTED, result.status)
                    val scene = requireNotNull(result.sceneId)
                    assertTrue("Repeated $scene on $date seed=$seed", seen.add(scene))
                    assertEquals(date.monthValue == 2 && date.dayOfMonth == 29, scene == 366)
                    if (scene != 366) regularSequence += scene
                    val retry = RotationEngine.advance(date, all, seed + 1, result.state)
                    assertEquals(RotationStatus.ALREADY_SELECTED, retry.status)
                    assertEquals(result.sceneId, retry.sceneId)
                    assertEquals(result.state, retry.state)
                    state = retry.state
                }
                assertEquals(if (Year.isLeap(year.toLong())) all else regular, seen)
                assertEquals(RotationEngine.order(year, seed), regularSequence)
                assertEquals(seen, state!!.usedIds)
            }
        }
    }

    @Test fun `permutations contain every regular identity once and never the leap scene`() {
        for (year in listOf(1900, 2000, 2026, 2027, 2028, 2099, 2100, 2400)) {
            val order = RotationEngine.order(year, -985465L)
            assertEquals(365, order.size)
            assertEquals(regular, order.toSet())
            assertFalse(366 in order)
        }
    }

    @Test fun `seed and year produce deterministic independent annual orders`() {
        val first = RotationEngine.order(2028, 99L)
        assertEquals(first, RotationEngine.order(2028, 99L))
        assertNotEquals(first, RotationEngine.order(2028, 100L))
        assertNotEquals(first, RotationEngine.order(2029, 99L))
    }

    @Test fun `saved seed ordering stays compatible across compiler and runtime upgrades`() {
        assertEquals(listOf(11, 137, 184, 194, 117, 259, 6, 130, 96, 364,
            312, 349, 229, 95, 317, 123, 301, 278, 107, 24),
            RotationEngine.order(2028, 99L).take(20))
    }

    @Test fun `leap day inserts scene 366 without consuming the next regular scene`() {
        val feb28 = LocalDate.of(2028, 2, 28)
        val before = RotationEngine.advance(feb28, all, 8L)
        val leap = RotationEngine.advance(feb28.plusDays(1), all, 8L, before.state)
        val after = RotationEngine.advance(feb28.plusDays(2), all, 8L, leap.state)
        assertEquals(366, leap.sceneId)
        assertEquals(setOf(before.sceneId!!, 366), leap.state.usedIds)
        assertEquals(RotationEngine.order(2028, 8L)[1], after.sceneId)
        assertEquals(3, after.state.usedIds.size)
    }

    @Test fun `first install on leap day selects the exclusive scene`() {
        val result = RotationEngine.advance(LocalDate.of(2028, 2, 29), all, 7L)
        assertEquals(366, result.sceneId)
        assertEquals(setOf(366), result.state.usedIds)
    }

    @Test fun `missing leap scene never substitutes a new regular draw`() {
        val day = LocalDate.of(2028, 2, 28)
        val before = RotationEngine.advance(day, all, 11L)
        val missing = RotationEngine.advance(day.plusDays(1), regular, 11L, before.state)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, missing.status)
        assertEquals(before.sceneId, missing.sceneId)
        assertEquals(before.state, missing.state)
        val restored = RotationEngine.advance(day.plusDays(1), all, 11L, missing.state)
        assertEquals(RotationStatus.SELECTED, restored.status)
        assertEquals(366, restored.sceneId)
    }

    @Test fun `missing leap scene on first install stays empty`() {
        val result = RotationEngine.advance(LocalDate.of(2028, 2, 29), regular, 9L)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, result.status)
        assertNull(result.sceneId)
        assertTrue(result.state.usedIds.isEmpty())
        assertNull(result.state.lastDate)
    }

    @Test fun `leap art alone is unavailable on every ordinary date`() {
        for (date in listOf(LocalDate.of(2027, 2, 28), LocalDate.of(2028, 1, 1),
            LocalDate.of(2028, 3, 1), LocalDate.of(2028, 12, 31))) {
            val result = RotationEngine.advance(date, setOf(366), 1L)
            assertNull(result.sceneId)
            assertEquals(RotationStatus.WAITING_FOR_CONTENT, result.status)
            assertTrue(result.state.usedIds.isEmpty())
        }
    }

    @Test fun `a missing March first regular scene never holds the leap wallpaper`() {
        val leapDay = LocalDate.of(2028, 2, 29)
        val leap = RotationEngine.advance(leapDay, setOf(366), 9L)
        val next = RotationEngine.advance(leapDay.plusDays(1), setOf(366), 9L, leap.state)
        assertNull(next.sceneId)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, next.status)
        assertEquals(leap.state, next.state)
    }

    @Test fun `clock rollback from a leap day never displays leap art on February 28`() {
        val day = LocalDate.of(2028, 2, 29)
        val leap = RotationEngine.advance(day, all, 9L)
        val back = RotationEngine.advance(day.minusDays(1), all, 9L, leap.state)
        assertEquals(RotationStatus.DATE_ROLLED_BACK, back.status)
        assertNull(back.sceneId)
        assertEquals(leap.state, back.state)
    }

    @Test fun `same local date survives process reconstruction and ignores a changed seed`() {
        val date = LocalDate.of(2028, 6, 15)
        val first = RotationEngine.advance(date, all, 123L)
        val reconstructed = RotationState(first.state.year, first.state.seed,
            first.state.usedIds.toSet(), LocalDate.parse(first.state.lastDate.toString()), first.state.lastSceneId)
        val retry = RotationEngine.advance(date, all, 999L, reconstructed)
        assertEquals(first.sceneId, retry.sceneId)
        assertEquals(first.state, retry.state)
        assertEquals(RotationStatus.ALREADY_SELECTED, retry.status)
    }

    @Test fun `selected asset disappearing does not consume a second scene on the same day`() {
        val date = LocalDate.of(2028, 5, 10)
        val first = RotationEngine.advance(date, all, 6L)
        val missing = RotationEngine.advance(date, all - first.sceneId!!, 6L, first.state)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, missing.status)
        assertNull(missing.sceneId)
        assertEquals(first.state, missing.state)
        assertEquals(RotationStatus.ALREADY_SELECTED,
            RotationEngine.advance(date, all, 6L, missing.state).status)
    }

    @Test fun `missed dates do not consume unseen scenes`() {
        val firstDay = LocalDate.of(2028, 1, 1)
        val first = RotationEngine.advance(firstDay, all, 27L)
        val later = RotationEngine.advance(firstDay.plusDays(200), all, 27L, first.state)
        assertEquals(2, later.state.usedIds.size)
        assertEquals(RotationEngine.order(2028, 27L)[1], later.sceneId)
        assertFalse(366 in later.state.usedIds)
    }

    @Test fun `first midyear install starts a regular deck without backfilling history`() {
        val result = RotationEngine.advance(LocalDate.of(2028, 7, 20), all, 55L)
        assertEquals(RotationEngine.order(2028, 55L).first(), result.sceneId)
        assertEquals(1, result.state.usedIds.size)
    }

    @Test fun `new available content is merged without replaying used scenes`() {
        val date = LocalDate.of(2027, 1, 1)
        val first = RotationEngine.advance(date, setOf(10, 20), 4L)
        val second = RotationEngine.advance(date.plusDays(1), setOf(10, 20), 4L, first.state)
        val waiting = RotationEngine.advance(date.plusDays(2), setOf(10, 20), 4L, second.state)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, waiting.status)
        assertEquals(second.sceneId, waiting.sceneId)
        assertEquals(second.state, waiting.state)
        val added = RotationEngine.advance(date.plusDays(2), setOf(10, 20, 30), 4L, waiting.state)
        assertEquals(30, added.sceneId)
        assertEquals(setOf(10, 20, 30), added.state.usedIds)
    }

    @Test fun `failed applies can retry an identical candidate without mutation`() {
        val date = LocalDate.of(2028, 8, 2)
        val prior = RotationEngine.advance(date.minusDays(1), all, 200L).state
        val snapshot = prior.copy(usedIds = prior.usedIds.toSet())
        val failedProposal = RotationEngine.advance(date, all, 200L, prior)
        val retried = RotationEngine.advance(date, all, 200L, prior)
        assertEquals(snapshot, prior)
        assertEquals(failedProposal, retried)
        assertEquals(prior.usedIds.size + 1, retried.state.usedIds.size)
    }

    @Test fun `December to January starts a new annual ledger and permits repeats`() {
        val previous = RotationState(2027, 10L, regular, LocalDate.of(2027, 12, 31), 12)
        val result = RotationEngine.advance(LocalDate.of(2028, 1, 1), all, 10L, previous)
        assertEquals(RotationStatus.SELECTED, result.status)
        assertEquals(2028, result.state.year)
        assertEquals(1, result.state.usedIds.size)
        assertTrue(result.sceneId in previous.usedIds)
        assertEquals(RotationEngine.order(2028, 10L).first(), result.sceneId)
    }

    @Test fun `forward jumps of several years create the actual current year ledger`() {
        val old = RotationEngine.advance(LocalDate.of(2026, 12, 31), all, 32L)
        val current = RotationEngine.advance(LocalDate.of(2030, 1, 9), all, 32L, old.state)
        assertEquals(2030, current.state.year)
        assertEquals(setOf(current.sceneId), current.state.usedIds)
    }

    @Test fun `date rollback within year cannot consume a scene or reset the seed`() {
        val date = LocalDate.of(2028, 7, 2)
        val prior = RotationEngine.advance(date, all, 101L)
        val back = RotationEngine.advance(date.minusDays(1), all, 202L, prior.state)
        assertEquals(RotationStatus.DATE_ROLLED_BACK, back.status)
        assertEquals(prior.sceneId, back.sceneId)
        assertEquals(prior.state, back.state)
    }

    @Test fun `year rollback cannot restart a used future deck`() {
        val prior = RotationEngine.advance(LocalDate.of(2029, 1, 1), all, 45L)
        val back = RotationEngine.advance(LocalDate.of(2028, 12, 31), all, 56L, prior.state)
        assertEquals(RotationStatus.DATE_ROLLED_BACK, back.status)
        assertEquals(prior.state, back.state)
        assertEquals(prior.sceneId, back.sceneId)
    }

    @Test fun `empty future ledger recovers after a clock correction`() {
        val empty = RotationEngine.advance(LocalDate.of(2030, 1, 1), emptySet(), 6L)
        val corrected = RotationEngine.advance(LocalDate.of(2026, 12, 3), all, 6L, empty.state)
        assertEquals(RotationStatus.SELECTED, corrected.status)
        assertEquals(2026, corrected.state.year)
    }

    @Test fun `empty content never consumes a scene`() {
        val result = RotationEngine.advance(LocalDate.of(2028, 1, 1), emptySet(), 2L)
        assertEquals(RotationStatus.WAITING_FOR_CONTENT, result.status)
        assertNull(result.sceneId)
        assertTrue(result.state.usedIds.isEmpty())
        assertNull(result.state.lastDate)
    }

    @Test fun `all regular scenes used is exhausted even when leap scene is not used`() {
        val prior = RotationState(2028, 3L, regular, LocalDate.of(2028, 12, 30), 35)
        val exhausted = RotationEngine.advance(LocalDate.of(2028, 12, 31), all, 3L, prior)
        assertEquals(RotationStatus.EXHAUSTED, exhausted.status)
        assertEquals(35, exhausted.sceneId)
        assertEquals(prior, exhausted.state)
    }

    @Test fun `exhaustion cannot retain an expired leap scene`() {
        val prior = RotationState(2028, 3L, all, LocalDate.of(2028, 2, 29), 366)
        val exhausted = RotationEngine.advance(LocalDate.of(2028, 3, 1), all, 3L, prior)
        assertEquals(RotationStatus.EXHAUSTED, exhausted.status)
        assertNull(exhausted.sceneId)
    }

    @Test fun `regular exhaustion does not prevent the exclusive leap day`() {
        val prior = RotationState(2028, 5L, regular, LocalDate.of(2028, 2, 28), 22)
        val leap = RotationEngine.advance(LocalDate.of(2028, 2, 29), all, 5L, prior)
        assertEquals(RotationStatus.SELECTED, leap.status)
        assertEquals(366, leap.sceneId)
    }

    @Test fun `caller owned available and used sets are not mutated`() {
        val used = mutableSetOf(1)
        val available = mutableSetOf(1, 2, 3, 366)
        val prior = RotationState(2028, 5L, used, LocalDate.of(2028, 1, 1), 1)
        RotationEngine.advance(LocalDate.of(2028, 1, 2), available, 5L, prior)
        assertEquals(setOf(1), used)
        assertEquals(setOf(1, 2, 3, 366), available)
    }

    @Test(expected = IllegalArgumentException::class) fun `out of range available IDs are rejected`() {
        RotationEngine.advance(LocalDate.of(2028, 1, 1), setOf(0, 1, 367), 2L)
    }

    @Test fun `invalid persisted states are rejected rather than silently resetting history`() {
        val invalid = listOf<() -> RotationState>(
            { RotationState(2028, 1L, setOf(0)) },
            { RotationState(2028, 1L, setOf(367)) },
            { RotationState(2028, 1L, lastDate = LocalDate.of(2028, 1, 1)) },
            { RotationState(2028, 1L, setOf(1), lastSceneId = 1) },
            { RotationState(2028, 1L, setOf(1), LocalDate.of(2029, 1, 1), 1) },
            { RotationState(2028, 1L, setOf(1), LocalDate.of(2028, 1, 1), 2) },
            { RotationState(2027, 1L, setOf(366)) },
            { RotationState(2028, 1L, setOf(366), LocalDate.of(2028, 3, 1), 366) },
        )
        for (create in invalid) {
            try {
                create()
                fail("Invalid persisted rotation state was accepted")
            } catch (_: IllegalArgumentException) {
                // Expected: caller must surface corruption, not erase the no-repeat history.
            }
        }
    }
}
