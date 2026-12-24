package com.glyphkit.engine.rules

import com.glyphkit.engine.playback.Priority
import com.glyphkit.engine.playback.QuietHours
import com.glyphkit.glyphscript.RuntimeInput
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Ids
import com.glyphkit.observability.api.Timestamp
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.Serializable

/** Something that happened in a tool, in the one form every integration is turned into. */
@Serializable
data class Activity(
    val id: String = Ids.shortId(),
    val type: EventType,
    /** The integration, such as `claude-code`, `codex` or `gradle`. */
    val source: String,
    /** A name the user chose or a hash, never a path. */
    val project: String? = null,
    val sessionId: String? = null,
    /** One build, or one subagent. */
    val taskId: String? = null,
    val at: Timestamp = Instant.now(),
    val durationMs: Long? = null,
    val inputs: Map<RuntimeInput, Double> = emptyMap(),
    /** Only keys that [EventType.properties] lists are kept. */
    val properties: Map<String, String> = emptyMap(),
) {
    /** Ties the start of something to its end. */
    val subject: String get() = "$source/${sessionId ?: taskId ?: project ?: "-"}"
}

/** "When this happens, play that." An empty condition matches everything. */
@Serializable
data class Rule(
    val id: String,
    val name: String,
    val events: Set<EventType>,
    val patternId: String,
    val enabled: Boolean = true,
    val source: String? = null,
    val project: String? = null,
    val minDurationMs: Long? = null,
    val maxDurationMs: Long? = null,
    /** Shortest time between two plays of this rule for the same project. */
    val cooldownMs: Long = 0,
    val priority: Priority = Priority.NORMAL,
    /** Ends a repeating pattern when one of these happens to the same session or task. */
    val until: Set<EventType> = emptySet(),
    val author: String = "user",
) {
    internal val specificity get() = listOfNotNull(source, project, minDurationMs, maxDurationMs).size
    fun key(activity: Activity) = "$id:${activity.subject}"

    val settings: RuleSettings get() = RuleSettings(enabled, patternId, source, project, minDurationMs, maxDurationMs, cooldownMs)
    fun with(settings: RuleSettings) = copy(
        enabled = settings.enabled, patternId = settings.patternId, source = settings.source, project = settings.project,
        minDurationMs = settings.minDurationMs, maxDurationMs = settings.maxDurationMs, cooldownMs = settings.cooldownMs,
    )
}

/** The part of a rule a person can change. What it is about stays. */
@Serializable
data class RuleSettings(
    val enabled: Boolean, val patternId: String, val source: String? = null, val project: String? = null,
    val minDurationMs: Long? = null, val maxDurationMs: Long? = null, val cooldownMs: Long = 0,
)

@Serializable
enum class RuleOutcome {
    MATCHED,
    /** It is about something else. */
    NOT_APPLICABLE,
    SUPPRESSED_DISABLED, SUPPRESSED_DURATION_THRESHOLD, SUPPRESSED_QUIET_HOURS, SUPPRESSED_COOLDOWN,
    /** It matched too, but another rule was a better fit. */
    OUTRANKED,
}

@Serializable
data class ConditionResult(val condition: String, val passed: Boolean, val actual: String? = null) {
    override fun toString() = "$condition: ${if (passed) "PASS" else "FAIL"}"
}

@Serializable
data class RuleEvaluation(val ruleId: String, val ruleName: String, val conditions: List<ConditionResult>, val outcome: RuleOutcome, val outrankedBy: String? = null)

@Serializable
data class RuleDecision(
    val activity: Activity,
    val duplicate: Boolean,
    val evaluations: List<RuleEvaluation>,
    val winner: Rule? = null,
    val traceId: String? = null,
)

/** Works out which rule answers an activity, and keeps the reasons. Safe to call from any thread. */
class RuleEngine(
    private val rules: () -> List<Rule>,
    private val quietHours: () -> QuietHours = { QuietHours() },
    private val zone: () -> ZoneId = ZoneId::systemDefault,
) {
    private val lastPlayed = HashMap<Pair<String, String?>, Instant>()
    private val seen = object : LinkedHashMap<String, Unit>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Unit>) = size > 1_000
    }

    @Synchronized
    fun evaluate(activity: Activity, traceId: String? = null, now: Instant = Instant.now()): RuleDecision {
        if (seen.put(activity.id, Unit) != null) return RuleDecision(activity, true, emptyList(), traceId = traceId)
        val evaluated = rules().map { it to evaluate(it, activity, now) }
        val matched = evaluated.filter { it.second.outcome == RuleOutcome.MATCHED }.map { it.first }
        val winner = matched.maxWithOrNull(compareBy<Rule> { it.priority }.thenBy { it.specificity })
        if (winner != null) lastPlayed[winner.id to activity.project] = now
        return RuleDecision(
            activity, false,
            evaluated.map { (rule, result) -> if (rule in matched && rule !== winner) result.copy(outcome = RuleOutcome.OUTRANKED, outrankedBy = winner?.id) else result },
            winner, traceId,
        )
    }

    private fun evaluate(rule: Rule, activity: Activity, now: Instant): RuleEvaluation {
        val conditions = mutableListOf<ConditionResult>()
        var outcome = RuleOutcome.MATCHED
        // The first failure names the outcome; the rest are still checked so all reasons are visible.
        fun check(condition: String, passed: Boolean, actual: Any?, otherwise: RuleOutcome) {
            conditions += ConditionResult(condition, passed, actual?.toString())
            if (!passed && outcome == RuleOutcome.MATCHED) outcome = otherwise
        }
        check("Event is ${rule.events.joinToString(" or ")}", activity.type in rule.events, activity.type, RuleOutcome.NOT_APPLICABLE)
        rule.source?.let { check("Source equals $it", it.equals(activity.source, true), activity.source, RuleOutcome.NOT_APPLICABLE) }
        rule.project?.let { check("Project equals $it", it == activity.project, activity.project, RuleOutcome.NOT_APPLICABLE) }
        check("Rule is switched on", rule.enabled, rule.enabled, RuleOutcome.SUPPRESSED_DISABLED)
        // An unknown duration fails: a rule about long builds shouldn't fire on a guess.
        rule.minDurationMs?.let { check("Duration is at least ${seconds(it)}", (activity.durationMs ?: -1) >= it, activity.durationMs?.let(::seconds) ?: "unknown", RuleOutcome.SUPPRESSED_DURATION_THRESHOLD) }
        rule.maxDurationMs?.let { check("Duration is at most ${seconds(it)}", activity.durationMs != null && activity.durationMs <= it, activity.durationMs?.let(::seconds) ?: "unknown", RuleOutcome.SUPPRESSED_DURATION_THRESHOLD) }
        val time = now.atZone(zone()).toLocalTime()
        check("Quiet hours inactive", !quietHours().covers(time), time.withNano(0), RuleOutcome.SUPPRESSED_QUIET_HOURS)
        if (rule.cooldownMs > 0) {
            val since = lastPlayed[rule.id to activity.project]?.let { now.toEpochMilli() - it.toEpochMilli() }
            check("At least ${seconds(rule.cooldownMs)} since it last played", since == null || since >= rule.cooldownMs, since?.let(::seconds) ?: "never", RuleOutcome.SUPPRESSED_COOLDOWN)
        }
        return RuleEvaluation(rule.id, rule.name, conditions, outcome)
    }

    private fun seconds(ms: Long) = if (ms % 1000 == 0L) "${ms / 1000} s" else "%.1f s".format(java.util.Locale.ROOT, ms / 1000.0)
}

/** What marks the end of something that lasts. Empty for events that are over at once. */
fun endsOf(type: EventType): Set<EventType> = when (type) {
    EventType.AGENT_TURN_STARTED -> setOf(EventType.AGENT_TURN_COMPLETED, EventType.AGENT_TURN_FAILED, EventType.AGENT_TURN_INTERRUPTED, EventType.AGENT_SESSION_COMPLETED)
    EventType.BUILD_STARTED -> setOf(EventType.BUILD_SUCCEEDED, EventType.BUILD_FAILED, EventType.BUILD_CANCELLED)
    else -> emptySet()
}

/** Whether tools say how long it took. A shortest length on any other event would silence the rule. */
fun reportsDuration(type: EventType): Boolean = type in setOf(EventType.AGENT_TURN_COMPLETED, EventType.AGENT_SESSION_COMPLETED, EventType.BUILD_SUCCEEDED, EventType.BUILD_FAILED, EventType.BUILD_CANCELLED)

/** What a new installation starts with. */
object DefaultRules {
    val all: List<Rule> = listOf(
        Rule("agent-working", "Agent is working", setOf(EventType.AGENT_TURN_STARTED), "agent-activity", priority = Priority.LOW,
            until = endsOf(EventType.AGENT_TURN_STARTED), author = "glyphkit"),
        Rule("agent-needs-you", "Agent needs you", setOf(EventType.AGENT_APPROVAL_REQUESTED, EventType.AGENT_INPUT_REQUIRED), "needs-you",
            priority = Priority.HIGH, cooldownMs = 5_000, author = "glyphkit"),
        Rule("agent-done", "Agent finished", setOf(EventType.AGENT_TURN_COMPLETED), "all-done", minDurationMs = 10_000, author = "glyphkit"),
        Rule("agent-failed", "Agent stopped with an error", setOf(EventType.AGENT_TURN_FAILED), "build-failed", author = "glyphkit"),
        Rule("build-success", "Build succeeded", setOf(EventType.BUILD_SUCCEEDED), "build-success", minDurationMs = 10_000, author = "glyphkit"),
        Rule("build-failed", "Build or tests failed", setOf(EventType.BUILD_FAILED, EventType.TEST_FAILED), "build-failed",
            priority = Priority.HIGH, cooldownMs = 5_000, author = "glyphkit"),
    )
}
