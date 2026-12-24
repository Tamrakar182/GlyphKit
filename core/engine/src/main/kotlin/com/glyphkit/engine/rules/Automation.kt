package com.glyphkit.engine.rules

import com.glyphkit.engine.playback.Origin
import com.glyphkit.engine.playback.PlayRequest
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.RuntimeInput
import com.glyphkit.observability.Observability
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventContext
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.SpanStatus
import com.glyphkit.observability.api.TraceContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Gets things to a phone, or in tests straight to an engine. Returns the problem, or null. */
interface Dispatcher {
    suspend fun play(request: PlayRequest): ErrorCode?
    suspend fun finish(key: String, trace: TraceContext?): ErrorCode?
    suspend fun update(key: String, inputs: Map<RuntimeInput, Double>): ErrorCode?
}

/** Takes an activity from arrival to a request for the phone, leaving one trace behind. */
class Automation(
    private val observability: Observability,
    private val engine: RuleEngine,
    private val pattern: (String) -> GlyphScript?,
    private val dispatcher: Dispatcher,
) {
    private val log = observability.logger("rules")
    private val order = Mutex()
    /** Repeating patterns we started: play key to rule and subject. */
    private val running = LinkedHashMap<String, Pair<Rule, String>>()
    private val subagents = HashMap<String, MutableSet<String>>()
    private val decisions = ArrayDeque<RuleDecision>()

    /** Newest first. */
    fun recent(): List<RuleDecision> = synchronized(decisions) { decisions.toList() }

    suspend fun handle(activity: Activity, parent: TraceContext? = null): RuleDecision = order.withLock {
        val root = observability.tracer.start("Event received", parent, mapOf("source" to activity.source, "event" to activity.type))
        val trace = root.context
        val context = EventContext(trace, activity.sessionId, activity.taskId, integration = activity.source, project = activity.project)
        try {
            val span = observability.tracer.start("Automation rule evaluated", trace)
            val decision = engine.evaluate(activity, trace.traceId)
            val winner = decision.winner
            synchronized(decisions) { decisions.addFirst(decision); if (decisions.size > 200) decisions.removeLast() }
            if (decision.duplicate) {
                span.attribute("outcome", "DUPLICATE").end(SpanStatus.SUPPRESSED)
                root.end(SpanStatus.SUPPRESSED)
                return decision
            }
            observability.analytics.track(activity.type, context, activity.durationMs, if (activity.type == EventType.BUILD_FAILED) ErrorCode.BUILD_FAILED else null, activity.properties)
            report(decision, context)
            for (evaluation in decision.evaluations) if (evaluation.outcome != RuleOutcome.NOT_APPLICABLE) span.attribute("rule.${evaluation.ruleId}", evaluation.outcome)
            span.attribute("winner", winner?.id).end(if (winner == null) SpanStatus.SUPPRESSED else SpanStatus.OK)

            var problem = finishRunning(activity, trace)
            val inputs = activity.inputs + trackSubagents(activity)
            for ((key, entry) in running) if (inputs.isNotEmpty() && entry.second == activity.subject) problem = dispatcher.update(key, inputs) ?: problem
            if (winner != null) problem = play(winner, activity, inputs, trace, context) ?: problem
            root.end(if (problem != null) SpanStatus.ERROR else if (winner == null) SpanStatus.SUPPRESSED else SpanStatus.OK, problem)
            decision
        } catch (error: Throwable) {
            root.end(if (error is CancellationException) SpanStatus.CANCELLED else SpanStatus.ERROR, error = error.javaClass.simpleName)
            throw error
        }
    }

    private suspend fun play(rule: Rule, activity: Activity, inputs: Map<RuntimeInput, Double>, trace: TraceContext, context: EventContext): ErrorCode? {
        val span = observability.tracer.start("Pattern selected", trace, mapOf("ruleId" to rule.id, "patternId" to rule.patternId))
        // A rule with an end shows something that lasts, so its pattern goes on until then.
        val script = pattern(rule.patternId)?.let { if (rule.until.isEmpty()) it else it.copy(repeatCount = 0) }
        if (script == null) {
            span.end(SpanStatus.ERROR, ErrorCode.PATTERN_NOT_FOUND)
            log.error("RULE_FAILED", "The rule's pattern doesn't exist", ErrorCode.PATTERN_NOT_FOUND, context = context, attributes = mapOf("ruleId" to rule.id, "patternId" to rule.patternId))
            observability.analytics.track(EventType.RULE_FAILED, context, errorCode = ErrorCode.PATTERN_NOT_FOUND, properties = mapOf("ruleId" to rule.id))
            return ErrorCode.PATTERN_NOT_FOUND
        }
        span.end()
        val key = rule.key(activity)
        val duration = activity.durationMs?.let { it / 1000.0 }
        val known = buildMap {
            if (duration != null) put(if (activity.type.name.startsWith("BUILD")) RuntimeInput.BUILD_DURATION_SECONDS else RuntimeInput.TASK_DURATION_SECONDS, duration)
            putAll(inputs)
        }
        val problem = dispatcher.play(PlayRequest(script = script, priority = rule.priority, origin = Origin.AUTOMATION, key = key, inputs = known, trace = trace))
        if (problem == null) {
            if (rule.until.isNotEmpty()) running[key] = rule to activity.subject
            observability.analytics.track(EventType.RULE_EXECUTED, context, properties = mapOf("ruleId" to rule.id, "patternId" to rule.patternId))
        } else {
            observability.analytics.track(EventType.RULE_FAILED, context, errorCode = problem, properties = mapOf("ruleId" to rule.id))
        }
        return problem
    }

    private suspend fun finishRunning(activity: Activity, trace: TraceContext): ErrorCode? {
        var problem: ErrorCode? = null
        for (key in running.filterValues { (rule, subject) -> subject == activity.subject && activity.type in rule.until }.keys.toList()) {
            running -= key
            problem = dispatcher.finish(key, trace) ?: problem
        }
        return problem
    }

    private fun trackSubagents(activity: Activity): Map<RuntimeInput, Double> {
        val active = subagents.getOrPut(activity.subject) { mutableSetOf() }
        val task = activity.taskId ?: activity.id
        when (activity.type) {
            EventType.AGENT_SUBAGENT_STARTED -> active += task
            EventType.AGENT_SUBAGENT_COMPLETED -> if (!active.remove(task)) active.remove(active.firstOrNull())
            EventType.AGENT_SESSION_COMPLETED -> { subagents -= activity.subject; return emptyMap() }
            else -> { if (active.isEmpty()) subagents -= activity.subject; return emptyMap() }
        }
        return mapOf(RuntimeInput.ACTIVE_SUBAGENTS to active.size.toDouble())
    }

    private fun report(decision: RuleDecision, context: EventContext) {
        for (evaluation in decision.evaluations) {
            val properties = mapOf("ruleId" to evaluation.ruleId, "reason" to evaluation.outcome, "withRuleId" to evaluation.outrankedBy)
            when (evaluation.outcome) {
                RuleOutcome.NOT_APPLICABLE -> continue
                RuleOutcome.MATCHED -> observability.analytics.track(EventType.RULE_MATCHED, context, properties = properties)
                RuleOutcome.OUTRANKED -> observability.analytics.track(EventType.RULE_CONFLICT, context, properties = properties)
                else -> observability.analytics.track(EventType.RULE_SUPPRESSED, context, properties = properties)
            }
            log.info("RULE_EVALUATED", "${evaluation.ruleName}: ${evaluation.outcome}", context, mapOf("ruleId" to evaluation.ruleId, "conditions" to evaluation.conditions.joinToString("; ")))
        }
    }
}
