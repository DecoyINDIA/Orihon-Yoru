package com.orihon.yoru.core

import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ScheduleTest {
    @Test fun `next local midnight is strictly after the current instant`() {
        for (zone in listOf("UTC", "Asia/Kolkata", "America/New_York", "Pacific/Apia")) {
            for (time in listOf("2028-01-01T00:00:00", "2028-06-01T23:59:59", "2028-12-31T12:00:00")) {
                val now = java.time.LocalDateTime.parse(time).atZone(ZoneId.of(zone))
                val next = nextLocalMidnight(now)
                assertTrue(next.toInstant().isAfter(now.toInstant()))
                assertEquals(now.toLocalDate().plusDays(1), next.toLocalDate())
                assertEquals(now.zone, next.zone)
            }
        }
    }

    @Test fun `spring daylight saving day is 23 hours`() {
        val now = ZonedDateTime.of(2028, 3, 12, 0, 0, 0, 0, ZoneId.of("America/New_York"))
        assertEquals(23L, Duration.between(now, nextLocalMidnight(now)).toHours())
    }

    @Test fun `autumn daylight saving day is 25 hours`() {
        val now = ZonedDateTime.of(2028, 11, 5, 0, 0, 0, 0, ZoneId.of("America/New_York"))
        assertEquals(25L, Duration.between(now, nextLocalMidnight(now)).toHours())
    }

    @Test fun `skipped civil day normalizes to the next valid start`() {
        val now = ZonedDateTime.of(2011, 12, 29, 12, 0, 0, 0, ZoneId.of("Pacific/Apia"))
        val next = nextLocalMidnight(now)
        assertEquals(LocalDate.of(2011, 12, 31), next.toLocalDate())
        assertTrue(next.toInstant().isAfter(now.toInstant()))
        assertEquals(12L, Duration.between(now, next).toHours())
    }

    @Test fun `timezone change schedules midnight in the newly selected zone`() {
        val instant = java.time.Instant.parse("2028-12-31T20:00:00Z")
        val india = nextLocalMidnight(instant.atZone(ZoneId.of("Asia/Kolkata")))
        val losAngeles = nextLocalMidnight(instant.atZone(ZoneId.of("America/Los_Angeles")))
        assertEquals(LocalDate.of(2029, 1, 2), india.toLocalDate())
        assertEquals(LocalDate.of(2029, 1, 1), losAngeles.toLocalDate())
        assertNotEquals(india.toInstant(), losAngeles.toInstant())
    }

    @Test fun `leap and common year boundaries use actual local dates`() {
        for ((date, expected) in listOf(
            LocalDate.of(2028, 2, 28) to LocalDate.of(2028, 2, 29),
            LocalDate.of(2028, 2, 29) to LocalDate.of(2028, 3, 1),
            LocalDate.of(2100, 2, 28) to LocalDate.of(2100, 3, 1),
            LocalDate.of(2400, 2, 28) to LocalDate.of(2400, 2, 29),
            LocalDate.of(2028, 12, 31) to LocalDate.of(2029, 1, 1),
        )) {
            assertEquals(expected, nextLocalMidnight(date.atStartOfDay(ZoneId.of("Asia/Kolkata"))).toLocalDate())
        }
    }
}
