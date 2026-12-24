package com.glyphkit.observability.api

import kotlinx.serialization.Serializable

/** Optional correlation fields shared by logs and analytics events. */
data class EventContext(
    val trace: TraceContext? = null,
    val sessionId: String? = null,
    val taskId: String? = null,
    val device: String? = null,
    val integration: String? = null,
    val project: String? = null,
)

interface Logger {
    fun isEnabled(level: Severity): Boolean

    fun log(
        level: Severity,
        event: String,
        message: String,
        context: EventContext = EventContext(),
        attributes: Map<String, Any?> = emptyMap(),
        errorCode: ErrorCode? = null,
        error: Throwable? = null,
    )

    fun debug(event: String, message: String, context: EventContext = EventContext(), attributes: Map<String, Any?> = emptyMap()) =
        log(Severity.DEBUG, event, message, context, attributes)

    fun info(event: String, message: String, context: EventContext = EventContext(), attributes: Map<String, Any?> = emptyMap()) =
        log(Severity.INFO, event, message, context, attributes)

    fun warn(event: String, message: String, context: EventContext = EventContext(), attributes: Map<String, Any?> = emptyMap(), errorCode: ErrorCode? = null, error: Throwable? = null) =
        log(Severity.WARN, event, message, context, attributes, errorCode, error)

    fun error(event: String, message: String, errorCode: ErrorCode, error: Throwable? = null, context: EventContext = EventContext(), attributes: Map<String, Any?> = emptyMap()) =
        log(Severity.ERROR, event, message, context, attributes, errorCode, error)

    object None : Logger {
        override fun isEnabled(level: Severity) = false
        override fun log(level: Severity, event: String, message: String, context: EventContext, attributes: Map<String, Any?>, errorCode: ErrorCode?, error: Throwable?) = Unit
    }
}

interface AnalyticsTracker {
    fun track(
        type: EventType,
        context: EventContext = EventContext(),
        durationMs: Long? = null,
        errorCode: ErrorCode? = null,
        properties: Map<String, Any?> = emptyMap(),
    )

    object None : AnalyticsTracker {
        override fun track(type: EventType, context: EventContext, durationMs: Long?, errorCode: ErrorCode?, properties: Map<String, Any?>) = Unit
    }
}

interface MetricsCollector {
    fun count(metric: Metric, by: Long = 1, label: String = "")
    fun gauge(metric: Metric, value: Double, label: String = "")
    fun record(metric: Metric, value: Double, label: String = "")

    object None : MetricsCollector {
        override fun count(metric: Metric, by: Long, label: String) = Unit
        override fun gauge(metric: Metric, value: Double, label: String) = Unit
        override fun record(metric: Metric, value: Double, label: String) = Unit
    }
}

interface Span {
    val context: TraceContext
    fun attribute(key: String, value: Any?): Span
    /** Only the first call has an effect. */
    fun end(status: SpanStatus = SpanStatus.OK, errorCode: ErrorCode? = null, error: String? = null)

    class None(override val context: TraceContext) : Span {
        override fun attribute(key: String, value: Any?) = this
        override fun end(status: SpanStatus, errorCode: ErrorCode?, error: String?) = Unit
    }
}

interface Tracer {
    /** Starts a new trace when [parent] is null. */
    fun start(name: String, parent: TraceContext? = null, attributes: Map<String, Any?> = emptyMap()): Span

    object None : Tracer {
        // Context still flows, so a disabled hop does not break the trace for the others.
        override fun start(name: String, parent: TraceContext?, attributes: Map<String, Any?>) =
            Span.None(TraceContext(parent?.traceId ?: Ids.traceId(), Ids.spanId()))
    }
}

inline fun <T> Tracer.span(name: String, parent: TraceContext? = null, attributes: Map<String, Any?> = emptyMap(), block: (Span) -> T): T {
    val span = start(name, parent, attributes)
    try {
        return block(span).also { span.end() }
    } catch (error: Throwable) {
        span.end(SpanStatus.ERROR, error = error.javaClass.simpleName)
        throw error
    }
}

interface CrashReporter {
    fun breadcrumb(message: String)
    /** Reports a failure the app survived, such as a failed coroutine. */
    fun reportNonFatal(error: Throwable, where: String, context: EventContext = EventContext())

    object None : CrashReporter {
        override fun breadcrumb(message: String) = Unit
        override fun reportNonFatal(error: Throwable, where: String, context: EventContext) = Unit
    }
}

interface PerformanceMonitor {
    fun startupFinished()
    fun frameRendered(durationNanos: Long)
    fun sampleMemory()

    object None : PerformanceMonitor {
        override fun startupFinished() = Unit
        override fun frameRendered(durationNanos: Long) = Unit
        override fun sampleMemory() = Unit
    }
}

@Serializable
data class CrashReport(
    val id: String,
    val timestamp: Timestamp,
    val node: String,
    val component: String,
    val fatal: Boolean,
    val where: String,
    val exception: ExceptionInfo,
    val breadcrumbs: List<String>,
    val appVersion: String,
    val traceId: String? = null,
)
