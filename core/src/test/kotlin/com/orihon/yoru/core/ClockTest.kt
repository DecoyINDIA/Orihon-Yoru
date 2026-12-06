package com.orihon.yoru.core

import java.time.Instant
import java.time.LocalDateTime
import java.util.Locale
import org.junit.Assert.*
import org.junit.Test

class ClockTest {
    private val evening = LocalDateTime.of(2028, 3, 7, 21, 5)

    @Test fun `twenty four hour clock pads both fields and uppercases the long date`() {
        val text = ClockFormatter.format(evening, ClockSettings(hourFormat = HourFormat.H24), Locale.UK)
        assertEquals("21", text.hours)
        assertEquals("05", text.minutes)
        assertNull(text.period)
        assertEquals("21:05", text.inline)
        assertEquals("TUESDAY 7 MARCH", text.date)
    }

    @Test fun `twelve hour clock and system preference choose the period`() {
        val twelve = ClockFormatter.format(evening, ClockSettings(hourFormat = HourFormat.H12), Locale.UK)
        assertEquals("09", twelve.hours)
        assertNotNull(twelve.period)
        val system = ClockFormatter.format(evening, ClockSettings(), Locale.UK, systemUses24Hour = false)
        assertEquals("09", system.hours)
        val midnight = ClockFormatter.format(evening.withHour(0), ClockSettings(hourFormat = HourFormat.H12), Locale.UK)
        assertEquals("12", midnight.hours)
    }

    @Test fun `compact date keeps its case and short date is uppercase`() {
        assertEquals("Tue 7", ClockFormatter.format(evening, ClockSettings(dateFormat = ClockDateFormat.COMPACT), Locale.UK).date)
        assertEquals("7 MAR", ClockFormatter.format(evening, ClockSettings(dateFormat = ClockDateFormat.SHORT), Locale.UK).date)
    }

    @Test fun `native digits are used unless latin digits are requested`() {
        val arabic = Locale.forLanguageTag("ar-EG")
        val native = ClockFormatter.format(evening, ClockSettings(hourFormat = HourFormat.H24), arabic)
        assertEquals("٢١", native.hours)
        val latin = ClockFormatter.format(evening, ClockSettings(hourFormat = HourFormat.H24, latinDigits = true), arabic)
        assertEquals("21", latin.hours)
    }

    @Test fun `normalized settings clamp restored geometry`() {
        val restored = ClockSettings(sizeScale = 9f, verticalFraction = Float.NaN).normalized()
        assertEquals(ClockSettings.MAX_SIZE, restored.sizeScale, 0f)
        assertEquals(.18f, restored.verticalFraction, 0f)
        assertEquals(ClockSettings.MIN_TOP, ClockSettings(verticalFraction = 0f).normalized().verticalFraction, 0f)
    }

    @Test fun `layout reports whether time and any clock are visible`() {
        assertTrue(ClockSettings().showsTime)
        assertFalse(ClockSettings(layout = ClockLayout.DATE_ONLY).showsTime)
        assertTrue(ClockSettings(layout = ClockLayout.DATE_ONLY).visible)
        assertFalse(ClockSettings(layout = ClockLayout.NONE).visible)
    }

    @Test fun `next minute is the following wall clock boundary`() {
        assertEquals(Instant.parse("2028-03-07T21:06:00Z"), nextMinute(Instant.parse("2028-03-07T21:05:31.250Z")))
        assertEquals(Instant.parse("2028-03-07T21:06:00Z"), nextMinute(Instant.parse("2028-03-07T21:05:00Z")))
    }
}
