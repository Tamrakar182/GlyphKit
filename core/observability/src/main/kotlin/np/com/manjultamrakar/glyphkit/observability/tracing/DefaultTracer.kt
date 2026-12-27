package np.com.manjultamrakar.glyphkit.observability.tracing

import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.Span
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.SpanStatus
import np.com.manjultamrakar.glyphkit.observability.api.TraceContext
import np.com.manjultamrakar.glyphkit.observability.api.Tracer

internal class DefaultTracer(private val owner: LocalObservability) : Tracer {
    override fun start(name: String, parent: TraceContext?, attributes: Map<String, Any?>): Span {
        if (!owner.settings.tracingEnabled) return Tracer.None.start(name, parent, attributes)
        return Recording(name, parent).also { span -> attributes.forEach { (key, value) -> span.attribute(key, value) } }
    }

    private inner class Recording(private val name: String, private val parent: TraceContext?) : Span {
        override val context = TraceContext(parent?.traceId ?: Ids.traceId(), Ids.spanId())
        private val start = Instant.now()
        private val startNanos = System.nanoTime()
        private val attributes = ConcurrentHashMap<String, String>()
        private val ended = AtomicBoolean()

        override fun attribute(key: String, value: Any?): Span {
            if (value != null) {
                val _ = runCatching { attributes[key] = owner.redaction.value(key, value.toString()) }
            }
            return this
        }

        override fun end(status: SpanStatus, errorCode: ErrorCode?, error: String?) {
            if (!ended.compareAndSet(false, true)) return
            val _ = runCatching {
                val duration = System.nanoTime() - startNanos
                owner.store(
                    SpanRecord(
                        traceId = context.traceId,
                        spanId = context.spanId,
                        parentSpanId = parent?.spanId,
                        name = name,
                        component = owner.app.component,
                        node = owner.app.node,
                        start = start,
                        end = start.plusNanos(duration),
                        durationNanos = duration,
                        status = status,
                        errorCode = errorCode,
                        error = error?.let(owner.redaction::text),
                        attributes = attributes.toSortedMap(),
                    ),
                )
            }
        }
    }
}
