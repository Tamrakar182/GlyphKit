package com.glyphkit.observability.api

enum class EventCategory { LIFECYCLE, CONNECTION, GLYPH, ANIMATION, AGENT, MCP, BUILD, AUTOMATION }

/**
 * The single registry of analytics events. [properties] lists every extra key an event may carry;
 * anything else is dropped before storage. Bump [schemaVersion] when an event's meaning changes.
 */
enum class EventType(
    val category: EventCategory,
    val properties: Set<String> = emptySet(),
    val failure: Boolean = false,
    val schemaVersion: Int = 1,
) {
    APP_STARTED(EventCategory.LIFECYCLE, setOf("startupMs")),
    APP_BACKGROUNDED(EventCategory.LIFECYCLE),
    APP_FOREGROUNDED(EventCategory.LIFECYCLE),
    APP_CRASH_RECOVERED(EventCategory.LIFECYCLE, setOf("reason"), failure = true),
    DESKTOP_AGENT_STARTED(EventCategory.LIFECYCLE),
    DESKTOP_AGENT_STOPPED(EventCategory.LIFECYCLE),
    DEVICE_PAIRED(EventCategory.LIFECYCLE, setOf("model")),
    DEVICE_UNPAIRED(EventCategory.LIFECYCLE),

    CONNECTION_STARTED(EventCategory.CONNECTION, setOf("attempt")),
    CONNECTION_ESTABLISHED(EventCategory.CONNECTION, setOf("model", "path")),
    CONNECTION_FAILED(EventCategory.CONNECTION, setOf("attempt"), failure = true),
    CONNECTION_LOST(EventCategory.CONNECTION, setOf("reason"), failure = true),
    CONNECTION_RESTORED(EventCategory.CONNECTION, setOf("attempt", "path")),
    HEARTBEAT_MISSED(EventCategory.CONNECTION, setOf("missed"), failure = true),
    MESSAGE_DROPPED(EventCategory.CONNECTION, setOf("messageType", "reason"), failure = true),
    MESSAGE_REJECTED(EventCategory.CONNECTION, setOf("messageType", "reason"), failure = true),
    PROTOCOL_VERSION_MISMATCH(EventCategory.CONNECTION, setOf("remoteVersion"), failure = true),

    GLYPH_SDK_INITIALIZED(EventCategory.GLYPH, setOf("model")),
    GLYPH_SDK_FAILED(EventCategory.GLYPH, failure = true),
    GLYPH_SESSION_OPENED(EventCategory.GLYPH),
    GLYPH_SESSION_CLOSED(EventCategory.GLYPH),
    GLYPH_SESSION_FAILED(EventCategory.GLYPH, failure = true),
    GLYPH_FRAME_SUBMISSION_FAILED(EventCategory.GLYPH, setOf("failedFrames"), failure = true),
    GLYPH_HARDWARE_UNAVAILABLE(EventCategory.GLYPH, failure = true),
    GLYPH_RECONNECTION_ATTEMPTED(EventCategory.GLYPH, setOf("attempt")),

    PATTERN_CREATED(EventCategory.ANIMATION, setOf("patternId", "author")),
    PATTERN_UPDATED(EventCategory.ANIMATION, setOf("patternId", "author", "revision")),
    PATTERN_DELETED(EventCategory.ANIMATION, setOf("patternId")),
    PATTERN_VALIDATED(EventCategory.ANIMATION, setOf("patternId")),
    PATTERN_VALIDATION_FAILED(EventCategory.ANIMATION, setOf("patternId", "problem"), failure = true),
    PATTERN_PLAYBACK_STARTED(EventCategory.ANIMATION, setOf("patternId", "output")),
    PATTERN_PLAYBACK_COMPLETED(
        EventCategory.ANIMATION,
        setOf("patternId", "output", "activeMs", "averageBrightness", "frames", "skippedFrames", "channelUse"),
    ),
    PATTERN_PLAYBACK_CANCELLED(EventCategory.ANIMATION, setOf("patternId", "output", "activeMs", "reason", "averageBrightness", "frames", "skippedFrames", "channelUse")),
    PATTERN_PREEMPTED(EventCategory.ANIMATION, setOf("patternId", "byPatternId")),
    PATTERN_SUPPRESSED(EventCategory.ANIMATION, setOf("patternId", "reason")),
    PATTERN_PREVIEWED(EventCategory.ANIMATION, setOf("patternId", "output")),
    PATTERN_EXPORTED(EventCategory.ANIMATION, setOf("patternId")),
    PATTERN_IMPORTED(EventCategory.ANIMATION, setOf("patternId")),

    AGENT_SESSION_STARTED(EventCategory.AGENT),
    AGENT_SESSION_COMPLETED(EventCategory.AGENT),
    AGENT_TURN_STARTED(EventCategory.AGENT),
    AGENT_TURN_COMPLETED(EventCategory.AGENT),
    AGENT_TURN_FAILED(EventCategory.AGENT, setOf("reason"), failure = true),
    /** A person stopped it, which isn't a failure. */
    AGENT_TURN_INTERRUPTED(EventCategory.AGENT),
    AGENT_APPROVAL_REQUESTED(EventCategory.AGENT),
    AGENT_INPUT_REQUIRED(EventCategory.AGENT),
    AGENT_SUBAGENT_STARTED(EventCategory.AGENT, setOf("activeSubagents")),
    AGENT_SUBAGENT_COMPLETED(EventCategory.AGENT, setOf("activeSubagents")),

    MCP_CLIENT_CONNECTED(EventCategory.MCP, setOf("client")),
    MCP_CLIENT_DISCONNECTED(EventCategory.MCP, setOf("client")),
    MCP_TOOL_CALLED(EventCategory.MCP, setOf("client", "tool")),
    MCP_TOOL_COMPLETED(EventCategory.MCP, setOf("client", "tool")),
    MCP_TOOL_FAILED(EventCategory.MCP, setOf("client", "tool"), failure = true),
    MCP_PERMISSION_REJECTED(EventCategory.MCP, setOf("client", "tool", "permission"), failure = true),
    MCP_SCHEMA_VALIDATION_FAILED(EventCategory.MCP, setOf("client", "tool"), failure = true),
    MCP_PREVIEW_GENERATED(EventCategory.MCP, setOf("client", "patternId", "kind")),
    MCP_PATTERN_GENERATED(EventCategory.MCP, setOf("client", "patternId")),

    BUILD_STARTED(EventCategory.BUILD, setOf("startedBy")),
    BUILD_SUCCEEDED(EventCategory.BUILD, setOf("tasks", "startedBy")),
    BUILD_FAILED(EventCategory.BUILD, setOf("tasks", "startedBy", "failureType", "failedTask"), failure = true),
    BUILD_CANCELLED(EventCategory.BUILD, setOf("tasks", "startedBy")),
    TEST_COMPLETED(EventCategory.BUILD, setOf("passed", "skipped")),
    TEST_FAILED(EventCategory.BUILD, setOf("passed", "failed", "skipped"), failure = true),
    INSTALL_COMPLETED(EventCategory.BUILD),

    RULE_CREATED(EventCategory.AUTOMATION, setOf("ruleId", "author")),
    RULE_UPDATED(EventCategory.AUTOMATION, setOf("ruleId")),
    RULE_DELETED(EventCategory.AUTOMATION, setOf("ruleId")),
    RULE_MATCHED(EventCategory.AUTOMATION, setOf("ruleId")),
    RULE_EXECUTED(EventCategory.AUTOMATION, setOf("ruleId", "patternId")),
    RULE_SUPPRESSED(EventCategory.AUTOMATION, setOf("ruleId", "reason")),
    RULE_CONFLICT(EventCategory.AUTOMATION, setOf("ruleId", "withRuleId")),
    RULE_FAILED(EventCategory.AUTOMATION, setOf("ruleId"), failure = true),
}
