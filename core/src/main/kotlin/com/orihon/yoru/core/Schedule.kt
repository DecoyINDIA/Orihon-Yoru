package com.orihon.yoru.core

import java.time.ZonedDateTime

/**
 * The next local day's start, not a fixed 24-hour delay. Handles daylight saving and skipped
 * civil dates. Adapted from Orihon CoreSchedule at d49bd0d978f559fd26abb6ab06570c283563e08f.
 * Android's actual background execution can occur later than this requested instant.
 */
fun nextLocalMidnight(now: ZonedDateTime): ZonedDateTime =
    now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
