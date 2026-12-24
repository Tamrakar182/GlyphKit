package com.glyphkit.observability.inspector

import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.AnalyticsEvent
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.LogRecord
import com.glyphkit.observability.api.Severity
import com.glyphkit.observability.api.SpanRecord
import com.glyphkit.observability.api.SpanStatus
import com.glyphkit.observability.api.TimeWindow
import com.glyphkit.observability.api.Timestamp
import kotlinx.serialization.Serializable

data class LogFilter(
    val window: TimeWindow? = null,
    val minLevel: Severity = Severity.TRACE,
    val module: String? = null,
    val component: String? = null,
    val event: String? = null,
    val traceId: String? = null,
    val sessionId: String? = null,
    val text: String? = null,
)

data class EventFilter(
    val window: TimeWindow? = null,
    val types: Set<EventType> = emptySet(),
    val source: String? = null,
    val project: String? = null,
    val sessionId: String? = null,
    val failuresOnly: Boolean = false,
    val text: String? = null,
)

@Serializable
data class TraceSummary(
    val traceId: String,
    val name: String,
    val start: Timestamp,
    val spans: Int,
    val nodes: List<String>,
    val status: SpanStatus,
    /** Of the root span, on its own clock. */
    val durationMs: Double,
)

/** Local search over the recent records. Results are newest first and never longer than the limit. */
class Queries(private val source: LocalObservability) {
    fun logs(filter: LogFilter = LogFilter(), limit: Int = 200): List<LogRecord> = source.logs.snapshot().asReversed().asSequence()
        .filter { filter.window == null || it.timestamp in filter.window }
        .filter { it.level >= filter.minLevel }
        .filter { filter.module == null || it.module == filter.module }
        .filter { filter.component == null || it.component == filter.component }
        .filter { filter.event == null || it.event == filter.event }
        .filter { filter.traceId == null || it.traceId == filter.traceId }
        .filter { filter.sessionId == null || it.sessionId == filter.sessionId }
        .filter { filter.text == null || it.message.contains(filter.text, true) || it.event.contains(filter.text, true) }
        .take(limit).toList()

    fun events(filter: EventFilter = EventFilter(), limit: Int = 200): List<AnalyticsEvent> = source.events.snapshot().asReversed().asSequence()
        .filter { filter.window == null || it.timestamp in filter.window }
        .filter { filter.types.isEmpty() || it.type in filter.types }
        .filter { filter.source == null || it.source.equals(filter.source, true) }
        .filter { filter.project == null || it.project == filter.project }
        .filter { filter.sessionId == null || it.sessionId == filter.sessionId }
        .filter { !filter.failuresOnly || it.type.failure }
        .filter { filter.text == null || it.type.name.contains(filter.text, true) || it.properties.values.any { value -> value.contains(filter.text, true) } }
        .take(limit).toList()

    /** Parents come before their children; siblings are in start order. */
    fun trace(traceId: String): List<SpanRecord> {
        val spans = source.spans.snapshot().filter { it.traceId == traceId }.sortedBy { it.start }
        val ids = spans.mapTo(HashSet()) { it.spanId }
        val children = spans.groupBy { span -> span.parentSpanId?.takeIf { it in ids && it != span.spanId } }
        val ordered = LinkedHashSet<SpanRecord>()
        fun visit(span: SpanRecord) {
            if (ordered.add(span)) children[span.spanId].orEmpty().forEach(::visit)
        }
        children[null].orEmpty().forEach(::visit)
        return ordered.toList()
    }

    fun traces(window: TimeWindow? = null, limit: Int = 100): List<TraceSummary> = source.spans.snapshot()
        .filter { window == null || it.start in window }
        .groupBy { it.traceId }
        .map { (traceId, spans) ->
            val ids = spans.mapTo(HashSet()) { it.spanId }
            val root = spans.filter { it.parentSpanId !in ids }.minBy { it.start }
            TraceSummary(
                traceId = traceId,
                name = root.name,
                start = root.start,
                spans = spans.size,
                nodes = spans.map { it.node }.distinct(),
                status = listOf(SpanStatus.ERROR, SpanStatus.SUPPRESSED, SpanStatus.CANCELLED).firstOrNull { status -> spans.any { it.status == status } } ?: SpanStatus.OK,
                durationMs = root.durationMs,
            )
        }
        .sortedByDescending { it.start }
        .take(limit)
}
