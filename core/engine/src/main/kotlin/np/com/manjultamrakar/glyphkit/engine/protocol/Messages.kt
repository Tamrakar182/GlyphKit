package np.com.manjultamrakar.glyphkit.engine.protocol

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
import np.com.manjultamrakar.glyphkit.engine.insights.InspectorQuery
import np.com.manjultamrakar.glyphkit.engine.library.LibraryAction
import np.com.manjultamrakar.glyphkit.engine.library.LibraryItem
import np.com.manjultamrakar.glyphkit.engine.playback.HardwareState
import np.com.manjultamrakar.glyphkit.engine.playback.PlayRequest
import np.com.manjultamrakar.glyphkit.engine.playback.PlaybackReport
import np.com.manjultamrakar.glyphkit.engine.playback.SchedulerState
import np.com.manjultamrakar.glyphkit.engine.rules.Rule
import np.com.manjultamrakar.glyphkit.glyphscript.RuntimeInput
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsEvent
import np.com.manjultamrakar.glyphkit.observability.api.CrashReport
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.LogRecord
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.TimeRange
import np.com.manjultamrakar.glyphkit.observability.metrics.SeriesPoint

const val PROTOCOL_VERSION = 1

const val DEFAULT_PORT = 47600

@Serializable
enum class NetworkPath(val label: String) { WIFI("Wi-Fi"), TAILSCALE("Tailscale") }

fun linkName(path: NetworkPath?): String = path?.label ?: "USB"

@Serializable
data class NetworkHost(val host: String, val path: NetworkPath)

@Serializable
data class NetworkRoute(val port: Int, val fingerprint: String, val hosts: List<NetworkHost>) {
    fun sealed(nonce: String): String = "$nonce:$port:$fingerprint:${hosts.joinToString(",") { "${it.path}=${it.host}" }}"
}

@Serializable
sealed interface Message {
    @Serializable @SerialName("challenge") data class Challenge(val nonce: String, val pairingKey: String? = null, val seals: Boolean = false) : Message
    @Serializable @SerialName("hello") data class Hello(
        val deviceId: String, val model: String, val profileId: String, val appVersion: String,
        val nonce: String, val proof: String? = null, val pairingCode: String? = null,
        val pairingKey: String? = null, val pairingProof: String? = null,
        val sealed: Boolean = false,
    ) : Message
    @Serializable @SerialName("welcome") data class Welcome(
        val desktopName: String, val proof: String, val pairingProof: String? = null,
        val network: NetworkRoute? = null, val networkProof: String? = null,
    ) : Message
    @Serializable @SerialName("refused") data class Refused(val errorCode: ErrorCode, val message: String) : Message

    @Serializable @SerialName("play") data class Play(val request: PlayRequest) : Message
    @Serializable @SerialName("finish") data class Finish(val key: String) : Message
    @Serializable @SerialName("stop_all") data object StopAll : Message
    @Serializable @SerialName("inputs") data class Inputs(val key: String? = null, val inputs: Map<RuntimeInput, Double>) : Message
    @Serializable @SerialName("get_state") data object GetState : Message

    @Serializable @SerialName("library") data class Library(val items: List<LibraryItem>, val rules: List<Rule> = emptyList(), val first: Boolean, val last: Boolean) : Message

    @Serializable @SerialName("library_action") data class Act(val action: LibraryAction) : Message
    @Serializable @SerialName("report") data class Report(val report: PlaybackReport) : Message
    @Serializable @SerialName("state") data class State(val scheduler: SchedulerState, val hardware: HardwareState) : Message
    @Serializable @SerialName("telemetry") data class Telemetry(
        val spans: List<SpanRecord> = emptyList(), val events: List<AnalyticsEvent> = emptyList(), val logs: List<LogRecord> = emptyList(),
        val metrics: List<SeriesPoint> = emptyList(), val crashes: List<CrashReport> = emptyList(),
    ) : Message

    @Serializable @SerialName("get_insight") data class GetInsight(val id: String, val dashboard: TimeRange? = null, val page: InspectorQuery? = null, val traceId: String? = null) : Message
    @Serializable @SerialName("insight") data class Insight(val of: String, val part: String, val last: Boolean) : Message

    @Serializable @SerialName("ping") data object Ping : Message
    @Serializable @SerialName("ack") data class Ack(val of: String, val errorCode: ErrorCode? = null, val detail: String? = null) : Message
}

@Serializable
data class Envelope(
    val v: Int = PROTOCOL_VERSION,
    val id: String = Ids.shortId(),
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
            val version = json["v"]?.jsonPrimitive?.int ?: return Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "No version")
            if (version != PROTOCOL_VERSION) return Decoded.Rejected(ErrorCode.PROTOCOL_VERSION_MISMATCH, "Speaks version $version, not $PROTOCOL_VERSION", version)
            Decoded.Ok(GlyphJson.decodeFromJsonElement<Envelope>(json))
        } catch (_: SerializationException) {
            Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "Unknown or incomplete message")
        } catch (_: IllegalArgumentException) {
            Decoded.Rejected(ErrorCode.PROTOCOL_MALFORMED, "A value is out of range")
        }
    }
}

object Proof {
    enum class Side { PHONE, DESKTOP, NETWORK }

    fun of(secret: String, side: Side, nonce: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret.toByteArray(), "HmacSHA256")) }
        return mac.doFinal("glyphkit:$PROTOCOL_VERSION:$side:$nonce".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    fun matches(secret: String, side: Side, nonce: String, proof: String?): Boolean =
        proof != null && MessageDigest.isEqual(of(secret, side, nonce).toByteArray(), proof.toByteArray())
}
