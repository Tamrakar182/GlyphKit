package com.glyphkit.engine.insights

import com.glyphkit.engine.rules.Rule
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.AnalyticsEvent
import com.glyphkit.observability.api.EventCategory
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.TimeRange
import com.glyphkit.observability.api.TimeWindow
import com.glyphkit.observability.api.Timestamp
import com.glyphkit.observability.inspector.EventFilter
import com.glyphkit.observability.inspector.Queries
import com.glyphkit.observability.metrics.Aggregate
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** A share of something, or null in the dashboard when nothing was counted. 0 of 0 isn't 100%. */
@Serializable data class Ratio(val good: Long, val total: Long) { val percent: Double get() = 100.0 * good / total }
@Serializable data class NamedCount(val name: String, val count: Long, val detail: String? = null)
@Serializable data class Point(val at: Timestamp, val value: Double, val second: Double? = null)
/** [day] is a local date; [counts] has one number per hour. */
@Serializable data class DayActivity(val day: String, val counts: List<Long>)
@Serializable data class BuildPoint(val at: Timestamp, val seconds: Double, val succeeded: Boolean, val project: String? = null, val traceId: String? = null, val note: String? = null)
@Serializable data class Stretch(val source: String, val project: String? = null, val start: Timestamp, val end: Timestamp, val outcome: EventType, val traceId: String? = null)
/** A problem with a way to look closer. */
@Serializable data class Incident(val at: Timestamp, val title: String, val detail: String? = null, val traceId: String? = null)
@Serializable data class ToolUse(val name: String, val calls: Long, val failures: Long, val typicalMs: Double?)

@Serializable
data class Overview(
    val events: Long, val activeSessions: Int, val connectedDevices: Int, val success: Ratio? = null, val hardware: Ratio? = null, val delivery: Ratio? = null,
    val topIntegration: String? = null, val topPattern: String? = null,
)

@Serializable
data class DeveloperActivity(
    val days: List<DayActivity>, val builds: List<BuildPoint>, val buildsSucceeded: Long, val buildsFailed: Long, val buildsCancelled: Long, val failureTypes: List<NamedCount>,
    val sessions: List<LiveSession>, val turns: List<Stretch>, val concurrent: List<Point>, val mostAtOnce: Int, val turnsCompleted: Long, val turnsInterrupted: Long, val turnsFailed: Long,
    val typicalTurnSeconds: Double? = null, val waitingSeconds: Double, val approvals: Long, val longestSessionSeconds: Double? = null,
)

@Serializable
data class GlyphUsage(val patterns: List<NamedCount>, val activeSeconds: Double, val channels: List<NamedCount>, val averageBrightness: Double? = null, val suppressed: List<NamedCount>)

@Serializable
data class SystemHealth(
    /** Typical and slow (95th percentile) round trip. */
    val latency: List<Point>, val hardwareErrors: List<NamedCount>, val connections: List<Incident>, val sessions: Ratio? = null, val memory: Map<String, List<Point>>,
    val crashes: List<Incident>, val errors: List<Incident>, val dropped: Long, val duplicates: Long, val rejected: Long, val skippedFrames: Ratio? = null,
)

@Serializable
data class McpActivity(
    val calls: List<Point>, val tools: List<ToolUse>, val success: Ratio? = null, val clients: List<NamedCount>, val patterns: Long, val rules: List<String>, val previews: List<Incident>, val failures: List<Incident>,
)

/** Everything the Analytics screens show. Lists built from single events reach back seven days at most; totals reach back ninety. */
@Serializable
data class Dashboard(
    val range: TimeRange, val at: Timestamp, val local: Boolean, val overview: Overview, val activity: DeveloperActivity, val glyph: GlyphUsage, val health: SystemHealth, val mcp: McpActivity,
)

class DashboardBuilder(
    private val source: LocalObservability,
    private val sessions: () -> List<LiveSession> = { emptyList() },
    private val devices: () -> Int = { 0 },
    private val rules: () -> List<Rule> = { emptyList() },
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val queries = Queries(source)

    fun build(range: TimeRange, now: Instant = Instant.now()): Dashboard {
        val window = TimeWindow.of(range, now, zone)
        val events = queries.events(EventFilter(window), 20_000)
        val totals = EventType.entries.associateWith { source.aggregates.byLabel("EVENT:$it", window) }
        fun count(type: EventType) = totals.getValue(type).values.sumOf { it.count }
        fun byLabel(metric: Metric) = source.aggregates.byLabel(metric.name, window)
        fun sum(metric: Metric) = byLabel(metric).values.sumOf { it.sum }.toLong()
        fun merged(metric: Metric) = Aggregate().also { all -> byLabel(metric).values.forEach(all::merge) }
        fun ratio(good: Long, bad: Long) = if (good + bad == 0L) null else Ratio(good, good + bad)

        val work = EventType.entries.filter { it.category == EventCategory.AGENT || it.category == EventCategory.BUILD }
        val bySource = work.flatMap { totals.getValue(it).entries }.groupBy({ it.key }, { it.value.count }).mapValues { it.value.sum() }.filterKeys { it.isNotEmpty() }
        val plays = source.aggregates.byLabel("PATTERN:${EventType.PATTERN_PLAYBACK_STARTED}", window)
        val ends = listOf(EventType.PATTERN_PLAYBACK_COMPLETED, EventType.PATTERN_PLAYBACK_CANCELLED)
        val active = ends.map { source.aggregates.byLabel("PATTERN:$it", window) }
        val patterns = plays.entries.sortedByDescending { it.value.count }.map { (id, total) -> NamedCount(id, total.count, "${active.sumOf { it[id]?.sum ?: 0.0 }.toLong() / 1000} s of light") }
        val opened = ratio(count(EventType.GLYPH_SESSION_OPENED), count(EventType.GLYPH_SESSION_FAILED))
        val dropped = sum(Metric.TRANSPORT_DROPPED)
        val succeeded = count(EventType.BUILD_SUCCEEDED); val failed = count(EventType.BUILD_FAILED)
        val completed = count(EventType.AGENT_TURN_COMPLETED); val turnsFailed = count(EventType.AGENT_TURN_FAILED)

        return Dashboard(
            range, now, local = source.app.node == "phone",
            Overview(
                work.sumOf(::count), sessions().size, devices(), ratio(succeeded + completed, failed + turnsFailed), opened,
                ratio(byLabel(Metric.TRANSPORT_MESSAGES)["sent"]?.sum?.toLong() ?: 0, dropped), bySource.maxByOrNull { it.value }?.key, patterns.firstOrNull()?.name,
            ),
            activity(range, now, events, ::count, merged(Metric.AGENT_TURN), byLabel(Metric.AGENT_WAITING).values.sumOf { it.sum }, sum(Metric.AGENT_APPROVALS), merged(Metric.AGENT_SESSION)),
            glyph(events.filter { it.type in ends }, patterns, active.sumOf { it.values.sumOf { total -> total.sum } } / 1000, byLabel(Metric.ANIMATION_SUPPRESSED), source.aggregates.byLabel("PATTERN:${EventType.PATTERN_SUPPRESSED}", window)),
            SystemHealth(
                source.aggregates.series(Metric.TRANSPORT_ROUND_TRIP.name, window).groupBy { it.start }.map { (at, points) -> Aggregate().also { all -> points.forEach { all.merge(it.value) } }.let { Point(Instant.ofEpochMilli(at), it.percentile(0.5), it.percentile(0.95)) } },
                events.filter { it.type.category == EventCategory.GLYPH && it.type.failure }.groupingBy { it.errorCode?.name ?: it.type.name }.eachCount().map { NamedCount(it.key, it.value.toLong()) }.sortedByDescending { it.count },
                events.filter { it.type.category == EventCategory.CONNECTION }.take(20).map(::incident), opened,
                source.aggregates.series(Metric.APP_MEMORY.name, window).groupBy { it.key.label.ifEmpty { source.app.node } }.mapValues { (_, points) -> points.map { Point(Instant.ofEpochMilli(it.start), it.value.average) } },
                source.crashes.list().filter { it.timestamp in window }.take(20).map { Incident(it.timestamp, it.exception.type.substringAfterLast('.'), "${it.node}, ${it.where}${if (it.fatal) "" else ", survived"}", it.traceId) },
                events.filter { it.type.failure }.take(20).map(::incident),
                dropped, sum(Metric.TRANSPORT_DUPLICATES), count(EventType.MESSAGE_REJECTED) + count(EventType.PROTOCOL_VERSION_MISMATCH),
                sum(Metric.ANIMATION_FRAMES).let { shown -> sum(Metric.ANIMATION_SKIPPED_FRAMES).let { skipped -> ratio(shown, skipped) } },
            ),
            mcp(window, events, ::count),
        )
    }

    private fun incident(event: AnalyticsEvent) = Incident(event.timestamp, event.type.name, listOfNotNull(event.errorCode?.name, event.source, event.properties["reason"], event.properties["failedTask"], event.properties["patternId"], event.properties["tool"]).joinToString(", ").ifEmpty { null }, event.traceId)

    private fun activity(range: TimeRange, now: Instant, events: List<AnalyticsEvent>, count: (EventType) -> Long, turn: Aggregate, waiting: Double, approvals: Long, session: Aggregate): DeveloperActivity {
        // The heatmap always shows at least two weeks, or a short range would leave it empty.
        val today = LocalDate.ofInstant(now, zone)
        val days = when (range) { TimeRange.LAST_30_DAYS -> 30; TimeRange.LAST_90_DAYS -> 90; else -> 14 }
        val window = TimeWindow(today.minusDays(days - 1L).atStartOfDay(zone).toInstant(), now)
        val perDay = HashMap<LocalDate, LongArray>()
        for (type in EventType.entries) if (type.category == EventCategory.AGENT || type.category == EventCategory.BUILD) for (point in source.aggregates.series("EVENT:$type", window)) {
            val at = Instant.ofEpochMilli(point.start).atZone(zone)
            perDay.getOrPut(at.toLocalDate()) { LongArray(24) }[at.hour] += point.value.count
        }
        val turns = events.filter { it.type in TURN_ENDS && it.durationMs != null }.take(300).map { Stretch(it.source.orEmpty(), it.project, it.timestamp.minusMillis(it.durationMs!!), it.timestamp, it.type, it.traceId) }
        // Turns still going on count as well, up to now.
        val open = sessions().filter { it.state != SessionState.IDLE }.map { it.since to now }
        val changes = (turns.map { it.start to it.end } + open).flatMap { (start, end) -> listOf(start to 1, end to -1) }.sortedWith(compareBy({ it.first }, { it.second }))
        var level = 0
        val concurrent = changes.map { (at, change) -> level += change; Point(at, level.toDouble()) }
        return DeveloperActivity(
            (0 until days).map { today.minusDays(days - 1L - it) }.map { DayActivity(it.toString(), perDay[it]?.toList() ?: List(24) { 0L }) },
            events.filter { (it.type == EventType.BUILD_SUCCEEDED || it.type == EventType.BUILD_FAILED) && it.durationMs != null }.take(200).reversed()
                .map { BuildPoint(it.timestamp, it.durationMs!! / 1000.0, it.type == EventType.BUILD_SUCCEEDED, it.project, it.traceId, listOfNotNull(it.properties["failureType"], it.properties["failedTask"]).joinToString(" in ").ifEmpty { null }) },
            count(EventType.BUILD_SUCCEEDED), count(EventType.BUILD_FAILED), count(EventType.BUILD_CANCELLED),
            events.filter { it.type == EventType.BUILD_FAILED }.groupingBy { it.properties["failureType"] ?: "UNKNOWN" }.eachCount().map { NamedCount(it.key, it.value.toLong()) }.sortedByDescending { it.count },
            sessions(), turns, concurrent.takeLast(400), concurrent.maxOfOrNull { it.value }?.toInt() ?: 0,
            count(EventType.AGENT_TURN_COMPLETED), count(EventType.AGENT_TURN_INTERRUPTED), count(EventType.AGENT_TURN_FAILED),
            turn.takeIf { it.count > 0 }?.percentile(0.5), waiting, approvals, session.takeIf { it.count > 0 }?.max,
        )
    }

    private fun glyph(ended: List<AnalyticsEvent>, patterns: List<NamedCount>, activeSeconds: Double, measured: Map<String, Aggregate>, patternsHeldBack: Map<String, Aggregate>): GlyphUsage {
        val lit = LongArray(DeviceProfile.PHONE_2A.channelCount)
        for (event in ended) event.properties["channelUse"]?.split(',')?.forEachIndexed { i, ms -> if (i < lit.size) lit[i] += ms.toLongOrNull() ?: 0 }
        val weighted = ended.mapNotNull { event -> event.properties["averageBrightness"]?.toDoubleOrNull()?.let { it to (event.durationMs ?: 0).coerceAtLeast(1) } }
        return GlyphUsage(
            patterns, activeSeconds, DeviceProfile.PHONE_2A.channels.map { NamedCount(it.name, lit[it.index] / 1000) },
            if (weighted.isEmpty()) null else weighted.sumOf { it.first * it.second } / weighted.sumOf { it.second },
            // By reason where the phone sent its measurements, otherwise by pattern.
            (measured.ifEmpty { patternsHeldBack }).map { NamedCount(it.key, it.value.count) }.sortedByDescending { it.count },
        )
    }

    private fun mcp(window: TimeWindow, events: List<AnalyticsEvent>, count: (EventType) -> Long): McpActivity {
        val calls = source.aggregates.byLabel(Metric.MCP_CALLS.name, window)
        val failures = source.aggregates.byLabel(Metric.MCP_FAILURES.name, window)
        val latency = source.aggregates.byLabel(Metric.MCP_LATENCY.name, window)
        val total = calls.values.sumOf { it.sum }.toLong()
        val bad = failures.values.sumOf { it.sum }.toLong()
        return McpActivity(
            source.aggregates.series(Metric.MCP_CALLS.name, window).groupBy { it.start }.map { (at, points) -> Point(Instant.ofEpochMilli(at), points.sumOf { it.value.sum }) },
            calls.map { (name, value) -> ToolUse(name, value.sum.toLong(), failures[name]?.sum?.toLong() ?: 0, latency[name]?.percentile(0.5)) }.sortedByDescending { it.calls },
            if (total == 0L) null else Ratio((total - bad).coerceAtLeast(0), total),
            events.filter { it.type == EventType.MCP_TOOL_CALLED }.groupingBy { it.properties["client"] ?: "unnamed" }.eachCount().map { NamedCount(it.key, it.value.toLong()) }.sortedByDescending { it.count },
            count(EventType.MCP_PATTERN_GENERATED), rules().filter { it.author !in setOf("user", "glyphkit") }.map { it.name },
            events.filter { it.type == EventType.MCP_PREVIEW_GENERATED || it.type == EventType.PATTERN_PREVIEWED }.take(20).map { Incident(it.timestamp, it.properties["patternId"] ?: "a pattern", it.properties["kind"] ?: it.properties["output"]?.let { "on the $it" }, it.traceId) },
            events.filter { it.type.category == EventCategory.MCP && it.type.failure }.take(20).map(::incident),
        )
    }

    private companion object { val TURN_ENDS = setOf(EventType.AGENT_TURN_COMPLETED, EventType.AGENT_TURN_FAILED, EventType.AGENT_TURN_INTERRUPTED) }
}
