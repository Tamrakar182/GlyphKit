package com.glyphkit.desktop.integrations

import com.glyphkit.desktop.Refusal
import com.glyphkit.engine.rules.Activity
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.Ids
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Reads what tools send in their own form. Only what is named here is ever looked at: prompts,
 * answers, commands and file contents that come along are dropped with the rest of the message.
 */
class Integrations(private val projects: Projects, private val resumed: (source: String, sessionId: String, waitedMs: Long) -> Unit = { _, _, _ -> }) {
    private class Session(val startedAt: Instant?) {
        var turn: String? = null
        var turnStartedAt: Instant? = null
        var waitingSince: Instant? = null
        var lastRequest: Pair<Int, Instant>? = null
        /** False until a turn is seen to start, because GlyphKit may have been started in the middle of one. */
        var turnSeen = false
        var lastEventAt: Instant = Instant.now()
        val subagents = HashSet<String>()
    }

    private val sessions = HashMap<String, Session>()

    fun translate(source: String, body: String, now: Instant = Instant.now()): List<Activity> {
        if (body.length > MAX_CHARS) throw Refusal(ErrorCode.PROTOCOL_MALFORMED, "The event is too large")
        val json = GlyphJson.parseToJsonElement(body) as? JsonObject ?: throw Refusal(ErrorCode.PROTOCOL_MALFORMED, "Not a JSON object")
        return when (source) {
            // The OpenCode plugin in this repository already uses the names of Claude Code's events.
            "claude-code", "codex", "opencode" -> listOfNotNull(agent(source, json, now))
            "antigravity" -> listOfNotNull(antigravity(json, now))
            "gradle" -> build(json)
            else -> throw Refusal(ErrorCode.PROTOCOL_MALFORMED, "There is no integration called that")
        }
    }

    /** Claude Code and Codex send the same events with the same names. */
    @Synchronized
    private fun agent(source: String, json: JsonObject, now: Instant): Activity? {
        val sessionId = json.text("session_id")?.let(::safe) ?: return null
        val event = json.text("hook_event_name") ?: return null
        sessions.values.removeIf { Duration.between(it.lastEventAt, now) > Duration.ofHours(24) }
        val key = "$source/$sessionId"
        val session = sessions.getOrPut(key) { Session(now.takeIf { event == "SessionStart" }) }
        session.lastEventAt = now
        val turn = json.text("turn_id") ?: json.text("prompt_id")
        fun activity(type: EventType, id: String, task: String? = null, since: Instant? = null, properties: Map<String, String> = emptyMap()) =
            Activity("$key/$id", type, source, json.text("cwd")?.let(projects::alias), sessionId, task, now, since?.let { Duration.between(it, now).toMillis() }, properties = properties)
        fun ended(type: EventType, properties: Map<String, String> = emptyMap()): Activity? {
            // A hook may send an agent back to work, and then its turn ends more than once.
            if (session.turn == null && session.turnSeen) return null
            val id = session.turn ?: turn ?: Ids.shortId()
            val since = session.turnStartedAt
            session.turn = null; session.turnStartedAt = null; session.waitingSince = null; session.turnSeen = true
            return activity(type, "end/$id", since = since, properties = properties)
        }
        return when (event) {
            // Compacting goes on with the same work.
            "SessionStart" -> if (json.text("source") == "compact") null else activity(EventType.AGENT_SESSION_STARTED, "session/${now.epochSecond / 2}")
            "SessionEnd" -> { sessions -= key; activity(EventType.AGENT_SESSION_COMPLETED, "session-end/${now.epochSecond / 2}", since = session.startedAt) }
            "UserPromptSubmit" -> {
                // The same prompt reported twice, by hooks in two places, is one turn.
                if (turn != null && turn == session.turn) return null
                val id = turn ?: Ids.shortId()
                session.turn = id; session.turnStartedAt = now; session.turnSeen = true; session.waitingSince = null
                activity(EventType.AGENT_TURN_STARTED, "start/$id")
            }
            "Stop" -> ended(EventType.AGENT_TURN_COMPLETED)
            "StopFailure" -> ended(EventType.AGENT_TURN_FAILED, mapOf("reason" to (json.text("error")?.takeIf { it.matches(Regex("[a-z_]{1,40}")) } ?: "unknown")))
            "Interrupt" -> ended(EventType.AGENT_TURN_INTERRUPTED)
            "PermissionRequest" -> {
                val request = listOf(json["tool_name"], json["tool_input"]).hashCode()
                val again = session.lastRequest?.let { (before, at) -> before == request && Duration.between(at, now).toMillis() < 2_000 } == true
                session.lastRequest = request to now
                if (again) return null
                session.waitingSince = session.waitingSince ?: now
                activity(if (json.text("tool_name") in QUESTIONS) EventType.AGENT_INPUT_REQUIRED else EventType.AGENT_APPROVAL_REQUESTED, "ask/${Ids.shortId()}")
            }
            "Notification" -> if (json.text("notification_type") !in INPUT_NOTICES) null else activity(EventType.AGENT_INPUT_REQUIRED, "notice/${now.epochSecond / 2}")
            "PostToolUse", "PostToolUseFailure" -> {
                session.waitingSince?.let { since -> resumed(source, sessionId, (Duration.between(since, now).toMillis() - (json.number("duration_ms") ?: 0)).coerceAtLeast(0)) }
                session.waitingSince = null
                null
            }
            "SubagentStart" -> json.text("agent_id")?.let(::safe)?.let { activity(EventType.AGENT_SUBAGENT_STARTED, "agent/$it", it) }
            "SubagentStop" -> json.text("agent_id")?.let(::safe)?.let { activity(EventType.AGENT_SUBAGENT_COMPLETED, "agent-end/$it/${now.epochSecond / 2}", it) }
            else -> null
        }
    }

    /**
     * Antigravity reports every call of the model instead of whole turns, and a subagent as a conversation
     * of its own. It doesn't report that it waits for an approval, only that it asks a question.
     */
    @Synchronized
    private fun antigravity(json: JsonObject, now: Instant): Activity? {
        val id = json.text("conversationId")?.let(::safe) ?: return null
        val root = json.text("rootConversationId")?.let(::safe) ?: id
        val session = sessions["antigravity/$root"]
        val question = (json["toolCall"] as? JsonObject)?.takeIf { it.text("name") == "ask_question" }
        val event = when (json.text("hookEventName")) {
            "SessionStart" -> if (id == root) "SessionStart" else return null
            "PreInvocation" -> when {
                id != root -> if (sessions.getOrPut("antigravity/$root") { Session(null) }.subagents.add(id)) "SubagentStart" else return null
                session?.turn == null || json.number("invocationNum") == 0L -> "UserPromptSubmit"
                else -> { session.lastEventAt = now; return null }
            }
            "PreToolUse" -> if (question != null) "PermissionRequest" else return null
            "PostToolUse" -> if (question != null) "PostToolUse" else return null
            "Stop" -> if (id != root) { if (session?.subagents?.remove(id) == true) "SubagentStop" else return null } else when (json.text("terminationReason")) {
                "USER_CANCELED" -> "Interrupt"
                "ERROR", "MAX_INVOCATIONS", "MAX_FORCED_INVOCATIONS", "MAX_TOKEN_BUDGET_EXCEEDED" -> "StopFailure"
                else -> "Stop"
            }
            else -> return null
        }
        val folder = json.text("cwd")?.ifEmpty { null } ?: ((json["workspacePaths"] as? JsonArray)?.firstOrNull() as? JsonPrimitive)?.contentOrNull
        return agent("antigravity", buildJsonObject {
            put("session_id", root); put("hook_event_name", event); put("agent_id", id); put("cwd", folder)
            if (question != null) { put("tool_name", "AskUserQuestion"); put("tool_input", question.text("id")) }
            put("error", json.text("terminationReason")?.lowercase())
        }, now)
    }

    /** What the Gradle plugin in this repository sends. */
    private fun build(json: JsonObject): List<Activity> {
        val id = json.text("build")?.let(::safe) ?: return emptyList()
        val outcome = json.text("event") ?: return emptyList()
        val project = json.text("root")?.let(projects::alias)
        fun number(key: String) = json.number(key)?.coerceAtLeast(0)
        fun activity(type: EventType, properties: Map<String, String?>) = Activity(
            "gradle/$id/$type", type, "gradle", project, taskId = id, durationMs = number("durationMs").takeIf { type != EventType.BUILD_STARTED },
            properties = properties.mapNotNull { (key, value) -> value?.let { key to it } }.toMap(),
        )
        val about = mapOf("startedBy" to json.text("startedBy")?.takeIf { it in setOf("android-studio", "terminal") }, "tasks" to number("tasks")?.toString())
        if (outcome == "started") return listOf(activity(EventType.BUILD_STARTED, about - "tasks"))
        val tests = if ((number("testsPassed") ?: 0) + (number("testsFailed") ?: 0) == 0L) null else activity(
            if (number("testsFailed")!! > 0) EventType.TEST_FAILED else EventType.TEST_COMPLETED,
            mapOf("passed" to "${number("testsPassed")}", "failed" to "${number("testsFailed")}", "skipped" to "${number("testsSkipped") ?: 0}"),
        ).copy(durationMs = null)
        val installed = if (json["installed"] == JsonPrimitive(true)) activity(EventType.INSTALL_COMPLETED, emptyMap()).copy(durationMs = null) else null
        val end = when (outcome) {
            "succeeded" -> activity(EventType.BUILD_SUCCEEDED, about)
            "cancelled" -> activity(EventType.BUILD_CANCELLED, about)
            "failed" -> activity(EventType.BUILD_FAILED, about + mapOf("failureType" to json.text("failureType")?.takeIf { it.matches(Regex("[A-Z_]{1,30}")) }, "failedTask" to json.text("failedTask")?.let(::safe)))
            else -> return emptyList()
        }
        return listOfNotNull(tests, installed, end)
    }

    private fun JsonObject.text(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.number(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it in "-_." }.take(64).ifEmpty { null }

    private companion object {
        const val MAX_CHARS = 16_000_000
        val QUESTIONS = setOf("AskUserQuestion", "ExitPlanMode")
        val INPUT_NOTICES = setOf("elicitation_dialog", "elicitation_url_dialog", "agent_needs_input")
    }
}
