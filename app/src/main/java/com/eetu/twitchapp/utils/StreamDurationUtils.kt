package com.eetu.twitchapp.utils

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

object StreamDurationUtils {

    private val isoFormats = arrayOf(
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd'T'HH:mm:ssXXX"
    )

    /**
     * Parses an ISO-8601 UTC timestamp string (e.g. "2026-11-06T05:04:35Z")
     * into UTC epoch milliseconds. Returns null if unparseable or blank.
     */
    fun parseIsoToEpochMillis(isoString: String?): Long? {
        if (isoString.isNullOrBlank()) return null
        val clean = isoString.trim()

        // 1. Try modern Java 8 Instant API if available (API 26+ and JVM tests)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return java.time.Instant.parse(clean).toEpochMilli()
            } catch (_: Exception) {}
        }

        // 2. Fallback to SimpleDateFormat with UTC
        for (pattern in isoFormats) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val date = sdf.parse(clean)
                if (date != null) return date.time
            } catch (_: Exception) {}
        }
        return null
    }

    /**
     * Calculates the elapsed milliseconds from the given createdAt timestamp to now.
     */
    fun getElapsedMillis(createdAt: String?, nowMillis: Long = System.currentTimeMillis()): Long {
        val startMillis = parseIsoToEpochMillis(createdAt) ?: return 0L
        return (nowMillis - startMillis).coerceAtLeast(0L)
    }

    /**
     * Formats duration into digital clock format:
     * - "1:23:45" if hours > 0
     * - "23:45" if hours == 0 (or "0:45")
     */
    fun formatClockDuration(elapsedMillis: Long): String {
        if (elapsedMillis <= 0L) return ""
        val totalSeconds = elapsedMillis / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L

        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    /**
     * Formats duration into human-readable compact text:
     * - "2h 15m" or "45m" or "< 1m"
     */
    fun formatHumanDuration(elapsedMillis: Long): String {
        if (elapsedMillis <= 0L) return ""
        val totalSeconds = elapsedMillis / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L

        return when {
            hours > 0 && minutes > 0 -> "${hours}h ${minutes}m"
            hours > 0 -> "${hours}h"
            minutes > 0 -> "${minutes}m"
            else -> "< 1m"
        }
    }

    /**
     * Formats duration into an uptime description:
     * - "Live for 2h 15m" or "Live for 45m"
     */
    fun formatUptimeText(elapsedMillis: Long): String {
        val human = formatHumanDuration(elapsedMillis)
        return if (human.isNotEmpty()) "Live for $human" else "Live"
    }
}

/**
 * Remembers and automatically ticks the live stream duration every second.
 * When createdAt is blank or unparseable, returns empty string.
 */
@Composable
fun rememberLiveStreamDuration(
    createdAt: String?,
    includeSeconds: Boolean = true,
    tickIntervalMs: Long = 1000L
): String {
    if (createdAt.isNullOrBlank()) return ""
    val startMillis = remember(createdAt) { StreamDurationUtils.parseIsoToEpochMillis(createdAt) }
        ?: return ""

    val durationText by produceState(
        initialValue = if (includeSeconds) {
            StreamDurationUtils.formatClockDuration(System.currentTimeMillis() - startMillis)
        } else {
            StreamDurationUtils.formatHumanDuration(System.currentTimeMillis() - startMillis)
        },
        key1 = startMillis,
        key2 = includeSeconds
    ) {
        while (true) {
            val elapsed = System.currentTimeMillis() - startMillis
            value = if (includeSeconds) {
                StreamDurationUtils.formatClockDuration(elapsed)
            } else {
                StreamDurationUtils.formatHumanDuration(elapsed)
            }
            delay(tickIntervalMs)
        }
    }
    return durationText
}
