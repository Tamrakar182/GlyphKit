package com.glyphkit.observability.metrics

import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.MetricKind
import com.glyphkit.observability.api.MetricsCollector
import com.glyphkit.observability.api.TimeWindow
import com.glyphkit.observability.storage.writeAtomically
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlinx.serialization.Serializable

/** Totals of one series over a period. Percentiles are approximate, within about 10%. */
@Serializable
data class Aggregate(
    var count: Long = 0,
    var sum: Double = 0.0,
    var min: Double = Double.MAX_VALUE,
    var max: Double = -Double.MAX_VALUE,
    var last: Double = 0.0,
    val buckets: MutableMap<Int, Long> = mutableMapOf(),
) {
    val average: Double get() = if (count == 0L) 0.0 else sum / count

    fun add(value: Double, histogram: Boolean) {
        count++
        sum += value
        min = minOf(min, value)
        max = maxOf(max, value)
        last = value
        if (histogram) buckets.merge(bucketOf(value), 1L, Long::plus)
    }

    /** [later] must cover a later period, so that its last value wins. */
    fun merge(later: Aggregate) {
        if (later.count == 0L) return
        count += later.count
        sum += later.sum
        min = minOf(min, later.min)
        max = maxOf(max, later.max)
        last = later.last
        for ((bucket, n) in later.buckets) buckets.merge(bucket, n, Long::plus)
    }

    fun percentile(fraction: Double): Double {
        val total = buckets.values.sum()
        if (total == 0L) return average
        var seen = 0L
        for ((bucket, n) in buckets.toSortedMap()) {
            seen += n
            if (seen >= fraction * total) return GROWTH.pow(bucket + 0.5).coerceIn(min, max)
        }
        return max
    }

    companion object {
        /** Four buckets per doubling. */
        private val GROWTH = 2.0.pow(0.25)
        private fun bucketOf(value: Double) = if (value <= 1e-6) -80 else floor(ln(value) / ln(GROWTH)).toInt()
    }
}

@Serializable
data class SeriesKey(val name: String, val label: String = "")

@Serializable
data class SeriesPoint(val start: Long, val key: SeriesKey, val value: Aggregate)

/**
 * Totals per hour, kept for the retention period, plus per-minute totals for the last two hours.
 * Hours follow the local time zone, so "today" is right in zones with 30 or 45 minute offsets.
 */
class AggregateStore(private val directory: File?, private val zone: ZoneId = ZoneId.systemDefault()) {
    private val hours = sortedMapOf<Long, MutableMap<SeriesKey, Aggregate>>()
    private val minutes = sortedMapOf<Long, MutableMap<SeriesKey, Aggregate>>()
    private val dirtyDays = mutableSetOf<LocalDate>()

    fun add(name: String, label: String, value: Double, histogram: Boolean, at: Instant = Instant.now()) = synchronized(this) {
        val key = SeriesKey(name, label)
        val hour = align(at, HOUR)
        hours.getOrPut(hour, ::mutableMapOf).getOrPut(key, ::Aggregate).add(value, histogram)
        val minute = align(at, MINUTE)
        if (minutes.getOrPut(minute, ::mutableMapOf).getOrPut(key, ::Aggregate).also { it.add(value, histogram) }.count == 1L) {
            minutes.headMap(minute - 2 * HOUR).clear()
        }
        dirtyDays += LocalDate.ofInstant(Instant.ofEpochMilli(hour), zone)
        Unit
    }

    /** Adds totals made elsewhere, such as on the phone. */
    fun add(point: SeriesPoint) = synchronized(this) {
        val at = Instant.ofEpochMilli(point.start)
        hours.getOrPut(align(at, HOUR), ::mutableMapOf).getOrPut(point.key, ::Aggregate).merge(point.value)
        minutes.getOrPut(align(at, MINUTE), ::mutableMapOf).getOrPut(point.key, ::Aggregate).merge(point.value)
        dirtyDays += LocalDate.ofInstant(at, zone)
        Unit
    }

    private fun align(at: Instant, size: Long): Long {
        val offset = zone.rules.getOffset(at).totalSeconds * 1000L
        return Math.floorDiv(at.toEpochMilli() + offset, size) * size - offset
    }

    /** Points for [name], one per period, with labels kept apart. */
    fun series(name: String, window: TimeWindow, label: String? = null): List<SeriesPoint> = synchronized(this) {
        val fine = window.to.toEpochMilli() - window.from.toEpochMilli() <= HOUR
        val size = if (fine) MINUTE else HOUR
        val source = if (fine) minutes else hours
        source.tailMap(window.from.toEpochMilli() - size + 1).entries
            .takeWhile { it.key <= window.to.toEpochMilli() }
            .flatMap { (start, values) ->
                values.filter { (key, _) -> key.name == name && (label == null || key.label == label) }
                    .map { (key, value) -> SeriesPoint(start, key, value.copy(buckets = value.buckets.toMutableMap())) }
            }
    }

    fun total(name: String, window: TimeWindow, label: String? = null): Aggregate =
        Aggregate().also { total -> series(name, window, label).forEach { total.merge(it.value) } }

    fun byLabel(name: String, window: TimeWindow): Map<String, Aggregate> =
        series(name, window).groupBy { it.key.label }.mapValues { (_, points) -> Aggregate().also { total -> points.forEach { total.merge(it.value) } } }

    fun load(retentionDays: Int) {
        val files = directory?.listFiles { file -> file.extension == "json" }.orEmpty()
        val cutoff = LocalDate.now(zone).minusDays(retentionDays.toLong())
        for (file in files) {
            val day = runCatching { LocalDate.parse(file.nameWithoutExtension) }.getOrNull() ?: continue
            if (day < cutoff) {
                file.delete()
                continue
            }
            val points = runCatching { GlyphJson.decodeFromString<List<SeriesPoint>>(file.readText()) }.getOrNull() ?: continue
            restore(points, hours)
        }
        // Without these, "the last hour" would be empty after every restart.
        val oldest = System.currentTimeMillis() - 2 * HOUR
        recentFile?.let { runCatching { GlyphJson.decodeFromString<List<SeriesPoint>>(it.readText()) }.getOrNull() }?.let { points -> restore(points.filter { it.start >= oldest }, minutes) }
    }

    private fun restore(points: List<SeriesPoint>, into: MutableMap<Long, MutableMap<SeriesKey, Aggregate>>) = synchronized(this) {
        for (point in points) {
            val period = into.getOrPut(point.start, ::mutableMapOf)
            val live = period[point.key]
            period[point.key] = point.value.also { stored -> live?.let(stored::merge) }
        }
    }

    private val recentFile = directory?.let { File(it, "recent.json") }

    fun save() {
        val directory = directory ?: return
        val recent = synchronized(this) {
            if (dirtyDays.isEmpty()) null else GlyphJson.encodeToString(minutes.flatMap { (start, values) -> values.map { SeriesPoint(start, it.key, it.value) } })
        }
        if (recent != null) writeAtomically(File(directory, "recent.json"), recent)
        val pending = synchronized(this) {
            dirtyDays.associateWith { day ->
                val from = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val to = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                GlyphJson.encodeToString(hours.subMap(from, to).flatMap { (start, values) -> values.map { SeriesPoint(start, it.key, it.value) } })
            }.also { dirtyDays.clear() }
        }
        for ((day, json) in pending) writeAtomically(File(directory, "$day.json"), json)
    }

    fun clear() = synchronized(this) {
        hours.clear()
        minutes.clear()
        dirtyDays.clear()
        directory?.listFiles { file -> file.extension == "json" }.orEmpty().forEach { it.delete() }
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
    }
}

class DefaultMetrics(private val store: AggregateStore) : MetricsCollector {
    private val outbox = HashMap<SeriesKey, Aggregate>()
    /** While true, totals are also kept for [take]. */
    @Volatile var forwarding = false

    /** What was measured since the last call, for the paired computer. */
    fun take(now: Long = System.currentTimeMillis()): List<SeriesPoint> = synchronized(outbox) {
        outbox.map { SeriesPoint(now, it.key, it.value) }.also { outbox.clear() }
    }

    override fun count(metric: Metric, by: Long, label: String) = add(metric, by.toDouble(), label)
    override fun gauge(metric: Metric, value: Double, label: String) = add(metric, value, label)
    override fun record(metric: Metric, value: Double, label: String) = add(metric, value, label)

    private fun add(metric: Metric, value: Double, label: String) {
        if (!value.isFinite()) return
        runCatching { store.add(metric.name, label, value, metric.kind == MetricKind.HISTOGRAM) }
        // Both ends count the messages between them, so the phone keeps its own count of those.
        if (forwarding && !metric.name.startsWith("TRANSPORT")) synchronized(outbox) { outbox.getOrPut(SeriesKey(metric.name, label), ::Aggregate).add(value, metric.kind == MetricKind.HISTOGRAM) }
    }
}
