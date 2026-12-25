package com.glyphkit.engine.protocol

import com.glyphkit.observability.Observability
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventContext
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.SpanStatus
import com.glyphkit.observability.api.Timestamp
import com.glyphkit.observability.api.TraceContext
import com.glyphkit.observability.api.Tracer
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable enum class MessageDirection { SENT, RECEIVED }

/** One line in the network inspector. It never holds the content. */
@Serializable
data class LinkRecord(
    val at: Timestamp, val direction: MessageDirection, val messageId: String, val type: String, val bytes: Int,
    val attempt: Int = 1, val roundTripMs: Double? = null, val errorCode: ErrorCode? = null, val traceId: String? = null,
)

/**
 * Reliable messages over any connection that carries text. A message that needs an answer is sent
 * again until it is confirmed, and the other side acts on it only once.
 */
class Link(
    private val observability: Observability,
    scope: CoroutineScope,
    private val transmit: suspend (String) -> Unit,
    private val timeoutMs: Long = 1_500,
    private val attempts: Int = 3,
    private val nanos: () -> Long = System::nanoTime,
    /** Acts on a message and returns the problem, or null. */
    private val onMessage: suspend (Envelope) -> ErrorCode?,
) {
    private val metrics = observability.metrics
    private val waiting = ConcurrentHashMap<String, CompletableDeferred<Message.Ack>>()
    private val inbox = Channel<Envelope>(256)
    private val history = ArrayDeque<LinkRecord>()
    /** Message id to its answer, or null while it is still being worked on. */
    private val handled = object : LinkedHashMap<String, Message.Ack?>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Message.Ack?>) = size > 1_000
    }

    // Apart from reading, so a handler may itself wait for an answer. In order, so a stop can't overtake a play.
    private val worker = scope.launch { for (envelope in inbox) handle(envelope) }

    /** Newest first. */
    fun recent(): List<LinkRecord> = synchronized(history) { history.toList() }

    /** Sends without asking for confirmation. */
    suspend fun send(message: Message, trace: TraceContext? = null) = write(Envelope(traceparent = trace?.toTraceparent(), body = message), 1)

    /** Sends and waits until the other side has confirmed. Returns the problem, or null. */
    suspend fun request(message: Message, trace: TraceContext? = null): ErrorCode? {
        // A trace per heartbeat would bury the ones worth reading.
        val tracer = if (message is Message.Ping) Tracer.None else observability.tracer
        val span = tracer.start("Transport message sent", trace, mapOf("messageType" to name(message)))
        val envelope = Envelope(traceparent = span.context.toTraceparent(), needsAck = true, body = message)
        val answer = CompletableDeferred<Message.Ack>()
        waiting[envelope.id] = answer
        metrics.gauge(Metric.TRANSPORT_QUEUE_DEPTH, waiting.size.toDouble())
        try {
            for (attempt in 1..attempts) {
                val before = nanos()
                write(envelope, attempt)
                val ack = withTimeoutOrNull(timeoutMs) { answer.await() } ?: continue
                val took = (nanos() - before) / 1e6
                // After a repeat it is unknown which copy was answered, so the time means nothing.
                if (attempt == 1) metrics.record(Metric.TRANSPORT_ROUND_TRIP, took)
                note(LinkRecord(Instant.now(), MessageDirection.RECEIVED, envelope.id, "ack", 0, attempt, took.takeIf { attempt == 1 }, ack.errorCode, span.context.traceId))
                span.attribute("attempts", attempt).attribute("roundTripMs", took.takeIf { attempt == 1 })
                span.end(if (ack.errorCode == null) SpanStatus.OK else SpanStatus.ERROR, ack.errorCode, ack.detail)
                return ack.errorCode
            }
            dropped(message, ErrorCode.TRANSPORT_ACK_TIMEOUT, span.context)
            span.attribute("attempts", attempts).end(SpanStatus.ERROR, ErrorCode.TRANSPORT_ACK_TIMEOUT)
            return ErrorCode.TRANSPORT_ACK_TIMEOUT
        } catch (error: CancellationException) {
            span.end(SpanStatus.CANCELLED)
            throw error
        } catch (error: Exception) {
            dropped(message, ErrorCode.TRANSPORT_LOST, span.context)
            span.end(SpanStatus.ERROR, ErrorCode.TRANSPORT_LOST, error.javaClass.simpleName)
            return ErrorCode.TRANSPORT_LOST
        } finally {
            waiting -= envelope.id
        }
    }

    /** Hand every incoming text to this. It returns quickly. */
    suspend fun receive(text: String): Decoded {
        val decoded = Wire.decode(text)
        if (decoded is Decoded.Rejected) {
            val type = if (decoded.errorCode == ErrorCode.PROTOCOL_VERSION_MISMATCH) EventType.PROTOCOL_VERSION_MISMATCH else EventType.MESSAGE_REJECTED
            observability.analytics.track(type, errorCode = decoded.errorCode, properties = mapOf("reason" to decoded.reason, "remoteVersion" to decoded.remoteVersion))
            return decoded
        }
        val envelope = (decoded as Decoded.Ok).envelope
        metrics.count(Metric.TRANSPORT_MESSAGES, label = "received")
        val body = envelope.body
        if (body is Message.Ack) {
            waiting[body.of]?.complete(body)
            return decoded
        }
        note(LinkRecord(Instant.now(), MessageDirection.RECEIVED, envelope.id, name(body), text.length, traceId = TraceContext.parse(envelope.traceparent)?.traceId))
        val repeated = synchronized(handled) {
            if (envelope.id in handled) true else { handled[envelope.id] = null; false }
        }
        if (repeated) {
            metrics.count(Metric.TRANSPORT_DUPLICATES)
            // The first answer may have been lost, so it is given again.
            synchronized(handled) { handled[envelope.id] }?.let { write(Envelope(body = it), 1) }
        } else if (inbox.trySend(envelope).isFailure) {
            synchronized(handled) { handled -= envelope.id }
            dropped(body, ErrorCode.TRANSPORT_LOST, TraceContext.parse(envelope.traceparent))
        }
        return decoded
    }

    /** For a message that [Seal] couldn't open. The connection can't be trusted after it. */
    fun unsealed(): ErrorCode {
        observability.analytics.track(EventType.MESSAGE_REJECTED, errorCode = ErrorCode.TRANSPORT_AUTH_FAILED, properties = mapOf("reason" to "Not sealed by the paired device"))
        return ErrorCode.TRANSPORT_AUTH_FAILED
    }

    fun close() {
        inbox.close()
        worker.cancel()
        waiting.values.forEach { it.completeExceptionally(IllegalStateException("closed")) }
    }

    private suspend fun handle(envelope: Envelope) {
        val problem = try {
            onMessage(envelope)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            observability.crashes.reportNonFatal(error, "link", EventContext(TraceContext.parse(envelope.traceparent)))
            ErrorCode.INTERNAL
        }
        if (!envelope.needsAck) return
        val ack = Message.Ack(envelope.id, problem)
        synchronized(handled) { handled[envelope.id] = ack }
        try {
            write(Envelope(body = ack), 1)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The other side asks again if the connection comes back.
        }
    }

    private suspend fun write(envelope: Envelope, attempt: Int) {
        val text = Wire.encode(envelope)
        transmit(text)
        metrics.count(Metric.TRANSPORT_MESSAGES, label = "sent")
        metrics.record(Metric.TRANSPORT_MESSAGE_SIZE, text.length.toDouble())
        if (envelope.body !is Message.Ack) note(LinkRecord(Instant.now(), MessageDirection.SENT, envelope.id, name(envelope.body), text.length, attempt, traceId = TraceContext.parse(envelope.traceparent)?.traceId))
    }

    private fun dropped(message: Message, error: ErrorCode, trace: TraceContext?) {
        metrics.count(Metric.TRANSPORT_DROPPED)
        observability.analytics.track(EventType.MESSAGE_DROPPED, EventContext(trace), errorCode = error, properties = mapOf("messageType" to name(message), "reason" to error))
    }

    private fun note(record: LinkRecord) = synchronized(history) {
        history.addFirst(record)
        if (history.size > 500) history.removeLast()
    }

    private fun name(message: Message) = message.javaClass.simpleName
}
