package com.orihon.yoru.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DecimalStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * Wallpaper clock settings adapted from Orihon's unified clock controls.
 * Values are persisted by enum name so adding a face never shifts saved settings.
 * Yoru artworks are complete scenes without subject cut-outs, so the clock is always
 * drawn in front of the artwork; Orihon's behind-the-paper depth solver does not apply.
 */
enum class ClockLayout { INLINE, STACKED, DATE_ONLY, NONE }
enum class ClockFace { FRAUNCES_LIGHT, FRAUNCES_SOFT, INSTRUMENT_MEDIUM, DOTO, IBM_PLEX_MONO, BARLOW_CONDENSED }
enum class ClockAlignment { LEFT, CENTRE, RIGHT }
enum class ClockDateFormat { LONG, SHORT, COMPACT }
enum class HourFormat { SYSTEM, H12, H24 }
enum class ClockColour { AUTO, LAMPLIGHT }

data class ClockSettings(
    val layout: ClockLayout = ClockLayout.INLINE,
    val face: ClockFace = ClockFace.FRAUNCES_LIGHT,
    val alignment: ClockAlignment = ClockAlignment.CENTRE,
    val sizeScale: Float = 1f,
    val verticalFraction: Float = .18f,
    val showDate: Boolean = true,
    val dateFormat: ClockDateFormat = ClockDateFormat.LONG,
    val hourFormat: HourFormat = HourFormat.SYSTEM,
    val latinDigits: Boolean = false,
    val colour: ClockColour = ClockColour.AUTO,
) {
    val showsTime: Boolean get() = layout == ClockLayout.INLINE || layout == ClockLayout.STACKED
    val visible: Boolean get() = layout != ClockLayout.NONE

    /** Sanitize restored data before using it in graphics code. */
    fun normalized() = copy(
        sizeScale = if (sizeScale.isFinite()) sizeScale.coerceIn(MIN_SIZE, MAX_SIZE) else 1f,
        verticalFraction = if (verticalFraction.isFinite()) verticalFraction.coerceIn(MIN_TOP, MAX_TOP) else .18f,
    )

    companion object {
        const val MIN_SIZE = .6f
        const val MAX_SIZE = 1.4f
        const val MIN_TOP = .06f
        const val MAX_TOP = .45f
    }
}

data class ClockText(val hours: String, val minutes: String, val period: String?, val date: String) {
    val inline: String get() = "$hours:$minutes"
}

object ClockFormatter {
    fun format(
        now: LocalDateTime,
        settings: ClockSettings,
        locale: Locale = Locale.getDefault(),
        systemUses24Hour: Boolean = true,
    ): ClockText {
        val is24 = when (settings.hourFormat) {
            HourFormat.SYSTEM -> systemUses24Hour
            HourFormat.H12 -> false
            HourFormat.H24 -> true
        }
        val digits = if (settings.latinDigits) DecimalStyle.STANDARD else DecimalStyle.of(locale)
        fun number(value: Int) = value.toString().padStart(2, '0').map { c ->
            if (c in '0'..'9') (digits.zeroDigit.code + c.digitToInt()).toChar() else c
        }.joinToString("")
        val hour = if (is24) now.hour else ((now.hour + 11) % 12) + 1
        val pattern = when (settings.dateFormat) {
            ClockDateFormat.LONG -> "EEEE d MMMM"
            ClockDateFormat.SHORT -> "d MMM"
            ClockDateFormat.COMPACT -> "EEE d"
        }
        val rawDate = now.format(DateTimeFormatter.ofPattern(pattern, locale).withDecimalStyle(digits))
        return ClockText(
            hours = number(hour),
            minutes = number(now.minute),
            period = if (is24) null else now.format(DateTimeFormatter.ofPattern("a", locale)),
            date = if (settings.dateFormat == ClockDateFormat.COMPACT) rawDate else rawDate.uppercase(locale),
        )
    }
}

/** The start of the next wall-clock minute. A live clock redraws only while visible. */
fun nextMinute(now: Instant): Instant = now.truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES)
