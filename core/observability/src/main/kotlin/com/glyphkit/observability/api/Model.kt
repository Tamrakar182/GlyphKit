package com.glyphkit.observability.api

import java.security.SecureRandom
import java.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json

/** Shared JSON settings: tolerant when reading, compact when writing. */
val GlyphJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
}

object InstantSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("Instant", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeString(value.toString())
    override fun deserialize(decoder: Decoder): Instant = Instant.parse(decoder.decodeString())
}

typealias Timestamp = @Serializable(with = InstantSerializer::class) Instant

enum class Severity { TRACE, DEBUG, INFO, WARN, ERROR, FATAL }

object Ids {
    private val random = SecureRandom()

    private fun hex(bytes: Int): String {
        val buffer = ByteArray(bytes)
        do random.nextBytes(buffer) while (buffer.all { it == 0.toByte() })
        return buffer.joinToString("") { "%02x".format(it) }
    }

    fun traceId() = hex(16)
    fun spanId() = hex(8)
    fun shortId() = hex(6)
    fun secret() = hex(32)
}

/** Identifies a position in a trace. Its text form is the W3C `traceparent` header. */
@Serializable
data class TraceContext(val traceId: String, val spanId: String) {
    fun toTraceparent() = "00-$traceId-$spanId-01"

    companion object {
        private val FORMAT = Regex("00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}")
        fun parse(traceparent: String?): TraceContext? =
            traceparent?.let(FORMAT::matchEntire)?.destructured?.let { (trace, span) -> TraceContext(trace, span) }
    }
}

@Serializable
data class ExceptionInfo(val type: String, val message: String?, val stack: List<String>, val cause: String? = null) {
    companion object {
        fun of(error: Throwable, frames: Int = 24) = ExceptionInfo(
            type = error.javaClass.name,
            message = error.message,
            stack = error.stackTrace.take(frames).map { it.toString() },
            cause = error.cause?.let { "${it.javaClass.name}: ${it.message}" },
        )
    }
}

@Serializable
data class LogRecord(
    val id: String,
    val timestamp: Timestamp,
    /** Comparable only with other records from the same [node] and process. */
    val monotonicNanos: Long,
    val node: String,
    val component: String,
    val module: String,
    val event: String,
    val level: Severity,
    val message: String,
    val traceId: String? = null,
    val spanId: String? = null,
    val sessionId: String? = null,
    val taskId: String? = null,
    val device: String? = null,
    val integration: String? = null,
    val appVersion: String,
    val protocolVersion: Int,
    val attributes: Map<String, String> = emptyMap(),
    val errorCode: ErrorCode? = null,
    val exception: ExceptionInfo? = null,
)

enum class SpanStatus { OK, ERROR, SUPPRESSED, CANCELLED }

@Serializable
data class SpanRecord(
    val traceId: String,
    val spanId: String,
    val parentSpanId: String? = null,
    val name: String,
    val component: String,
    /** Which machine's clock produced [start] and [end]. Never subtract timestamps across nodes. */
    val node: String,
    val start: Timestamp,
    val end: Timestamp,
    /** From the monotonic clock, so it stays right when the wall clock is adjusted. */
    val durationNanos: Long,
    val status: SpanStatus,
    val errorCode: ErrorCode? = null,
    val error: String? = null,
    val attributes: Map<String, String> = emptyMap(),
) {
    val durationMs: Double get() = durationNanos / 1e6
}

@Serializable
data class AnalyticsEvent(
    val id: String,
    val type: EventType,
    val schemaVersion: Int,
    val timestamp: Timestamp,
    val node: String,
    val source: String? = null,
    /** A name the user chose or a hash, never a path. */
    val project: String? = null,
    val sessionId: String? = null,
    val taskId: String? = null,
    val traceId: String? = null,
    val durationMs: Long? = null,
    val errorCode: ErrorCode? = null,
    val properties: Map<String, String> = emptyMap(),
)
