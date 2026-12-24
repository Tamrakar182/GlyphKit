package com.glyphkit.observability.diagnostics

import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.DefaultRedaction
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.Severity
import com.glyphkit.observability.api.TimeRange
import com.glyphkit.observability.api.TimeWindow
import java.io.File
import java.io.OutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

private val PrettyJson = Json { prettyPrint = true; explicitNulls = false; encodeDefaults = true }

@Serializable
data class BundleManifest(
    val format: Int = 1,
    val createdAt: String,
    val component: String,
    val appVersion: String,
    val protocolVersion: Int,
    val files: List<String>,
    val excluded: List<String> = listOf(
        "API keys and tokens", "pairing credentials", "source code", "agent prompts and responses",
        "shell commands", "environment variables", "personal file paths",
    ),
)

/** A bundle held in memory, so a person can read every file before saving or sharing it. */
class DiagnosticBundle(val files: Map<String, String>) {
    fun writeTo(target: File): File {
        target.absoluteFile.parentFile?.mkdirs()
        target.outputStream().use(::writeTo)
        return target
    }

    fun writeTo(target: OutputStream) = ZipOutputStream(target.buffered()).use { zip ->
        for ((name, text) in files) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(text.toByteArray())
            zip.closeEntry()
        }
    }
}

/** Gathers recent, redacted records. Nothing here can upload a bundle. */
class DiagnosticExporter(private val source: LocalObservability) {
    /** [extras] adds files such as `glyph/hardware.json`. They are scrubbed like everything else. */
    fun collect(environment: Map<String, String>, extras: Map<String, String> = emptyMap(), range: TimeRange = TimeRange.LAST_7_DAYS): DiagnosticBundle {
        val window = TimeWindow.of(range)
        val logs = source.logs.snapshot().filter { it.timestamp in window }
        val events = source.events.snapshot().filter { it.timestamp in window }
        val content = linkedMapOf(
            "environment.json" to PrettyJson.encodeToString(environment),
            "application-health.json" to PrettyJson.encodeToString(
                mapOf(
                    "errors" to logs.count { it.level >= Severity.ERROR },
                    "warnings" to logs.count { it.level == Severity.WARN },
                    "failedEvents" to events.count { it.type.failure },
                    "crashes" to source.crashes.list().count { it.fatal },
                ),
            ),
            "logs/recent.json" to PrettyJson.encodeToString(logs.takeLast(2_000)),
            "integrations/events.json" to PrettyJson.encodeToString(events.takeLast(2_000)),
            "traces/recent.json" to PrettyJson.encodeToString(source.spans.snapshot().filter { it.start in window }.takeLast(2_000)),
            "metrics/totals.json" to PrettyJson.encodeToString(
                Metric.entries.associate { it.name to source.aggregates.byLabel(it.name, window) }.filterValues { it.isNotEmpty() },
            ),
            "crashes/reports.json" to PrettyJson.encodeToString(source.crashes.list().take(20)),
            "configuration-redacted.json" to PrettyJson.encodeToString(source.settings),
        )
        content += extras
        val scrubbed = content.mapValues { (_, text) -> DefaultRedaction.scrub(text) }
        val manifest = BundleManifest(
            createdAt = Instant.now().toString(),
            component = source.app.component,
            appVersion = source.app.version,
            protocolVersion = source.app.protocolVersion,
            files = scrubbed.keys.sorted(),
        )
        return DiagnosticBundle(linkedMapOf("manifest.json" to PrettyJson.encodeToString(manifest)) + scrubbed)
    }
}
