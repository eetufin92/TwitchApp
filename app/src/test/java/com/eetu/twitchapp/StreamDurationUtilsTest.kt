package com.eetu.twitchapp

import com.eetu.twitchapp.utils.StreamDurationUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamDurationUtilsTest {

    @Test
    fun testParseIsoToEpochMillis_validIsoStrings() {
        val iso1 = "2026-11-06T05:04:35Z"
        val millis1 = StreamDurationUtils.parseIsoToEpochMillis(iso1)
        assertNotNull(millis1)

        val iso2 = "2026-11-06T05:04:35.000Z"
        val millis2 = StreamDurationUtils.parseIsoToEpochMillis(iso2)
        assertNotNull(millis2)
        assertEquals(millis1, millis2)
    }

    @Test
    fun testParseIsoToEpochMillis_invalidAndEmpty() {
        assertNull(StreamDurationUtils.parseIsoToEpochMillis(null))
        assertNull(StreamDurationUtils.parseIsoToEpochMillis(""))
        assertNull(StreamDurationUtils.parseIsoToEpochMillis("   "))
        assertNull(StreamDurationUtils.parseIsoToEpochMillis("not-a-date"))
    }

    @Test
    fun testFormatClockDuration() {
        // 0 or negative
        assertEquals("", StreamDurationUtils.formatClockDuration(0L))
        assertEquals("", StreamDurationUtils.formatClockDuration(-5000L))

        // Seconds only (e.g. 45 seconds -> 00:45)
        assertEquals("00:45", StreamDurationUtils.formatClockDuration(45_000L))

        // Minutes and seconds (e.g. 14 min 5 sec -> 14:05)
        val minSec = (14 * 60 + 5) * 1000L
        assertEquals("14:05", StreamDurationUtils.formatClockDuration(minSec))

        // Hours, minutes, and seconds (e.g. 2 hours 14 min 5 sec -> 2:14:05)
        val hourMinSec = (2 * 3600 + 14 * 60 + 5) * 1000L
        assertEquals("2:14:05", StreamDurationUtils.formatClockDuration(hourMinSec))

        // Large duration (e.g. 25 hours 0 min 30 sec -> 25:00:30)
        val longStream = (25 * 3600 + 30) * 1000L
        assertEquals("25:00:30", StreamDurationUtils.formatClockDuration(longStream))
    }

    @Test
    fun testFormatHumanDuration() {
        // 0 or negative
        assertEquals("", StreamDurationUtils.formatHumanDuration(0L))
        assertEquals("", StreamDurationUtils.formatHumanDuration(-1000L))

        // Under 1 minute
        assertEquals("< 1m", StreamDurationUtils.formatHumanDuration(30_000L))

        // Minutes only
        assertEquals("15m", StreamDurationUtils.formatHumanDuration(15 * 60 * 1000L))

        // Hours only
        assertEquals("3h", StreamDurationUtils.formatHumanDuration(3 * 3600 * 1000L))

        // Hours and minutes
        val elapsed = (2 * 3600 + 35 * 60) * 1000L
        assertEquals("2h 35m", StreamDurationUtils.formatHumanDuration(elapsed))
    }

    @Test
    fun testFormatUptimeText() {
        val elapsed = (3 * 3600 + 10 * 60) * 1000L
        assertEquals("Live for 3h 10m", StreamDurationUtils.formatUptimeText(elapsed))

        val underMin = 20_000L
        assertEquals("Live for < 1m", StreamDurationUtils.formatUptimeText(underMin))
    }

    @Test
    fun testGetElapsedMillis() {
        val now = 1700000000000L
        val pastIso = "2023-11-14T22:13:20Z"
        val pastMillis = StreamDurationUtils.parseIsoToEpochMillis(pastIso)!!
        val elapsed = StreamDurationUtils.getElapsedMillis(pastIso, nowMillis = pastMillis + 65000L)
        assertEquals(65000L, elapsed)
    }
}
