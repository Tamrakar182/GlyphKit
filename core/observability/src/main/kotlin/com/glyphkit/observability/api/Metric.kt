package com.glyphkit.observability.api

enum class MetricKind { COUNTER, GAUGE, HISTOGRAM }

/** The registry of measurements. Values are measured unless [note] says otherwise. */
enum class Metric(val kind: MetricKind, val unit: String, val note: String = "") {
    TRANSPORT_UPTIME(MetricKind.GAUGE, "s"),
    TRANSPORT_ROUND_TRIP(MetricKind.HISTOGRAM, "ms"),
    TRANSPORT_RECONNECTS(MetricKind.COUNTER, "1"),
    TRANSPORT_MESSAGES(MetricKind.COUNTER, "1"),
    TRANSPORT_MESSAGE_SIZE(MetricKind.HISTOGRAM, "By"),
    TRANSPORT_QUEUE_DEPTH(MetricKind.GAUGE, "1"),
    TRANSPORT_DROPPED(MetricKind.COUNTER, "1"),
    TRANSPORT_DUPLICATES(MetricKind.COUNTER, "1"),

    HARDWARE_SDK_INIT(MetricKind.HISTOGRAM, "ms"),
    HARDWARE_SESSION_OPEN(MetricKind.HISTOGRAM, "ms"),
    HARDWARE_SUBMIT_FAILURES(MetricKind.COUNTER, "1"),
    HARDWARE_DISCONNECTS(MetricKind.COUNTER, "1"),
    HARDWARE_FRAME_SUBMIT(MetricKind.HISTOGRAM, "ms", "Time for the SDK call to return, not for light to appear."),
    HARDWARE_ACTIVE(MetricKind.COUNTER, "ms", "Time with a non-dark frame submitted."),

    ANIMATION_ACTIVE(MetricKind.GAUGE, "1"),
    ANIMATION_EVALUATION(MetricKind.HISTOGRAM, "us"),
    ANIMATION_FRAMES(MetricKind.COUNTER, "1"),
    ANIMATION_SKIPPED_FRAMES(MetricKind.COUNTER, "1"),
    ANIMATION_STARTED(MetricKind.COUNTER, "1"),
    ANIMATION_COMPLETED(MetricKind.COUNTER, "1"),
    ANIMATION_PREEMPTED(MetricKind.COUNTER, "1"),
    ANIMATION_SUPPRESSED(MetricKind.COUNTER, "1", "Labelled by reason."),

    MCP_CALLS(MetricKind.COUNTER, "1", "Labelled by tool."),
    MCP_FAILURES(MetricKind.COUNTER, "1", "Labelled by tool."),
    MCP_VALIDATION_FAILURES(MetricKind.COUNTER, "1"),
    MCP_LATENCY(MetricKind.HISTOGRAM, "ms", "Labelled by tool."),
    MCP_CLIENTS(MetricKind.GAUGE, "1"),
    MCP_PATTERNS_GENERATED(MetricKind.COUNTER, "1"),

    AGENT_SESSION(MetricKind.HISTOGRAM, "s"),
    AGENT_TURN(MetricKind.HISTOGRAM, "s"),
    AGENT_WAITING(MetricKind.HISTOGRAM, "s", "From an approval request to the end of the tool, less the tool's own time where the agent reports it."),
    AGENT_APPROVALS(MetricKind.COUNTER, "1"),
    AGENT_SUBAGENTS(MetricKind.GAUGE, "1"),
    AGENT_TURNS_COMPLETED(MetricKind.COUNTER, "1"),
    AGENT_TURNS_INTERRUPTED(MetricKind.COUNTER, "1"),

    BUILD_DURATION(MetricKind.HISTOGRAM, "s", "Labelled by project."),
    BUILD_COUNT(MetricKind.COUNTER, "1", "Labelled by outcome."),
    BUILD_TEST_FAILURES(MetricKind.COUNTER, "1"),

    APP_STARTUP(MetricKind.HISTOGRAM, "ms"),
    APP_MEMORY(MetricKind.GAUGE, "MiB", "Java heap in use."),
    APP_FRAME(MetricKind.HISTOGRAM, "ms"),
    APP_JANKY_FRAMES(MetricKind.COUNTER, "1", "Frames over 16.7 ms."),
    APP_BACKGROUND(MetricKind.HISTOGRAM, "s"),
    APP_CRASHES(MetricKind.COUNTER, "1"),

    OBSERVABILITY_DROPPED(MetricKind.COUNTER, "1", "Records lost because the write queue was full."),
}
