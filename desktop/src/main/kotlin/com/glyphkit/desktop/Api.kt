package com.glyphkit.desktop

import com.glyphkit.engine.playback.EndReason
import com.glyphkit.engine.playback.HardwareState
import com.glyphkit.engine.playback.Priority
import com.glyphkit.engine.playback.SchedulerState
import com.glyphkit.engine.playback.Stage
import com.glyphkit.engine.playback.SuppressionReason
import com.glyphkit.engine.protocol.NetworkHost
import com.glyphkit.engine.protocol.NetworkPath
import com.glyphkit.engine.rules.RuleDecision
import com.glyphkit.glyphscript.Problem
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.Timestamp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Bodies of the daemon's local HTTP interface. */
@Serializable
data class PlayBody(val patternId: String? = null, val script: JsonObject? = null, val priority: Priority = Priority.NORMAL)

@Serializable
data class PlayResult(
    val requestId: String,
    val traceId: String,
    val patternId: String,
    /** The furthest step that is known to have happened. */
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

/** [problem] says why the network port isn't open although it should be. */
@Serializable data class NetworkStatus(val paths: Set<NetworkPath>, val port: Int, val hosts: List<NetworkHost>, val problem: String? = null)

@Serializable
data class DaemonStatus(
    val version: String, val protocolVersion: Int, val startedAt: Timestamp, val pairedPhones: Int,
    val phone: PhoneStatus? = null, val roundTripMs: Double? = null, val scheduler: SchedulerState? = null, val hardware: HardwareState? = null,
)
