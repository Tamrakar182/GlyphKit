package np.com.manjultamrakar.glyphkit.observability.exporters

import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsEvent
import np.com.manjultamrakar.glyphkit.observability.api.ConsentCategory
import np.com.manjultamrakar.glyphkit.observability.api.CrashReport
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.SpanStatus
import np.com.manjultamrakar.glyphkit.observability.storage.BackgroundWriter

interface RemoteExporter {
    val name: String
    fun crash(report: CrashReport) = Unit
    fun span(record: SpanRecord) = Unit
    fun event(event: AnalyticsEvent) = Unit
}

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
