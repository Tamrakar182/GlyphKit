package com.glyphkit.observability.api

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** What a person can agree to send to a remote service. Each one is separate and off by default. */
enum class ConsentCategory { CRASH_REPORTING, PERFORMANCE_DIAGNOSTICS, PRODUCT_ANALYTICS }

@Serializable
data class ObservabilitySettings(
    val logLevel: Severity = Severity.DEBUG,
    /** Overrides [logLevel] by module name. */
    val moduleLevels: Map<String, Severity> = emptyMap(),
    /** Turning this off stops analytics events and their totals. Logs and crash reports stay. */
    val analyticsEnabled: Boolean = true,
    val tracingEnabled: Boolean = true,
    val debugLogHours: Int = 24,
    val logDays: Int = 7,
    val eventDays: Int = 7,
    val traceDays: Int = 7,
    val aggregateDays: Int = 90,
    val crashDays: Int = 30,
    /** Applies to each of debug logs, logs, events and traces. */
    val maxMegabytesPerStore: Int = 20,
    val consents: Set<ConsentCategory> = emptySet(),
) {
    fun levelFor(module: String) = moduleLevels[module] ?: logLevel
}

/** Identity of the process doing the recording. */
data class ObservedApp(val node: String, val component: String, val version: String, val protocolVersion: Int)

enum class TimeRange { LAST_15_MINUTES, LAST_HOUR, TODAY, LAST_7_DAYS, LAST_30_DAYS, LAST_90_DAYS }

data class TimeWindow(val from: Instant, val to: Instant) {
    operator fun contains(time: Instant) = time >= from && time <= to

    companion object {
        fun of(range: TimeRange, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): TimeWindow {
            val from = when (range) {
                TimeRange.LAST_15_MINUTES -> now - Duration.ofMinutes(15)
                TimeRange.LAST_HOUR -> now - Duration.ofHours(1)
                TimeRange.TODAY -> LocalDate.ofInstant(now, zone).atStartOfDay(zone).toInstant()
                TimeRange.LAST_7_DAYS -> now - Duration.ofDays(7)
                TimeRange.LAST_30_DAYS -> now - Duration.ofDays(30)
                TimeRange.LAST_90_DAYS -> now - Duration.ofDays(90)
            }
            return TimeWindow(from, now)
        }
    }
}
