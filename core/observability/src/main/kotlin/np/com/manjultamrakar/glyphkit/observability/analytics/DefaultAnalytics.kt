package np.com.manjultamrakar.glyphkit.observability.analytics

import java.time.Instant
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsEvent
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsTracker
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventContext
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.Ids

internal class DefaultAnalytics(private val owner: LocalObservability) : AnalyticsTracker {
    override fun track(type: EventType, context: EventContext, durationMs: Long?, errorCode: ErrorCode?, properties: Map<String, Any?>) {
        if (!owner.settings.analyticsEnabled) return
        val _ = runCatching {
            owner.store(
                AnalyticsEvent(
                    id = Ids.shortId(),
                    type = type,
                    schemaVersion = type.schemaVersion,
                    timestamp = Instant.now(),
                    node = owner.app.node,
                    source = context.integration,
                    project = context.project?.let(owner.redaction::text),
                    sessionId = context.sessionId,
                    taskId = context.taskId,
                    traceId = context.trace?.traceId,
                    durationMs = durationMs,
                    errorCode = errorCode,
                    properties = owner.redaction.attributes(properties.filterKeys { it in type.properties }),
                ),
            )
        }
    }
}
