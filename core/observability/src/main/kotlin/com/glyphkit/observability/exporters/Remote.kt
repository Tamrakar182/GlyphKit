package com.glyphkit.observability.exporters

import com.glyphkit.observability.api.AnalyticsEvent
import com.glyphkit.observability.api.ConsentCategory
import com.glyphkit.observability.api.CrashReport
import com.glyphkit.observability.api.SpanRecord
import com.glyphkit.observability.api.SpanStatus
import com.glyphkit.observability.storage.BackgroundWriter
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * An optional remote destination, such as Sentry, Crashlytics or an OpenTelemetry collector.
 * Implementations only receive records that are already redacted and that the user agreed to send.
 */
interface RemoteExporter {
    val name: String
    fun crash(report: CrashReport) = Unit
    fun span(record: SpanRecord) = Unit
    fun event(event: AnalyticsEvent) = Unit
}

/** Lets nothing through without the matching consent. No exporter is installed by default. */
class ConsentGate(private val consents: () -> Set<ConsentCategory>) {
    private var exporters: List<RemoteExporter> = emptyList()
    private val writer by lazy { BackgroundWriter("glyphkit-remote", capacity = 512) }

    @Synchronized
    fun install(exporter: RemoteExporter) {
        exporters = exporters + exporter
    }

    fun crash(report: CrashReport) = send(ConsentCategory.CRASH_REPORTING) { it.crash(report) }
    fun span(record: SpanRecord) = send(ConsentCategory.PERFORMANCE_DIAGNOSTICS) { it.span(record) }
    fun event(event: AnalyticsEvent) = send(ConsentCategory.PRODUCT_ANALYTICS) { it.event(event) }

    private fun send(category: ConsentCategory, deliver: (RemoteExporter) -> Unit) {
        val targets = exporters
        if (targets.isEmpty() || category !in consents()) return
        for (target in targets) writer.submit { deliver(target) }
    }
}

/** Sends spans to any OpenTelemetry collector as OTLP/HTTP JSON, for example `http://localhost:4318`. */
class OtlpTraceExporter(endpoint: String) : RemoteExporter {
    override val name = "OpenTelemetry"
    private val url = URI(endpoint.trimEnd('/') + "/v1/traces").toURL()

    override fun span(record: SpanRecord) {
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 3_000
            connection.readTimeout = 3_000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(encode(record).toString().toByteArray()) }
            connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    internal fun encode(record: SpanRecord): JsonObject = buildJsonObject {
        putJsonArray("resourceSpans") {
            addJsonObject {
                putJsonObject("resource") {
                    putJsonArray("attributes") {
                        attribute("service.name", "glyphkit-${record.component}")
                        attribute("service.instance.id", record.node)
                    }
                }
                putJsonArray("scopeSpans") {
                    addJsonObject {
                        putJsonObject("scope") { put("name", "glyphkit") }
                        putJsonArray("spans") {
                            addJsonObject {
                                put("traceId", record.traceId)
                                put("spanId", record.spanId)
                                record.parentSpanId?.let { put("parentSpanId", it) }
                                put("name", record.name)
                                put("kind", 1)
                                put("startTimeUnixNano", nanos(record.start))
                                put("endTimeUnixNano", nanos(record.start.plusNanos(record.durationNanos)))
                                putJsonArray("attributes") {
                                    attribute("glyphkit.status", record.status.name)
                                    record.errorCode?.let { attribute("error.type", it.name) }
                                    for ((key, value) in record.attributes) attribute("glyphkit.$key", value)
                                }
                                putJsonObject("status") { put("code", if (record.status == SpanStatus.ERROR) 2 else 1) }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun nanos(time: Instant) = "${time.epochSecond}${"%09d".format(time.nano)}"

    private fun kotlinx.serialization.json.JsonArrayBuilder.attribute(key: String, value: String) = addJsonObject {
        put("key", key)
        putJsonObject("value") { put("stringValue", value) }
    }
}
