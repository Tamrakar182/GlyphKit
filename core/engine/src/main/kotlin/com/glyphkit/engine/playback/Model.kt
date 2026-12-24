package com.glyphkit.engine.playback

import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.RuntimeInput
import com.glyphkit.glyphscript.SafetySettings
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.Ids
import com.glyphkit.observability.api.Timestamp
import com.glyphkit.observability.api.TraceContext
import java.time.LocalTime
import kotlinx.serialization.Serializable

/** Higher ones interrupt lower ones. */
@Serializable enum class Priority { LOW, NORMAL, HIGH, URGENT }

/** Who asked. Only [USER], someone pressing a button on the phone, may play during quiet hours. */
@Serializable enum class Origin { AUTOMATION, AGENT, CLI, USER }

@Serializable
data class PlayRequest(
    val id: String = Ids.shortId(),
    /** Complete: anything in `extends` has already been filled in. */
    val script: GlyphScript,
    val priority: Priority = Priority.NORMAL,
    val origin: Origin = Origin.CLI,
    /** Names the thing being shown, such as one agent's turn. A new request replaces the old one with the same key. */
    val key: String? = null,
    val inputs: Map<RuntimeInput, Double> = emptyMap(),
    val parameters: Map<String, Double> = emptyMap(),
    /** How long a pattern that ends by itself may wait for its turn before it is stale. */
    val maxWaitMs: Long = 10_000,
    val trace: TraceContext? = null,
) {
    val patternId: String get() = script.id ?: script.name
}

@Serializable
data class QuietHours(val enabled: Boolean = false, val from: String = "22:00", val to: String = "07:00") {
    init {
        require(runCatching { LocalTime.parse(from); LocalTime.parse(to) }.isSuccess) { "Write quiet hours as HH:MM" }
    }

    fun covers(time: LocalTime): Boolean {
        if (!enabled) return false
        val start = LocalTime.parse(from)
        val end = LocalTime.parse(to)
        return if (start <= end) time >= start && time < end else time >= start || time < end
    }
}

/** Set by the person on the phone. Nothing sent over the link can change these. */
@Serializable
data class PlaybackSettings(
    val safety: SafetySettings = SafetySettings(),
    val quietHours: QuietHours = QuietHours(),
    /** The master switch. */
    val enabled: Boolean = true,
)

/** How far a request has got. Each step is only reported once it has really happened. */
@Serializable
enum class Stage {
    ACCEPTED, DELIVERED, SCHEDULED, FRAME_SUBMITTED,
    /** Every SDK call returned without an error. It doesn't mean light was seen. */
    SDK_SUCCEEDED,
    /** A person said they saw it. */
    ILLUMINATION_CONFIRMED,
}

@Serializable
enum class SuppressionReason { QUIET_HOURS, SWITCHED_OFF, INVALID_PATTERN, EXPIRED_IN_QUEUE, QUEUE_FULL }

@Serializable
enum class EndReason(val completed: Boolean) {
    PLAYED_TO_END(true),
    /** What it was showing is over, for example the agent finished its turn. */
    NO_LONGER_NEEDED(true),
    REPLACED(false), PREEMPTED(false), STOPPED(false), TIME_LIMIT(false), HARDWARE_FAILED(false),
}

/** The answer to a request, given at once. */
@Serializable
data class Submission(
    val requestId: String,
    val scheduled: Boolean,
    /** Requests ahead of this one. 0 means it plays now. */
    val position: Int = 0,
    val suppressed: SuppressionReason? = null,
    val errorCode: ErrorCode? = null,
    val message: String? = null,
)

/** Sent as a request moves along, and once more when it ends. */
@Serializable
data class PlaybackReport(
    val requestId: String,
    val patternId: String,
    val stage: Stage,
    val ended: EndReason? = null,
    val suppressed: SuppressionReason? = null,
    val errorCode: ErrorCode? = null,
)

@Serializable
data class ScheduledItem(
    val requestId: String,
    val patternId: String,
    val key: String?,
    val priority: Priority,
    val origin: Origin,
    val repeats: Boolean,
    val playedMs: Long,
    val traceId: String?,
)

@Serializable enum class SchedulerAction { STARTED, QUEUED, RESUMED, SUPPRESSED, ENDED }

@Serializable
data class SchedulerDecision(val at: Timestamp, val requestId: String, val patternId: String, val action: SchedulerAction, val reason: String? = null, val traceId: String? = null)

@Serializable
data class SchedulerState(
    val playing: ScheduledItem?,
    val queue: List<ScheduledItem>,
    /** Channel name to the request that holds it. */
    val channelOwners: Map<String, String>,
    val quietNow: Boolean,
    /** Newest first. */
    val recent: List<SchedulerDecision>,
)

@Serializable
data class HardwareState(
    val output: String,
    val device: String,
    val sessionOpen: Boolean = false,
    val lastLevels: List<Int> = emptyList(),
    val lastSubmitAt: Timestamp? = null,
    val lastError: ErrorCode? = null,
    val lastErrorAt: Timestamp? = null,
    val reopenAttempts: Int = 0,
    val failedFrames: Long = 0,
)
