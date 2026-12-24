package com.glyphkit.engine.insights

import com.glyphkit.engine.playback.HardwareState
import com.glyphkit.engine.playback.SchedulerState
import com.glyphkit.engine.protocol.LinkRecord
import com.glyphkit.engine.protocol.MessageDirection
import com.glyphkit.engine.rules.Rule
import com.glyphkit.engine.rules.RuleDecision
import com.glyphkit.engine.rules.RuleOutcome
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.AnalyticsEvent
import com.glyphkit.observability.api.EventCategory
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.MetricKind
import com.glyphkit.observability.api.Severity
import com.glyphkit.observability.api.SpanRecord
import com.glyphkit.observability.api.SpanStatus
import com.glyphkit.observability.api.TimeRange
import com.glyphkit.observability.api.TimeWindow
import com.glyphkit.observability.api.Timestamp
import com.glyphkit.observability.inspector.EventFilter
import com.glyphkit.observability.inspector.LogFilter
import com.glyphkit.observability.inspector.Queries
import com.glyphkit.observability.metrics.Aggregate
import java.util.Locale
import kotlinx.serialization.Serializable

@Serializable
enum class InspectorTab(val label: String) {
    EVENTS("Events"), LOGS("Logs"), TRACES("Traces"), NETWORK("Network"), HARDWARE("Hardware"), ANIMATIONS("Animations"),
    SCHEDULER("Scheduler"), MCP("MCP"), RULES("Rules"), PERFORMANCE("Performance"), CRASHES("Crashes"),
}

@Serializable
data class InspectorQuery(
    val tab: InspectorTab, val text: String? = null, val source: String? = null, val project: String? = null, val sessionId: String? = null,
    val type: EventType? = null, val minimumLevel: Severity = Severity.TRACE, val limit: Int = 100,
)

@Serializable enum class Tone { NORMAL, GOOD, WARNING, BAD, MUTED }
@Serializable data class Fact(val label: String, val value: String, val tone: Tone = Tone.NORMAL)

/** One line in a tab. [facts] and [json] open when it is chosen; [json] is already redacted, so it can be copied. */
@Serializable
data class InspectorRow(
    val id: String, val title: String, val at: Timestamp? = null, val subtitle: String? = null, val tone: Tone = Tone.NORMAL,
    val traceId: String? = null, val facts: List<Fact> = emptyList(), val json: String? = null,
)

/** [state] is how things are now, [rows] what happened, newest first. [levels] are the lights as last sent, from 0 to 1. */
@Serializable
data class InspectorPage(
    val tab: InspectorTab, val state: List<Fact> = emptyList(), val rows: List<InspectorRow> = emptyList(), val levels: List<Float>? = null,
    val sources: List<String> = emptyList(), val projects: List<String> = emptyList(),
)

/** What the inspector can see besides the records. On the phone some of it isn't there. */
class InspectorSources(
    val phone: suspend () -> Pair<SchedulerState, HardwareState>? = { null },
    val traffic: () -> List<LinkRecord> = { emptyList() },
    val link: () -> List<Fact> = { emptyList() },
    val decisions: () -> List<RuleDecision> = { emptyList() },
    val rules: () -> List<Rule> = { emptyList() },
)

/** Fills the inspector's tabs. The same on the computer and, for its own records, on the phone. */
class Inspector(private val source: LocalObservability, private val more: InspectorSources) {
    private val queries = Queries(source)

    fun trace(id: String): List<SpanRecord> = queries.trace(id).take(200)

    suspend fun page(query: InspectorQuery): InspectorPage {
        val limit = query.limit.coerceIn(1, 200)
        val page = when (query.tab) {
            InspectorTab.EVENTS -> InspectorPage(
                query.tab, rows = events(query, limit) { true },
                sources = source.events.snapshot().mapNotNull { it.source }.distinct().sorted(), projects = source.events.snapshot().mapNotNull { it.project }.distinct().sorted().take(50),
            )
            InspectorTab.LOGS -> InspectorPage(query.tab, rows = queries.logs(LogFilter(minLevel = query.minimumLevel, sessionId = query.sessionId, text = query.text), limit).map { log ->
                InspectorRow(log.id, log.message, log.timestamp, "${log.node} · ${log.module} · ${log.event}", when (log.level) { Severity.FATAL, Severity.ERROR -> Tone.BAD; Severity.WARN -> Tone.WARNING; Severity.INFO -> Tone.NORMAL; else -> Tone.MUTED }, log.traceId,
                    listOfNotNull(Fact("Level", log.level.name), log.errorCode?.let { Fact("Error", it.name, Tone.BAD) }, log.errorCode?.let { Fact("What to try", it.hint) }, log.exception?.let { Fact("Exception", "${it.type}: ${it.message}") }) + log.attributes.map { Fact(it.key, it.value) }, GlyphJson.encodeToString(log))
            })
            InspectorTab.TRACES -> InspectorPage(query.tab, rows = queries.traces(limit = 1_000).filter { query.text == null || it.name.contains(query.text, true) || it.traceId.startsWith(query.text) }.take(limit).map {
                InspectorRow(it.traceId, traceTitle(it.traceId, it.name), it.start, "${it.spans} steps, ${it.nodes.joinToString(" and ")}, ${ms(it.durationMs)}", tone(it.status), it.traceId)
            })
            InspectorTab.NETWORK -> InspectorPage(query.tab, more.link() + metricFacts(Metric.TRANSPORT_ROUND_TRIP, Metric.TRANSPORT_DROPPED, Metric.TRANSPORT_DUPLICATES, Metric.TRANSPORT_RECONNECTS), more.traffic().filter { query.text == null || it.type.contains(query.text, true) }.take(limit).mapIndexed { i, it ->
                InspectorRow("${it.messageId}-${it.direction}-${it.attempt}-$i", "${if (it.direction == MessageDirection.SENT) "↑" else "↓"} ${it.type}", it.at, listOfNotNull("${it.bytes} bytes", it.roundTripMs?.let { trip -> "confirmed after ${ms(trip)}" }, if (it.attempt > 1) "attempt ${it.attempt}" else null, it.errorCode?.name).joinToString(", "), if (it.errorCode != null) Tone.BAD else Tone.NORMAL, it.traceId,
                    listOf(Fact("Message", it.messageId), Fact("Retries", "${it.attempt - 1}")), GlyphJson.encodeToString(it))
            })
            InspectorTab.HARDWARE -> hardware(query, limit)
            InspectorTab.ANIMATIONS -> InspectorPage(query.tab, metricFacts(Metric.ANIMATION_STARTED, Metric.ANIMATION_COMPLETED, Metric.ANIMATION_PREEMPTED, Metric.ANIMATION_SUPPRESSED, Metric.ANIMATION_FRAMES, Metric.ANIMATION_SKIPPED_FRAMES, Metric.ANIMATION_EVALUATION), events(query, limit) { it.type.category == EventCategory.ANIMATION })
            InspectorTab.SCHEDULER -> scheduler(query, limit)
            InspectorTab.MCP -> InspectorPage(query.tab, metricFacts(Metric.MCP_CLIENTS, Metric.MCP_CALLS, Metric.MCP_FAILURES, Metric.MCP_VALIDATION_FAILURES, Metric.MCP_PATTERNS_GENERATED), source.spans.snapshot().asReversed().asSequence()
                .filter { it.name == "MCP tool called" && (query.text == null || it.attributes.values.any { value -> value.contains(query.text, true) }) }.take(limit)
                .map { InspectorRow(it.spanId, it.attributes["tool"] ?: "?", it.start, "${it.attributes["client"]}, ${ms(it.durationMs)}${it.errorCode?.let { error -> ", $error" }.orEmpty()}", tone(it.status), it.traceId, it.attributes.map { (key, value) -> Fact(key, value) }, GlyphJson.encodeToString(it)) }.toList())
            InspectorTab.RULES -> InspectorPage(query.tab, more.rules().map { Fact(it.name, "${it.events.joinToString(" or ")} → ${it.patternId}", if (it.enabled) Tone.NORMAL else Tone.MUTED) }, more.decisions().filter { query.text == null || it.activity.type.name.contains(query.text, true) }.take(limit).map(::decision))
            InspectorTab.PERFORMANCE -> InspectorPage(query.tab, rows = Metric.entries.mapNotNull(::metricRow))
            InspectorTab.CRASHES -> InspectorPage(query.tab, rows = source.crashes.list().take(limit).map {
                InspectorRow(it.id, it.exception.type.substringAfterLast('.'), it.timestamp, "${it.node}, ${it.where}", if (it.fatal) Tone.BAD else Tone.WARNING, it.traceId,
                    listOf(Fact("Message", it.exception.message ?: "none"), Fact("Ended the app", if (it.fatal) "yes" else "no"), Fact("Stack", it.exception.stack.take(20).joinToString("\n")), Fact("Just before", it.breadcrumbs.takeLast(10).joinToString("\n").ifEmpty { "nothing noted" })), GlyphJson.encodeToString(it))
            })
        }
        return page
    }

    private fun events(query: InspectorQuery, limit: Int, wanted: (AnalyticsEvent) -> Boolean): List<InspectorRow> =
        queries.events(EventFilter(null, setOfNotNull(query.type), query.source, query.project, query.sessionId, query.minimumLevel >= Severity.ERROR, query.text), 20_000).asSequence().filter(wanted).take(limit).map { event ->
            InspectorRow(event.id, event.type.name, event.timestamp, listOfNotNull(event.node, event.source, event.project, event.properties["patternId"], event.properties["reason"], event.properties["tool"], event.errorCode?.name).joinToString(" · "),
                if (event.type.failure) Tone.BAD else Tone.NORMAL, event.traceId,
                listOfNotNull(event.durationMs?.let { Fact("Took", ms(it.toDouble())) }, event.sessionId?.let { Fact("Session", it) }, event.errorCode?.let { Fact("What to try", it.hint) }) + event.properties.filterKeys { it != "channelUse" }.map { Fact(it.key, it.value) }, GlyphJson.encodeToString(event))
        }.toList()

    private suspend fun hardware(query: InspectorQuery, limit: Int): InspectorPage {
        val state = more.phone()?.second
        val full = DeviceProfile.byId(state?.device.orEmpty())?.fullLevel ?: 4000
        return InspectorPage(
            query.tab,
            if (state == null) listOf(Fact("Phone", "Not connected", Tone.WARNING)) else listOf(
                Fact("Output", state.output), Fact("Device", state.device), Fact("Session", if (state.sessionOpen) "Open" else "Closed"), Fact("Last frame", state.lastSubmitAt?.toString() ?: "None yet"),
                Fact("Last SDK answer", state.lastError?.name ?: "No error", if (state.lastError == null) Tone.GOOD else Tone.BAD), Fact("Failed frames", "${state.failedFrames}", if (state.failedFrames == 0L) Tone.NORMAL else Tone.WARNING), Fact("Reconnections", "${state.reopenAttempts}"),
                Fact("Good to know", "Nothing's SDK hides most errors, so no error isn't proof of light."),
            ) + metricFacts(Metric.HARDWARE_FRAME_SUBMIT, Metric.HARDWARE_SESSION_OPEN, Metric.HARDWARE_ACTIVE),
            events(query, limit) { it.type.category == EventCategory.GLYPH }, state?.lastLevels?.map { (it.toFloat() / full).coerceIn(0f, 1f) },
        )
    }

    private suspend fun scheduler(query: InspectorQuery, limit: Int): InspectorPage {
        val state = more.phone()?.first ?: return InspectorPage(query.tab, listOf(Fact("Phone", "Not connected", Tone.WARNING)))
        val owners = state.channelOwners.entries.groupBy({ it.value }, { it.key })
        val names = (listOfNotNull(state.playing) + state.queue).associate { it.requestId to it.patternId }
        return InspectorPage(
            query.tab,
            listOf(Fact("Playing", state.playing?.let { "${it.patternId}, ${it.priority}, from ${it.origin.name.lowercase()}" } ?: "Nothing"), Fact("Waiting", state.queue.joinToString("\n") { "${it.patternId}, ${it.priority}" }.ifEmpty { "Nothing" }),
                Fact("Lights held by", owners.entries.joinToString("\n") { (id, channels) -> "${names[id] ?: id}: ${channels.size} lights" }.ifEmpty { "Nobody" }), Fact("Quiet hours", if (state.quietNow) "On now" else "Not now", if (state.quietNow) Tone.WARNING else Tone.NORMAL)) +
                more.rules().filter { it.cooldownMs > 0 }.map { Fact("Pause for “${it.name}”", "${it.cooldownMs / 1000} s") },
            state.recent.filter { query.text == null || it.patternId.contains(query.text, true) }.take(limit).mapIndexed { i, it ->
                InspectorRow("${it.requestId}-${it.action}-$i", "${it.patternId}: ${it.action.name.lowercase()}", it.at, it.reason, if (it.action.name == "SUPPRESSED") Tone.WARNING else Tone.NORMAL, it.traceId, json = GlyphJson.encodeToString(it))
            },
        )
    }

    private fun decision(it: RuleDecision): InspectorRow {
        val relevant = it.evaluations.filter { rule -> rule.outcome != RuleOutcome.NOT_APPLICABLE }
        val outcome = if (it.duplicate) "Duplicate, ignored" else it.winner?.let { rule -> "Plays ${rule.patternId}" } ?: relevant.firstOrNull()?.outcome?.name ?: "No rule is about this"
        return InspectorRow(
            it.activity.id, "${it.activity.type} from ${it.activity.source}", it.activity.at, outcome, if (it.winner != null) Tone.GOOD else if (relevant.isEmpty()) Tone.MUTED else Tone.WARNING, it.traceId,
            relevant.flatMap { rule -> listOf(Fact(rule.ruleName, rule.outcome.name)) + rule.conditions.map { condition -> Fact(condition.condition, (if (condition.passed) "PASS" else "FAIL") + if (!condition.passed && condition.actual != null) ", it was ${condition.actual}" else "", if (condition.passed) Tone.GOOD else Tone.BAD) } },
        )
    }

    /** "Event received" says little in a list, so the event itself is added. */
    private fun traceTitle(id: String, name: String): String {
        val root = queries.trace(id).firstOrNull() ?: return name
        return root.attributes["event"]?.let { "$it from ${root.attributes["source"]}" } ?: root.attributes["tool"]?.let { "$name: $it" } ?: root.attributes["patternId"]?.let { "$name: $it" } ?: name
    }

    private val today get() = TimeWindow.of(TimeRange.TODAY)
    private fun metricFacts(vararg metrics: Metric) = metrics.mapNotNull { metric ->
        val total = Aggregate().also { all -> source.aggregates.byLabel(metric.name, today).values.forEach(all::merge) }
        if (total.count == 0L) null else Fact("${title(metric)} today", describe(metric, total))
    }

    private fun metricRow(metric: Metric): InspectorRow? {
        val labels = source.aggregates.byLabel(metric.name, today).ifEmpty { return null }
        val total = Aggregate().also { all -> labels.values.forEach(all::merge) }
        return InspectorRow(metric.name, title(metric), subtitle = describe(metric, total), facts = listOfNotNull(metric.note.ifEmpty { null }?.let { Fact("Note", it) }) + labels.filterKeys { it.isNotEmpty() }.map { Fact(it.key, describe(metric, it.value)) })
    }

    private fun title(metric: Metric) = metric.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
    private fun describe(metric: Metric, value: Aggregate): String {
        val unit = if (metric.unit == "1") "" else " ${metric.unit}"
        return when (metric.kind) {
            MetricKind.COUNTER -> "${value.sum.toLong()}$unit"
            MetricKind.GAUGE -> "${number(value.last)}$unit, at most ${number(value.max)}"
            MetricKind.HISTOGRAM -> "typically ${number(value.percentile(0.5))}$unit, 95% within ${number(value.percentile(0.95))}, ${value.count} times"
        }
    }

    private fun number(value: Double) = if (value >= 100) "%.0f".format(Locale.ROOT, value) else "%.1f".format(Locale.ROOT, value)
    private fun ms(value: Double) = if (value >= 1000) "%.1f s".format(Locale.ROOT, value / 1000) else "%.1f ms".format(Locale.ROOT, value)
    private fun tone(status: SpanStatus) = when (status) { SpanStatus.OK -> Tone.GOOD; SpanStatus.ERROR -> Tone.BAD; SpanStatus.SUPPRESSED -> Tone.WARNING; SpanStatus.CANCELLED -> Tone.MUTED }
}

/** Where the Analytics and Inspector screens get their content. Null means it couldn't be reached. */
interface InsightSource {
    suspend fun dashboard(range: TimeRange): Dashboard?
    suspend fun page(query: InspectorQuery): InspectorPage?
    suspend fun trace(id: String): List<SpanRecord>?
}

class LocalInsights(private val builder: DashboardBuilder, private val inspector: Inspector) : InsightSource {
    override suspend fun dashboard(range: TimeRange) = builder.build(range)
    override suspend fun page(query: InspectorQuery) = inspector.page(query)
    override suspend fun trace(id: String) = inspector.trace(id)
}
