package com.glyphkit.observability.analytics

import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.AnalyticsEvent
import com.glyphkit.observability.api.AnalyticsTracker
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventContext
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Ids
import java.time.Instant

internal class DefaultAnalytics(private val owner: LocalObservability) : AnalyticsTracker {
    override fun track(type: EventType, context: EventContext, durationMs: Long?, errorCode: ErrorCode?, properties: Map<String, Any?>) {
        if (!owner.settings.analyticsEnabled) return
        runCatching {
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
