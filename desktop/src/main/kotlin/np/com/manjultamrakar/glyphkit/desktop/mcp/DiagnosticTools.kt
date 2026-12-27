package np.com.manjultamrakar.glyphkit.desktop.mcp

import java.time.Instant
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable
import np.com.manjultamrakar.glyphkit.desktop.Library
import np.com.manjultamrakar.glyphkit.desktop.Phones
import np.com.manjultamrakar.glyphkit.desktop.Player
import np.com.manjultamrakar.glyphkit.desktop.Refusal
import np.com.manjultamrakar.glyphkit.desktop.VERSION
import np.com.manjultamrakar.glyphkit.engine.playback.HardwareState
import np.com.manjultamrakar.glyphkit.engine.protocol.LinkRecord
import np.com.manjultamrakar.glyphkit.engine.protocol.Message
import np.com.manjultamrakar.glyphkit.engine.protocol.PROTOCOL_VERSION
import np.com.manjultamrakar.glyphkit.engine.rules.RuleDecision
import np.com.manjultamrakar.glyphkit.engine.rules.RuleOutcome
import np.com.manjultamrakar.glyphkit.glyphscript.BuiltInPatterns
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScripts
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsEvent
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventCategory
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.Metric
import np.com.manjultamrakar.glyphkit.observability.api.MetricKind
import np.com.manjultamrakar.glyphkit.observability.api.Severity
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.SpanStatus
import np.com.manjultamrakar.glyphkit.observability.api.TimeRange
import np.com.manjultamrakar.glyphkit.observability.api.TimeWindow
import np.com.manjultamrakar.glyphkit.observability.api.Timestamp
import np.com.manjultamrakar.glyphkit.observability.inspector.EventFilter
import np.com.manjultamrakar.glyphkit.observability.inspector.LogFilter
import np.com.manjultamrakar.glyphkit.observability.inspector.Queries
import np.com.manjultamrakar.glyphkit.observability.metrics.Aggregate

@Serializable class RangeArguments(val timeRange: TimeRange = TimeRange.LAST_HOUR)
@Serializable class MetricArguments(@About("Leave empty for all that have values") val metrics: Set<Metric> = emptySet(), val timeRange: TimeRange = TimeRange.LAST_HOUR)
@Serializable class LogArguments(
    val timeRange: TimeRange = TimeRange.LAST_HOUR, val minimumLevel: Severity = Severity.INFO, val module: String? = null, val event: String? = null,
    val traceId: String? = null, val text: String? = null, @About("1 to 200") val limit: Int = 50,
)
@Serializable class ErrorArguments(val timeRange: TimeRange = TimeRange.TODAY, @About("1 to 100") val limit: Int = 20)
@Serializable class TraceArguments(val traceId: String)
@Serializable class FindArguments(
    @About("claude-code, codex, gradle …") val source: String? = null, val eventType: EventType? = null, val project: String? = null, val sessionId: String? = null,
    val timeRange: TimeRange = TimeRange.LAST_15_MINUTES, val includeTrace: Boolean = false, @About("1 to 100") val limit: Int = 10,
)
@Serializable class RuleArguments(@About("One event's trace. Leave out for the latest events") val traceId: String? = null, @About("1 to 20") val limit: Int = 5)

@Serializable data class Total(val count: Long, val sum: Double, val average: Double, val last: Double, val p50: Double? = null, val p95: Double? = null, val highest: Double)
@Serializable data class MetricReport(val unit: String, val note: String? = null, val byLabel: Map<String, Total>)
@Serializable data class PatternUse(val plays: Long, val hardwareActiveMs: Long)
@Serializable data class AnalyticsReport(val timeRange: TimeRange, val events: Map<EventType, Long>, val bySource: Map<String, Long>, val failuresBySource: Map<String, Long>, val patterns: Map<String, PatternUse>)
@Serializable data class ConnectionHealth(val connected: Boolean, val model: String? = null, val since: Timestamp? = null, val pairedPhones: Int, val roundTripMs: Total? = null, val dropped: Long, val duplicates: Long, val events: List<AnalyticsEvent>, val recentMessages: List<LinkRecord>)
@Serializable data class CrashSummary(val id: String, val at: Timestamp, val device: String, val fatal: Boolean, val where: String, val type: String, val message: String?, val top: List<String>)
@Serializable data class FoundEvents(val events: List<AnalyticsEvent>, val trace: List<SpanRecord>? = null)
@Serializable data class Health(val version: String, val protocolVersion: Int, val runningSince: Timestamp, val phoneConnected: Boolean, val hardware: HardwareState? = null, val errorsLastHour: Int, val crashesLastWeek: Int, val problems: List<String>)
@Serializable data class SelfCheck(val name: String, val passed: Boolean, val detail: String)

@Serializable
data class Diagnosis(
    val eventFound: Boolean,
    val event: AnalyticsEvent? = null,
    val duplicate: Boolean? = null,
    val ruleMatched: Boolean? = null,
    val transportDelivered: Boolean? = null,
    val animationScheduled: Boolean? = null,
    val framesSubmitted: Boolean? = null,
    val outcome: String,
    val reason: String? = null,
    val hint: String? = null,
    val evidence: List<String> = emptyList(),
    val missing: List<String> = emptyList(),
    val traceId: String? = null,
    val trace: List<SpanRecord>? = null,
)

class DiagnosticTools(
    private val observability: LocalObservability, private val phones: Phones, private val player: Player, private val library: Library,
    private val pairedPhones: () -> Int, private val decisions: () -> List<RuleDecision>, private val startedAt: Instant,
) {
    private val queries = Queries(observability)

    val tools: List<Tool<*>> = listOf(
        tool<NoArguments>("glyph_get_health", Permission.DIAGNOSTICS, "Start here: is everything running, and what looks wrong?") { reply(health()) },
        tool<MetricArguments>("glyph_get_metrics", Permission.DIAGNOSTICS, "Counts, averages and percentiles. Percentiles are within about 10%.") { arguments ->
            reply(metrics(arguments.metrics.ifEmpty { Metric.entries.toSet() }, arguments.timeRange))
        },
        tool<RangeArguments>("glyph_get_analytics", Permission.DIAGNOSTICS, "How often each event happened, which tool caused the most failures, and which patterns kept the lights on longest.") { reply(analytics(it.timeRange)) },
        tool<ErrorArguments>("glyph_get_recent_errors", Permission.DIAGNOSTICS, "Failed events and logged errors, newest first, each with its trace.") { arguments ->
            val window = TimeWindow.of(arguments.timeRange)
            val limit = arguments.limit.coerceIn(1, 100)
            reply(mapOf("events" to reply(queries.events(EventFilter(window, failuresOnly = true), limit)).json, "logs" to reply(queries.logs(LogFilter(window, Severity.ERROR), limit)).json))
        },
        tool<LogArguments>("glyph_get_logs", Permission.DIAGNOSTICS, "Search the redacted logs of the computer and the phone.") {
            reply(queries.logs(LogFilter(TimeWindow.of(it.timeRange), it.minimumLevel, it.module, null, it.event, it.traceId, null, it.text), it.limit.coerceIn(1, 200)))
        },
        tool<TraceArguments>("glyph_get_trace", Permission.DIAGNOSTICS, "Every step of one action. Durations are reliable; start times of the phone and the computer come from different clocks, so don't subtract them.") {
            reply(queries.trace(it.traceId).take(200).ifEmpty { throw Refusal(ErrorCode.MCP_INVALID_ARGUMENTS, "There is no trace ${it.traceId}") })
        },
        tool<FindArguments>("glyph_find_event", Permission.DIAGNOSTICS, "Find events by tool, type, project or session.") { arguments ->
            val events = find(arguments).take(arguments.limit.coerceIn(1, 100))
            reply(FoundEvents(events, if (arguments.includeTrace) events.firstOrNull()?.traceId?.let { queries.trace(it).take(200) } else null))
        },
        tool<RangeArguments>("glyph_get_connection_health", Permission.DIAGNOSTICS, "The link to the phone: state, delays, losses and its latest messages, without their content.") { reply(connection(it.timeRange)) },
        tool<NoArguments>("glyph_get_hardware_health", Permission.DIAGNOSTICS, "What the phone says about its lights. Nothing's SDK hides most errors, so no error isn't proof of light.") { reply(phone().second) },
        tool<NoArguments>("glyph_get_scheduler_state", Permission.DIAGNOSTICS, "What is playing, what waits, and the latest decisions with their reasons.") { reply(phone().first) },
        tool<RuleArguments>("glyph_get_rule_evaluation", Permission.DIAGNOSTICS, "Why each rule did or didn't answer an event, condition by condition. Kept since the desktop agent started.") { arguments ->
            reply(decisions().filter { arguments.traceId == null || it.traceId == arguments.traceId }.take(arguments.limit.coerceIn(1, 20)))
        },
        tool<RangeArguments>("glyph_get_animation_metrics", Permission.DIAGNOSTICS, "Playback numbers: frames, skipped frames, evaluation time, suppressions. Look here when an animation stutters.") { arguments ->
            reply(metrics(Metric.entries.filter { it.name.startsWith("ANIMATION") || it.name.startsWith("HARDWARE") }.toSet(), arguments.timeRange))
        },
        tool<RangeArguments>("glyph_get_mcp_metrics", Permission.DIAGNOSTICS, "Calls, failures and delays per tool.") { arguments -> reply(metrics(Metric.entries.filter { it.name.startsWith("MCP") }.toSet(), arguments.timeRange)) },
        tool<ErrorArguments>("glyph_get_crash_summary", Permission.DIAGNOSTICS, "Crashes and failures that were survived.") { arguments ->
            val window = TimeWindow.of(arguments.timeRange)
            reply(observability.crashes.list().filter { it.timestamp in window }.take(arguments.limit.coerceIn(1, 100)).map { CrashSummary(it.id, it.timestamp, it.node, it.fatal, it.where, it.exception.type, it.exception.message, it.exception.stack.take(5)) })
        },
        tool<FindArguments>("glyph_diagnose_event", Permission.DIAGNOSTICS, "Follows the latest matching event through rules, delivery, scheduling and the lights, and says where it stopped. Only states what the records show.") { reply(diagnose(it)) },
        tool<NoArguments>("glyph_run_self_test", Permission.DIAGNOSTICS, "Checks storage, patterns, the link and the phone, without using the lights.") { reply(selfTest()) },
    )

    private suspend fun phone() = phones.phoneState() ?: throw Refusal(ErrorCode.TRANSPORT_NO_DEVICE, ErrorCode.TRANSPORT_NO_DEVICE.hint)

    private fun find(arguments: FindArguments): List<AnalyticsEvent> {
        val activity = setOf(EventCategory.AGENT, EventCategory.BUILD)
        return queries.events(EventFilter(TimeWindow.of(arguments.timeRange), setOfNotNull(arguments.eventType), arguments.source, arguments.project, arguments.sessionId), 5_000)
            .filter { arguments.eventType != null || it.type.category in activity }
    }

    private fun Aggregate.total(kind: MetricKind) = Total(count, round(sum), round(average), round(last), if (kind == MetricKind.HISTOGRAM) round(percentile(0.5)) else null, if (kind == MetricKind.HISTOGRAM) round(percentile(0.95)) else null, round(max))
    private fun round(value: Double) = (value * 1000).roundToLong() / 1000.0

    private fun metrics(which: Set<Metric>, range: TimeRange): Map<Metric, MetricReport> {
        val window = TimeWindow.of(range)
        return which.associateWith { metric -> MetricReport(metric.unit, metric.note.ifEmpty { null }, observability.aggregates.byLabel(metric.name, window).mapValues { it.value.total(metric.kind) }) }.filterValues { it.byLabel.isNotEmpty() }
    }

    private fun analytics(range: TimeRange): AnalyticsReport {
        val window = TimeWindow.of(range)
        val bySource = HashMap<String, Long>()
        val failures = HashMap<String, Long>()
        val events = LinkedHashMap<EventType, Long>()
        for (type in EventType.entries) for ((source, total) in observability.aggregates.byLabel("EVENT:$type", window)) {
            events.merge(type, total.count, Long::plus)
            if (source.isEmpty()) continue
            bySource.merge(source, total.count, Long::plus)
            if (type.failure) failures.merge(source, total.count, Long::plus)
        }
        val started = observability.aggregates.byLabel("PATTERN:${EventType.PATTERN_PLAYBACK_STARTED}", window)
        val ended = listOf(EventType.PATTERN_PLAYBACK_COMPLETED, EventType.PATTERN_PLAYBACK_CANCELLED).map { observability.aggregates.byLabel("PATTERN:$it", window) }
        val patterns = started.mapValues { (id, total) -> PatternUse(total.count, ended.sumOf { it[id]?.sum ?: 0.0 }.toLong()) }
        return AnalyticsReport(range, events, bySource, failures, patterns.entries.sortedByDescending { it.value.hardwareActiveMs }.take(30).associate { it.toPair() })
    }

    private fun connection(range: TimeRange): ConnectionHealth {
        val window = TimeWindow.of(range)
        val now = phones.connection
        fun count(metric: Metric) = observability.aggregates.total(metric.name, window).sum.toLong()
        return ConnectionHealth(
            now != null, now?.hello?.model, now?.since, pairedPhones(),
            observability.aggregates.total(Metric.TRANSPORT_ROUND_TRIP.name, window).takeIf { it.count > 0 }?.total(MetricKind.HISTOGRAM),
            count(Metric.TRANSPORT_DROPPED), count(Metric.TRANSPORT_DUPLICATES),
            queries.events(EventFilter(window), 2_000).filter { it.type.category == EventCategory.CONNECTION }.take(20), phones.traffic.take(20),
        )
    }

    private suspend fun health(): Health {
        val state = phones.phoneState()
        val errors = queries.logs(LogFilter(TimeWindow.of(TimeRange.LAST_HOUR), Severity.ERROR), 1_000).size
        val week = TimeWindow.of(TimeRange.LAST_7_DAYS)
        val crashes = observability.crashes.list().count { it.fatal && it.timestamp in week }
        val problems = buildList {
            if (pairedPhones() == 0) add("No phone is paired") else if (phones.connection == null) add("The phone isn't connected. ${ErrorCode.TRANSPORT_NO_DEVICE.hint}")
            state?.second?.lastError?.let { add("The lights last failed with $it. ${it.hint}") }
            if (state?.first?.quietNow == true) add("Quiet hours are on, so nothing plays by itself")
            if (state == null && phones.connection != null) add("The phone is connected but doesn't answer")
        }
        return Health(VERSION, PROTOCOL_VERSION, startedAt, phones.connection != null, state?.second, errors, crashes, problems)
    }

    private fun diagnose(arguments: FindArguments): Diagnosis {
        val event = find(arguments).firstOrNull() ?: return Diagnosis(
            false, outcome = "NOT_FOUND", reason = "NO_MATCHING_EVENT",
            hint = "Nothing like this reached GlyphKit in this time. Check that the tool is set up to report to it, or search a longer time.",
            missing = listOf("Any sign that the event happened. The tool's own log would show that."),
        )
        val traceId = event.traceId
        val spans = traceId?.let(queries::trace).orEmpty()
        fun step(name: String) = spans.lastOrNull { it.name == name }
        val evidence = mutableListOf("${event.type} from ${event.source ?: "an unnamed tool"} arrived at ${event.timestamp}")
        val missing = mutableListOf<String>()
        val decision = decisions().firstOrNull { it.traceId == traceId && traceId != null }
        val winnerStep = step("Automation rule evaluated")
        val winner = decision?.winner?.id ?: winnerStep?.attributes?.get("winner")
        fun done(outcome: String, reason: String?, hint: String?, delivered: Boolean? = null, scheduled: Boolean? = null, frames: Boolean? = null) = Diagnosis(
            true, event, decision?.duplicate, if (winnerStep == null && decision == null) null else winner != null, delivered, scheduled, frames,
            outcome, reason, hint, evidence, missing, traceId, spans.takeIf { arguments.includeTrace }?.take(200),
        )
        if (spans.isEmpty()) {
            missing += "The trace. It is kept for 7 days, and only while tracing is on."
            return done("UNKNOWN", null, null)
        }
        if (winner == null) {
            val held = decision?.evaluations?.filter { it.outcome != RuleOutcome.NOT_APPLICABLE }.orEmpty()
            for (rule in held) evidence += "Rule \"${rule.ruleName}\": ${rule.conditions.joinToString("; ")}"
            if (decision == null) queries.logs(LogFilter(event = "RULE_EVALUATED", traceId = traceId), 20).forEach { evidence += "${it.message}. ${it.attributes["conditions"].orEmpty()}" }
            val reason = held.firstOrNull()?.outcome?.name ?: winnerStep?.attributes?.entries?.firstOrNull { it.key.startsWith("rule.") }?.value
            return if (reason == null) done("NO_RULE", "NO_RULE_FOR_EVENT", "No rule is about ${event.type}. Assign a pattern to it.", false, false, false)
            else done("SUPPRESSED", reason, "The rule was about this event but held it back. Changing its condition would let it through.", false, false, false)
        }
        evidence += "Rule \"$winner\" matched"
        step("Pattern selected")?.takeIf { it.status == SpanStatus.ERROR }?.let {
            evidence += "The rule's pattern couldn't be used: ${it.errorCode}"
            return done("FAILED", it.errorCode?.name, it.errorCode?.hint, false, false, false)
        }
        val sent = spans.lastOrNull { it.name == "Transport message sent" && it.attributes["messageType"] == "Play" }
        if (step("Device resolved")?.errorCode != null && sent == null) {
            evidence += "No phone was connected at that moment"
            return done("FAILED", ErrorCode.TRANSPORT_NO_DEVICE.name, ErrorCode.TRANSPORT_NO_DEVICE.hint, false, false, false)
        }
        if (sent == null) { missing += "The step that sends the pattern to the phone"; return done("UNKNOWN", null, null) }
        val scheduled = step("Animation scheduled")
        if (sent.errorCode == ErrorCode.TRANSPORT_ACK_TIMEOUT || sent.errorCode == ErrorCode.TRANSPORT_LOST) {
            evidence += "The phone didn't confirm the message (${sent.errorCode}, ${sent.attributes["attempts"] ?: "?"} attempts)"
            if (scheduled == null) missing += "Whether the message arrived anyway. The phone's own trace would show it"
            return done("FAILED", sent.errorCode?.name, sent.errorCode?.hint, if (scheduled == null) null else true, scheduled?.let { it.status == SpanStatus.OK })
        }
        evidence += "The phone confirmed the message after ${sent.attributes["roundTripMs"] ?: "an unknown number of"} ms"
        if (scheduled == null) { missing += "The phone's part of the trace. It is sent within a second while the phone is connected"; return done("UNKNOWN", null, null, true) }
        if (scheduled.status != SpanStatus.OK) {
            val reason = scheduled.attributes["reason"] ?: scheduled.errorCode?.name
            evidence += "The phone's scheduler turned it down: $reason"
            return done(if (scheduled.status == SpanStatus.SUPPRESSED) "SUPPRESSED" else "FAILED", reason, scheduled.errorCode?.hint ?: "The person sets this in the phone app, under Lights.", true, false, false)
        }
        evidence += "The phone's scheduler accepted it, with ${scheduled.attributes["position"] ?: "0"} ahead of it"
        step("Animation dropped")?.let { evidence += "It then waited too long and was dropped"; return done("SUPPRESSED", it.attributes["reason"], "Something else held the lights. See glyph_get_scheduler_state.", true, true, false) }
        val opened = step("Glyph session opened")
        val frame = step("First frame submitted")
        if (frame?.status == SpanStatus.OK) {
            evidence += "The first frame was handed to the lights without an error"
            missing += "Proof that light appeared. Nothing's SDK hides its errors, so only a person can say"
            return done("PLAYED", null, "If the lights stayed dark, run the checks under \"Test the lights\" in the phone app.", true, true, true)
        }
        val failure = frame?.errorCode ?: opened?.errorCode
        if (failure != null) { evidence += "The lights couldn't be used: $failure"; return done("FAILED", failure.name, failure.hint, true, true, false) }
        missing += "Whether it started. It may still be waiting; see glyph_get_scheduler_state"
        return done("UNKNOWN", null, null, true, true)
    }

    private suspend fun selfTest(): List<SelfCheck> {
        val link = phones.connection?.link
        val ping = link?.request(Message.Ping)
        val state = phones.phoneState()
        val broken = (BuiltInPatterns.all + library.all().map { it.script }).filter { !GlyphScripts.compile(it).ok }
        val saved = observability.flush(2_000)
        return listOf(
            SelfCheck("Records reach the disk", saved, if (saved) "Everything queued was written" else "The write queue didn't empty within 2 s"),
            SelfCheck("Patterns compile", broken.isEmpty(), if (broken.isEmpty()) "All of them" else broken.joinToString { it.name }),
            SelfCheck("A phone is paired", pairedPhones() > 0, "${pairedPhones()} paired"),
            SelfCheck("The phone answers", link != null && ping == null, when { link == null -> "Not connected"; ping == null -> "Yes"; else -> "$ping" }),
            SelfCheck("The lights are available", state != null && state.second.output != "simulator" && state.second.lastError == null, state?.second?.let { "Output ${it.output}, last error ${it.lastError ?: "none"}" } ?: "Unknown without a phone"),
        )
    }
}
