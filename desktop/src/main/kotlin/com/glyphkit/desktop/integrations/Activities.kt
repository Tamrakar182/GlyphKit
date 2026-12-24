package com.glyphkit.desktop.integrations

import com.glyphkit.engine.insights.LiveSession
import com.glyphkit.engine.insights.SessionState
import com.glyphkit.engine.rules.Activity
import com.glyphkit.engine.rules.Automation
import com.glyphkit.engine.rules.RuleDecision
import com.glyphkit.observability.Observability
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Metric
import java.time.Duration
import java.time.Instant

/** Every activity passes through here on its way to the rules, so sessions and measurements see each one once. */
class Activities(private val observability: Observability, private val automation: Automation) {
    private val sessions = LinkedHashMap<String, LiveSession>()

    suspend fun handle(activity: Activity): RuleDecision {
        val decision = automation.handle(activity)
        if (!decision.duplicate) { measure(activity); follow(activity) }
        return decision
    }

    /** Working ones first. A session that went quiet without saying goodbye is dropped after a while. */
    @Synchronized
    fun sessions(now: Instant = Instant.now()): List<LiveSession> {
        sessions.values.removeIf { Duration.between(it.lastEventAt, now) > FORGET_AFTER }
        return sessions.values.sortedWith(compareBy<LiveSession> { listOf(SessionState.WAITING, SessionState.WORKING, SessionState.IDLE).indexOf(it.state) }.thenByDescending { it.lastEventAt })
    }

    private fun measure(activity: Activity) = with(observability.metrics) {
        val seconds = activity.durationMs?.let { it / 1000.0 }
        val source = activity.source
        when (activity.type) {
            EventType.AGENT_SESSION_COMPLETED -> seconds?.let { record(Metric.AGENT_SESSION, it, source) }
            EventType.AGENT_TURN_COMPLETED -> { count(Metric.AGENT_TURNS_COMPLETED, label = source); seconds?.let { record(Metric.AGENT_TURN, it, source) } }
            EventType.AGENT_TURN_INTERRUPTED -> count(Metric.AGENT_TURNS_INTERRUPTED, label = source)
            EventType.AGENT_APPROVAL_REQUESTED -> count(Metric.AGENT_APPROVALS, label = source)
            EventType.BUILD_SUCCEEDED, EventType.BUILD_FAILED, EventType.BUILD_CANCELLED -> {
                count(Metric.BUILD_COUNT, label = activity.type.name.removePrefix("BUILD_"))
                if (activity.type != EventType.BUILD_CANCELLED) seconds?.let { record(Metric.BUILD_DURATION, it, activity.project.orEmpty()) }
            }
            EventType.TEST_FAILED -> activity.properties["failed"]?.toLongOrNull()?.let { count(Metric.BUILD_TEST_FAILURES, it, activity.project.orEmpty()) }
            else -> Unit
        }
    }

    @Synchronized
    private fun follow(activity: Activity) {
        val id = activity.sessionId ?: return
        val key = "${activity.source}/$id"
        if (activity.type == EventType.AGENT_SESSION_COMPLETED) { sessions -= key; return }
        val state = when (activity.type) {
            EventType.AGENT_TURN_STARTED -> SessionState.WORKING
            EventType.AGENT_APPROVAL_REQUESTED, EventType.AGENT_INPUT_REQUIRED -> SessionState.WAITING
            EventType.AGENT_SESSION_STARTED, EventType.AGENT_TURN_COMPLETED, EventType.AGENT_TURN_FAILED, EventType.AGENT_TURN_INTERRUPTED -> SessionState.IDLE
            EventType.AGENT_SUBAGENT_STARTED, EventType.AGENT_SUBAGENT_COMPLETED -> null
            else -> return
        }
        val now = activity.at
        val before = sessions[key] ?: LiveSession(id, activity.source, activity.project, startedAt = now, since = now, lastEventAt = now)
        val change = when (activity.type) { EventType.AGENT_SUBAGENT_STARTED -> 1; EventType.AGENT_SUBAGENT_COMPLETED -> -1; else -> 0 }
        sessions[key] = before.copy(
            project = activity.project ?: before.project, state = state ?: before.state, since = if (state == null || state == before.state) before.since else now,
            lastEventAt = now, subagents = (before.subagents + change).coerceAtLeast(0), turns = before.turns + if (activity.type == EventType.AGENT_TURN_STARTED) 1 else 0,
        )
        observability.metrics.gauge(Metric.AGENT_SUBAGENTS, sessions.values.sumOf { it.subagents }.toDouble())
    }

    /** The person answered, so the agent goes on. [waitedMs] is how long it had to wait. */
    @Synchronized
    fun resumed(source: String, sessionId: String, waitedMs: Long) {
        observability.metrics.record(Metric.AGENT_WAITING, waitedMs / 1000.0, source)
        val now = Instant.now()
        sessions.computeIfPresent("$source/$sessionId") { _, it -> it.copy(state = SessionState.WORKING, since = now, lastEventAt = now) }
    }

    private companion object { val FORGET_AFTER: Duration = Duration.ofHours(12) }
}
