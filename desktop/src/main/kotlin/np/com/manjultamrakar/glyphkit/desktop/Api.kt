package np.com.manjultamrakar.glyphkit.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import np.com.manjultamrakar.glyphkit.engine.playback.EndReason
import np.com.manjultamrakar.glyphkit.engine.playback.HardwareState
import np.com.manjultamrakar.glyphkit.engine.playback.Priority
import np.com.manjultamrakar.glyphkit.engine.playback.SchedulerState
import np.com.manjultamrakar.glyphkit.engine.playback.Stage
import np.com.manjultamrakar.glyphkit.engine.playback.SuppressionReason
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkHost
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkPath
import np.com.manjultamrakar.glyphkit.engine.rules.RuleDecision
import np.com.manjultamrakar.glyphkit.glyphscript.Problem
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.Timestamp

@Serializable
data class PlayBody(val patternId: String? = null, val script: JsonObject? = null, val priority: Priority = Priority.NORMAL)

@Serializable
data class PlayResult(
    val requestId: String,
    val traceId: String,
    val patternId: String,
    val stage: Stage,
    val ended: EndReason? = null,
    val suppressed: SuppressionReason? = null,
    val errorCode: ErrorCode? = null,
    val message: String? = null,
)

@Serializable data class Failure(val errorCode: ErrorCode, val message: String, val problems: List<Problem> = emptyList())
@Serializable data class PairingCode(val code: String, val seconds: Int = 120)
@Serializable data class PatternSummary(val id: String, val name: String, val description: String, val durationMs: Int, val repeats: Boolean)
@Serializable data class ActivityResult(val decision: RuleDecision)
@Serializable data class PhoneStatus(val model: String, val profileId: String, val appVersion: String, val connectedSince: Timestamp, val path: String? = null)

@Serializable data class NetworkStatus(val paths: Set<NetworkPath>, val port: Int, val hosts: List<NetworkHost>, val problem: String? = null)

@Serializable
data class DaemonStatus(
    val version: String, val protocolVersion: Int, val startedAt: Timestamp, val pairedPhones: Int,
    val phone: PhoneStatus? = null, val roundTripMs: Double? = null, val scheduler: SchedulerState? = null, val hardware: HardwareState? = null,
)
