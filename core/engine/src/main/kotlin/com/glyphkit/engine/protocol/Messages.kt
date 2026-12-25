package com.glyphkit.engine.protocol

import com.glyphkit.engine.insights.InspectorQuery
import com.glyphkit.engine.library.LibraryAction
import com.glyphkit.engine.library.LibraryItem
import com.glyphkit.engine.playback.HardwareState
import com.glyphkit.engine.playback.PlayRequest
import com.glyphkit.engine.playback.PlaybackReport
import com.glyphkit.engine.playback.SchedulerState
import com.glyphkit.engine.rules.Rule
import com.glyphkit.glyphscript.RuntimeInput
import com.glyphkit.observability.api.AnalyticsEvent
import com.glyphkit.observability.api.CrashReport
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.Ids
import com.glyphkit.observability.api.LogRecord
import com.glyphkit.observability.api.SpanRecord
import com.glyphkit.observability.api.TimeRange
import com.glyphkit.observability.metrics.SeriesPoint
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive

/** Raise when an older app could misread a message. New optional fields don't need it. */
const val PROTOCOL_VERSION = 1

/** Where the desktop listens, and what `adb reverse` maps on the phone. */
const val DEFAULT_PORT = 47600

/** How a phone can reach the computer without a cable. */
@Serializable
enum class NetworkPath(val label: String) { WIFI("Wi-Fi"), TAILSCALE("Tailscale") }

/** What to call a connection. Null is the cable. */
fun linkName(path: NetworkPath?): String = path?.label ?: "USB"

@Serializable
data class NetworkHost(val host: String, val path: NetworkPath)

/** Where the computer listens on its networks, and the SHA-256 of the only certificate to accept there. */
@Serializable
data class NetworkRoute(val port: Int, val fingerprint: String, val hosts: List<NetworkHost>) {
    /** What [Proof.Side.NETWORK] vouches for. */
    fun sealed(nonce: String): String = "$nonce:$port:$fingerprint:${hosts.joinToString(",") { "${it.path}=${it.host}" }}"
}

@Serializable
sealed interface Message {
    // Getting to know each other. The desktop speaks first.
    @Serializable @SerialName("challenge") data class Challenge(val nonce: String, /** For [PairingExchange]. */ val pairingKey: String? = null, /** Knows [Seal]. */ val seals: Boolean = false) : Message
    /** [proof] is null when the phone wants to pair instead: then [pairingKey] and [pairingProof] are there. [pairingCode] is only sent by apps too old for that. */
    @Serializable @SerialName("hello") data class Hello(
        val deviceId: String, val model: String, val profileId: String, val appVersion: String,
        val nonce: String, val proof: String? = null, val pairingCode: String? = null,
        val pairingKey: String? = null, val pairingProof: String? = null,
        /** Everything after the welcome is to go through [Seal]. The proof then covers [Seal.wish]. */
        val sealed: Boolean = false,
    ) : Message
    /** [proof] shows the desktop knows the secret as well. [pairingProof], right after pairing, that it knows the code. */
    @Serializable @SerialName("welcome") data class Welcome(
        val desktopName: String, val proof: String, val pairingProof: String? = null,
        /** How to come back without the cable, when that is on. [networkProof] shows nobody on the way changed it. */
        val network: NetworkRoute? = null, val networkProof: String? = null,
    ) : Message
    @Serializable @SerialName("refused") data class Refused(val errorCode: ErrorCode, val message: String) : Message

    // Desktop to phone.
    @Serializable @SerialName("play") data class Play(val request: PlayRequest) : Message
    @Serializable @SerialName("finish") data class Finish(val key: String) : Message
    @Serializable @SerialName("stop_all") data object StopAll : Message
    @Serializable @SerialName("inputs") data class Inputs(val key: String? = null, val inputs: Map<RuntimeInput, Double>) : Message
    @Serializable @SerialName("get_state") data object GetState : Message

    /** The whole library in parts. The phone swaps it in when [last] arrives. */
    @Serializable @SerialName("library") data class Library(val items: List<LibraryItem>, val rules: List<Rule> = emptyList(), val first: Boolean, val last: Boolean) : Message

    // Phone to desktop.
    @Serializable @SerialName("library_action") data class Act(val action: LibraryAction) : Message
    @Serializable @SerialName("report") data class Report(val report: PlaybackReport) : Message
    @Serializable @SerialName("state") data class State(val scheduler: SchedulerState, val hardware: HardwareState) : Message
    @Serializable @SerialName("telemetry") data class Telemetry(
        val spans: List<SpanRecord> = emptyList(), val events: List<AnalyticsEvent> = emptyList(), val logs: List<LogRecord> = emptyList(),
        val metrics: List<SeriesPoint> = emptyList(), val crashes: List<CrashReport> = emptyList(),
    ) : Message

    /** Exactly one of these is set. The answer comes as [Insight] messages that name this [id]. */
    @Serializable @SerialName("get_insight") data class GetInsight(val id: String, val dashboard: TimeRange? = null, val page: InspectorQuery? = null, val traceId: String? = null) : Message
    @Serializable @SerialName("insight") data class Insight(val of: String, val part: String, val last: Boolean) : Message

    // Both ways.
    @Serializable @SerialName("ping") data object Ping : Message
    @Serializable @SerialName("ack") data class Ack(val of: String, val errorCode: ErrorCode? = null, val detail: String? = null) : Message
}

@Serializable
data class Envelope(
    val v: Int = PROTOCOL_VERSION,
    val id: String = Ids.shortId(),
    /** W3C trace context of the sender's span. */
    val traceparent: String? = null,
    val needsAck: Boolean = false,
    val body: Message,
)

sealed interface Decoded {
    data class Ok(val envelope: Envelope) : Decoded
    data class Rejected(val errorCode: ErrorCode, val reason: String, val remoteVersion: Int? = null) : Decoded
}

object Wire {
    const val MAX_BYTES = 256 * 1024

    fun encode(envelope: Envelope): String = GlyphJson.encodeToString(Envelope.serializer(), envelope)

    fun decode(text: String): Decoded {
        if (text.length > MAX_BYTES) return Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "Message is larger than 256 KB")
        return try {
            val json = GlyphJson.parseToJsonElement(text) as? JsonObject ?: return Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "Not a JSON object")
            // Read first, because the rest may have changed shape.
            val version = json["v"]?.jsonPrimitive?.int ?: return Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "No version")
            if (version != PROTOCOL_VERSION) return Decoded.Rejected(ErrorCode.PROTOCOL_VERSION_MISMATCH, "Speaks version $version, not $PROTOCOL_VERSION", version)
            Decoded.Ok(GlyphJson.decodeFromJsonElement<Envelope>(json))
        } catch (_: SerializationException) {
            // The parser's own message can quote the content, so it isn't passed on.
            Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "Unknown or incomplete message")
        } catch (_: IllegalArgumentException) {
            Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "A value is out of range")
        }
    }
}

/** Each side shows it knows the shared secret without sending it. */
object Proof {
    enum class Side { PHONE, DESKTOP, NETWORK }

    /** [side] is part of the text, so one side's answer can't be sent back as the other's. */
    fun of(secret: String, side: Side, nonce: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        return mac.doFinal("glyphkit:$PROTOCOL_VERSION:$side:$nonce".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun matches(secret: String, side: Side, nonce: String, proof: String?): Boolean =
        proof != null && MessageDigest.isEqual(of(secret, side, nonce).toByteArray(), proof.toByteArray())
}
