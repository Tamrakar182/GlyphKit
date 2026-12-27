package np.com.manjultamrakar.glyphkit.observability.diagnostics

import java.io.File
import java.time.Duration
import java.time.Instant
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.CrashReport
import np.com.manjultamrakar.glyphkit.observability.api.CrashReporter
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventContext
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.ExceptionInfo
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.Metric
import np.com.manjultamrakar.glyphkit.observability.storage.RingBuffer
import np.com.manjultamrakar.glyphkit.observability.storage.writeAtomically

class LocalCrashReporter internal constructor(private val owner: LocalObservability) : CrashReporter {
    private val directory = owner.directory?.let { File(it, "crashes") }
    private val marker = owner.directory?.let { File(it, "last-crash-unseen") }
    private val breadcrumbs = RingBuffer<String>(40)
    private val inMemory = RingBuffer<CrashReport>(50)

    override fun breadcrumb(message: String) = breadcrumbs.add("${Instant.now()} ${owner.redaction.text(message)}")

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val _ = runCatching {
                save(report(error, "thread ${thread.name}", fatal = true))
                marker?.writeText(Instant.now().toString())
                owner.flush(700)
            }
            if (previous != null) {
                previous.uncaughtException(thread, error)
            } else {
                System.err.print("Exception in thread \"${thread.name}\" ")
                error.printStackTrace()
            }
        }
    }

    fun reportRecovery(): Boolean {
        val file = marker ?: return false
        if (!file.exists()) return false
        file.delete()
        owner.analytics.track(EventType.APP_CRASH_RECOVERED, errorCode = ErrorCode.UNCAUGHT_EXCEPTION, properties = mapOf("reason" to "uncaught exception"))
        return true
    }

    override fun reportNonFatal(error: Throwable, where: String, context: EventContext) {
        val _ = runCatching {
            val report = report(error, where, fatal = false).copy(traceId = context.trace?.traceId)
            inMemory.add(report)
            owner.writer.submit { save(report) }
            owner.metrics.count(Metric.APP_CRASHES, label = "handled")
            owner.logger("crashes").error("FAILURE_HANDLED", "$where failed: ${error.message}", ErrorCode.INTERNAL, error, context)
        }
    }

    private fun report(error: Throwable, where: String, fatal: Boolean) = CrashReport(
        id = Ids.shortId(),
        timestamp = Instant.now(),
        node = owner.app.node,
        component = owner.app.component,
        fatal = fatal,
        where = where,
        exception = owner.redaction.exception(ExceptionInfo.of(error, frames = 60)),
        breadcrumbs = breadcrumbs.snapshot(),
        appVersion = owner.app.version,
    )

    fun add(report: CrashReport) {
        inMemory.add(report)
        owner.writer.submit { save(report) }
    }

    private fun save(report: CrashReport) {
        if (report.fatal) owner.metrics.count(Metric.APP_CRASHES, label = "fatal")
        directory?.let { writeAtomically(File(it, "${report.timestamp.toEpochMilli()}-${report.id}.json"), GlyphJson.encodeToString(report)) }
        owner.remote.crash(report)
    }

    fun list(): List<CrashReport> {
        val stored = directory?.listFiles { file -> file.extension == "json" }.orEmpty()
            .sortedByDescending { it.name }.take(200)
            .mapNotNull { runCatching { GlyphJson.decodeFromString<CrashReport>(it.readText()) }.getOrNull() }
        return (inMemory.snapshot() + stored).distinctBy { it.id }.sortedByDescending { it.timestamp }
    }

    internal fun prune() {
        val cutoff = System.currentTimeMillis() - Duration.ofDays(owner.settings.crashDays.toLong()).toMillis()
        directory?.listFiles().orEmpty().filter { it.lastModified() < cutoff }.forEach { it.delete() }
    }

    fun clear() {
        inMemory.clear()
        marker?.delete()
        directory?.listFiles { file -> file.extension == "json" }.orEmpty().forEach { it.delete() }
    }
}
