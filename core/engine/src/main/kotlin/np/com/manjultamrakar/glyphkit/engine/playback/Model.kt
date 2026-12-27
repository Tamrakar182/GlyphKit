package np.com.manjultamrakar.glyphkit.engine.playback

import java.time.LocalTime
import kotlinx.serialization.Serializable
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScript
import np.com.manjultamrakar.glyphkit.glyphscript.RuntimeInput
import np.com.manjultamrakar.glyphkit.glyphscript.SafetySettings
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.Timestamp
import np.com.manjultamrakar.glyphkit.observability.api.TraceContext

@Serializable enum class Priority { LOW, NORMAL, HIGH, URGENT }

@Serializable enum class Origin { AUTOMATION, AGENT, CLI, USER }

@Serializable
data class PlayRequest(
    val id: String = Ids.shortId(),
    val script: GlyphScript,
    val priority: Priority = Priority.NORMAL,
    val origin: Origin = Origin.CLI,
    val key: String? = null,
    val inputs: Map<RuntimeInput, Double> = emptyMap(),
    val parameters: Map<String, Double> = emptyMap(),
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

@Serializable
data class PlaybackSettings(
    val safety: SafetySettings = SafetySettings(),
    val quietHours: QuietHours = QuietHours(),
    val enabled: Boolean = true,
)

@Serializable
enum class Stage {
    ACCEPTED, DELIVERED, SCHEDULED, FRAME_SUBMITTED,
    SDK_SUCCEEDED,
    ILLUMINATION_CONFIRMED,
}

@Serializable
enum class SuppressionReason { QUIET_HOURS, SWITCHED_OFF, INVALID_PATTERN, EXPIRED_IN_QUEUE, QUEUE_FULL }

@Serializable
enum class EndReason(val completed: Boolean) {
    PLAYED_TO_END(true),
    NO_LONGER_NEEDED(true),
    REPLACED(false), PREEMPTED(false), STOPPED(false), TIME_LIMIT(false), HARDWARE_FAILED(false),
}

@Serializable
data class Submission(
    val requestId: String,
    val scheduled: Boolean,
    val position: Int = 0,
    val suppressed: SuppressionReason? = null,
    val errorCode: ErrorCode? = null,
    val message: String? = null,
)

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
    val channelOwners: Map<String, String>,
    val quietNow: Boolean,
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
