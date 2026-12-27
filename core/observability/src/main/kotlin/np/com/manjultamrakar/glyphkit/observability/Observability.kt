package np.com.manjultamrakar.glyphkit.observability

import java.io.File
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import np.com.manjultamrakar.glyphkit.observability.analytics.DefaultAnalytics
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsEvent
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsTracker
import np.com.manjultamrakar.glyphkit.observability.api.CrashReport
import np.com.manjultamrakar.glyphkit.observability.api.CrashReporter
import np.com.manjultamrakar.glyphkit.observability.api.DefaultRedaction
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.LogRecord
import np.com.manjultamrakar.glyphkit.observability.api.Logger
import np.com.manjultamrakar.glyphkit.observability.api.Metric
import np.com.manjultamrakar.glyphkit.observability.api.MetricsCollector
import np.com.manjultamrakar.glyphkit.observability.api.ObservabilitySettings
import np.com.manjultamrakar.glyphkit.observability.api.ObservedApp
import np.com.manjultamrakar.glyphkit.observability.api.PerformanceMonitor
import np.com.manjultamrakar.glyphkit.observability.api.RedactionPolicy
import np.com.manjultamrakar.glyphkit.observability.api.Severity
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.Tracer
import np.com.manjultamrakar.glyphkit.observability.diagnostics.LocalCrashReporter
import np.com.manjultamrakar.glyphkit.observability.exporters.ConsentGate
import np.com.manjultamrakar.glyphkit.observability.logging.DefaultLogger
import np.com.manjultamrakar.glyphkit.observability.metrics.AggregateStore
import np.com.manjultamrakar.glyphkit.observability.metrics.DefaultMetrics
import np.com.manjultamrakar.glyphkit.observability.metrics.SeriesPoint
import np.com.manjultamrakar.glyphkit.observability.performance.DefaultPerformanceMonitor
import np.com.manjultamrakar.glyphkit.observability.storage.BackgroundWriter
import np.com.manjultamrakar.glyphkit.observability.storage.RingBuffer
import np.com.manjultamrakar.glyphkit.observability.storage.RotatingFile
import np.com.manjultamrakar.glyphkit.observability.storage.writeAtomically
import np.com.manjultamrakar.glyphkit.observability.tracing.DefaultTracer

interface Observability {
    fun logger(module: String): Logger
    val analytics: AnalyticsTracker
    val metrics: MetricsCollector
    val tracer: Tracer
    val crashes: CrashReporter
    val performance: PerformanceMonitor

    object None : Observability {
        override fun logger(module: String) = Logger.None
        override val analytics = AnalyticsTracker.None
        override val metrics = MetricsCollector.None
        override val tracer = Tracer.None
        override val crashes = CrashReporter.None
        override val performance = PerformanceMonitor.None
    }
}

class LocalObservability(
    val app: ObservedApp,
    val directory: File?,
    val redaction: RedactionPolicy = DefaultRedaction,
    initialSettings: ObservabilitySettings? = null,
) : Observability, AutoCloseable {
    private val settingsFile = directory?.let { File(it, "settings.json") }

    @Volatile
    var settings: ObservabilitySettings = initialSettings ?: readSettings()
        private set

    val logs = RingBuffer<LogRecord>(10_000)
    val events = RingBuffer<AnalyticsEvent>(20_000)
    val spans = RingBuffer<SpanRecord>(20_000)
    val aggregates = AggregateStore(directory?.let { File(it, "aggregates") })
    val remote = ConsentGate { settings.consents }

    internal val writer = BackgroundWriter("glyphkit-observability")
    private val maxBytes = { settings.maxMegabytesPerStore * 1024L * 1024L }
    private val debugFile = directory?.let { RotatingFile(File(it, "logs/debug"), LogRecord.serializer(), { Duration.ofHours(settings.debugLogHours.toLong()) }, maxBytes) }
    private val logFile = directory?.let { RotatingFile(File(it, "logs"), LogRecord.serializer(), { Duration.ofDays(settings.logDays.toLong()) }, maxBytes) }
    private val eventFile = directory?.let { RotatingFile(File(it, "events"), AnalyticsEvent.serializer(), { Duration.ofDays(settings.eventDays.toLong()) }, maxBytes) }
    private val spanFile = directory?.let { RotatingFile(File(it, "traces"), SpanRecord.serializer(), { Duration.ofDays(settings.traceDays.toLong()) }, maxBytes) }
    private val files = listOfNotNull(debugFile, logFile, eventFile, spanFile)
    private val loggers = ConcurrentHashMap<String, Logger>()
    @Volatile private var lastSave = System.nanoTime()

    override val metrics: DefaultMetrics = DefaultMetrics(aggregates)
    override val analytics: AnalyticsTracker = DefaultAnalytics(this)
    override val tracer: Tracer = DefaultTracer(this)
    override val crashes = LocalCrashReporter(this)
    override val performance: PerformanceMonitor = DefaultPerformanceMonitor(metrics, app.node)

    init {
        writer.submit {
            files.forEach { it.prune() }
            val history = (debugFile?.load(3_000).orEmpty() + logFile?.load(7_000).orEmpty()).sortedBy { it.timestamp }
            logs.prepend(history)
            events.prepend(eventFile?.load(20_000).orEmpty())
            spans.prepend(spanFile?.load(20_000).orEmpty())
            aggregates.load(settings.aggregateDays)
            crashes.prune()
        }
    }

    override fun logger(module: String): Logger = loggers.getOrPut(module) { DefaultLogger(this, module) }

    fun flush(timeoutMs: Long = 5_000): Boolean {
        writer.submit { aggregates.save() }
        return writer.flush(timeoutMs)
    }

    fun update(change: (ObservabilitySettings) -> ObservabilitySettings) {
        settings = change(settings)
        val text = GlyphJson.encodeToString(settings)
        settingsFile?.let { file -> writer.submit { writeAtomically(file, text) } }
    }

    internal fun store(record: LogRecord) {
        logs.add(record)
        val file = if (record.level <= Severity.DEBUG) debugFile else logFile
        if (file != null) writer.submit { file.append(record) }
        saveAggregatesSometimes()
    }

    internal fun store(record: SpanRecord) {
        spans.add(record)
        if (spanFile != null) writer.submit { spanFile.append(record) }
        remote.span(record)
    }

    internal fun store(event: AnalyticsEvent) {
        events.add(event)
        if (eventFile != null) writer.submit { eventFile.append(event) }
        val at = event.timestamp
        aggregates.add("EVENT:${event.type}", event.source.orEmpty(), event.durationMs?.toDouble() ?: 0.0, event.durationMs != null, at)
        event.properties["patternId"]?.let { aggregates.add("PATTERN:${event.type}", it, event.properties["activeMs"]?.toDoubleOrNull() ?: 0.0, false, at) }
        remote.event(event)
        saveAggregatesSometimes()
    }

    fun ingest(spans: List<SpanRecord> = emptyList(), events: List<AnalyticsEvent> = emptyList(), logs: List<LogRecord> = emptyList(), metrics: List<SeriesPoint> = emptyList(), crashes: List<CrashReport> = emptyList()) {
        val _ = runCatching {
            val names = Metric.entries.mapTo(HashSet()) { it.name }
            val now = System.currentTimeMillis()
            for (point in metrics) if (point.key.name in names) aggregates.add(point.copy(start = now, key = point.key.copy(label = redaction.text(point.key.label).take(80))))
            if (crashes.isNotEmpty()) {
                val known = this.crashes.list().mapTo(HashSet()) { it.id }
                for (crash in crashes) if (known.add(crash.id)) this.crashes.add(crash.copy(exception = redaction.exception(crash.exception), breadcrumbs = crash.breadcrumbs.map(redaction::text)))
            }
            if (spans.isNotEmpty()) {
                val known = this.spans.snapshot().takeLast(2_000).mapTo(HashSet()) { it.spanId }
                for (span in spans) if (known.add(span.spanId)) {
                    store(span.copy(attributes = redaction.attributes(span.attributes), error = span.error?.let(redaction::text)))
                }
            }
            if (events.isNotEmpty() && settings.analyticsEnabled) {
                val known = this.events.snapshot().takeLast(2_000).mapTo(HashSet()) { it.id }
                for (event in events) if (known.add(event.id)) {
                    store(event.copy(properties = redaction.attributes(event.properties.filterKeys { it in event.type.properties })))
                }
            }
            for (log in logs) store(log.copy(message = redaction.text(log.message), attributes = redaction.attributes(log.attributes)))
        }
    }

    private fun saveAggregatesSometimes() {
        val now = System.nanoTime()
        if (now - lastSave < 30_000_000_000) return
        lastSave = now
        val lost = writer.dropped.getAndSet(0)
        if (lost > 0) metrics.count(Metric.OBSERVABILITY_DROPPED, lost)
        writer.submit { aggregates.save() }
    }

    fun clearHistory() {
        logs.clear()
        events.clear()
        spans.clear()
        writer.submit {
            files.forEach { it.clear() }
            aggregates.clear()
        }
    }

    fun reset() {
        clearHistory()
        crashes.clear()
        update { ObservabilitySettings() }
    }

    override fun close() {
        flush()
        writer.submit { files.forEach { it.close() } }
        writer.close()
    }

    private fun readSettings(): ObservabilitySettings =
        runCatching { GlyphJson.decodeFromString<ObservabilitySettings>(settingsFile!!.readText()) }.getOrDefault(ObservabilitySettings())
}
