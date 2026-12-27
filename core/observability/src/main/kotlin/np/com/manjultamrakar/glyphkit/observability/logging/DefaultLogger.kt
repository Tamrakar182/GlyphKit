package np.com.manjultamrakar.glyphkit.observability.logging

import java.time.Instant
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventContext
import np.com.manjultamrakar.glyphkit.observability.api.ExceptionInfo
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.LogRecord
import np.com.manjultamrakar.glyphkit.observability.api.Logger
import np.com.manjultamrakar.glyphkit.observability.api.Severity

internal class DefaultLogger(private val owner: LocalObservability, private val module: String) : Logger {
    override fun isEnabled(level: Severity) = level >= owner.settings.levelFor(module)

    override fun log(
        level: Severity,
        event: String,
        message: String,
        context: EventContext,
        attributes: Map<String, Any?>,
        errorCode: ErrorCode?,
        error: Throwable?,
    ) {
        if (!isEnabled(level)) return
        val _ = runCatching {
            val redact = owner.redaction
            owner.store(
                LogRecord(
                    id = Ids.shortId(),
                    timestamp = Instant.now(),
                    monotonicNanos = System.nanoTime(),
                    node = owner.app.node,
                    component = owner.app.component,
                    module = module,
                    event = event,
                    level = level,
                    message = redact.text(message),
                    traceId = context.trace?.traceId,
                    spanId = context.trace?.spanId,
                    sessionId = context.sessionId,
                    taskId = context.taskId,
                    device = context.device,
                    integration = context.integration,
                    appVersion = owner.app.version,
                    protocolVersion = owner.app.protocolVersion,
                    attributes = redact.attributes(attributes),
                    errorCode = errorCode,
                    exception = error?.let { redact.exception(ExceptionInfo.of(it)) },
                ),
            )
            if (level >= Severity.INFO) owner.crashes.breadcrumb("$module $event: $message")
        }
    }
}
