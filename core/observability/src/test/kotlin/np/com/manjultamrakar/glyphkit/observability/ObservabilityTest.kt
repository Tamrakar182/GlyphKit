package np.com.manjultamrakar.glyphkit.observability

import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipFile
import kotlin.test.*
import np.com.manjultamrakar.glyphkit.observability.api.*
import np.com.manjultamrakar.glyphkit.observability.diagnostics.DiagnosticExporter
import np.com.manjultamrakar.glyphkit.observability.exporters.OtlpTraceExporter
import np.com.manjultamrakar.glyphkit.observability.exporters.RemoteExporter
import np.com.manjultamrakar.glyphkit.observability.inspector.EventFilter
import np.com.manjultamrakar.glyphkit.observability.inspector.LogFilter
import np.com.manjultamrakar.glyphkit.observability.inspector.Queries
import np.com.manjultamrakar.glyphkit.observability.metrics.AggregateStore

class ObservabilityTest {
    private val directory: File = Files.createTempDirectory("glyphkit-observability").toFile()
    private val app = ObservedApp("desktop", "daemon", "0.1.0", 1)
    private fun open() = LocalObservability(app, directory)

    @AfterTest fun cleanUp() { directory.deleteRecursively() }

    @Test fun `records survive a restart`() {
        open().use { o ->
            val span = o.tracer.start("Event received")
            o.logger("rules").info("RULE_MATCHED", "matched", EventContext(trace = span.context))
            o.analytics.track(EventType.BUILD_SUCCEEDED, EventContext(span.context, integration = "gradle"), durationMs = 4200)
            span.end()
        }
        open().use { o ->
            assertTrue(o.flush())
            val q = Queries(o)
            val event = q.events(EventFilter(types = setOf(EventType.BUILD_SUCCEEDED))).single()
            assertEquals(4200, event.durationMs)
            assertEquals("Event received", q.trace(event.traceId!!).single().name)
            assertEquals("RULE_MATCHED", q.logs(LogFilter(traceId = event.traceId)).single().event)
            for (range in TimeRange.entries) assertEquals(1, o.aggregates.total("EVENT:BUILD_SUCCEEDED", TimeWindow.of(range)).count, "$range")
        }
    }

    @Test fun `private values never reach the disk`() {
        val secrets = listOf("hunter2hunter2", "sk-ant-abcdefghijklmnop1234", "/Users/someone/secret-project/Main.kt", "person@example.com", "rm -rf build")
        open().use { o ->
            o.logger("x").error("E", "password=${secrets[0]} key ${secrets[1]} at ${secrets[2]}", ErrorCode.INTERNAL,
                IllegalStateException("mail ${secrets[3]}"), attributes = mapOf("command" to secrets[4]))
            o.tracer.start("s", attributes = mapOf("prompt" to secrets[0], "note" to secrets[2])).end(SpanStatus.ERROR, error = secrets[1])
            o.analytics.track(EventType.BUILD_FAILED, properties = mapOf("tasks" to secrets[2], "notInRegistry" to "x"))
            o.crashes.reportNonFatal(RuntimeException(secrets[2]), "test")
        }
        val stored = directory.walk().filter { it.isFile }.joinToString("\n") { it.readText() }
        assertTrue(stored.contains("RULE").not() && stored.contains("BUILD_FAILED"))
        for (secret in secrets) assertFalse(stored.contains(secret), "leaked: $secret")
        assertFalse(stored.contains("notInRegistry"))
    }

    @Test fun `trace ids are not mistaken for secrets`() {
        val id = Ids.traceId()
        assertEquals("trace $id", DefaultRedaction.text("trace $id"))
    }

    @Test fun `child spans keep the trace and come after their parent`() = open().use { o ->
        val root = o.tracer.start("root")
        val child = o.tracer.start("child", TraceContext.parse(root.context.toTraceparent()))
        child.end(); child.end(SpanStatus.ERROR); root.end()
        val spans = Queries(o).trace(root.context.traceId)
        assertEquals(listOf("root", "child"), spans.map { it.name })
        assertEquals(SpanStatus.OK, spans[1].status)
        assertNull(TraceContext.parse("nonsense"))
    }

    @Test fun `disabled analytics records nothing`() = open().use { o ->
        o.update { it.copy(analyticsEnabled = false) }
        o.analytics.track(EventType.APP_STARTED)
        assertTrue(o.events.snapshot().isEmpty())
    }

    @Test fun `nothing is sent without the matching consent`() = open().use { o ->
        val sent = CopyOnWriteArrayList<String>()
        o.remote.install(object : RemoteExporter {
            override val name = "test"
            override fun span(record: SpanRecord) { sent += "span" }
            override fun event(event: AnalyticsEvent) { sent += "event" }
        })
        o.analytics.track(EventType.APP_STARTED); o.tracer.start("a").end()
        Thread.sleep(100); assertTrue(sent.isEmpty())
        o.update { it.copy(consents = setOf(ConsentCategory.PERFORMANCE_DIAGNOSTICS)) }
        o.analytics.track(EventType.APP_STARTED); o.tracer.start("b").end()
        Thread.sleep(200); assertEquals(listOf("span"), sent.toList())
    }

    @Test fun `bundle can be inspected and holds the documented files`() = open().use { o ->
        o.logger("x").info("A", "hello")
        val bundle = DiagnosticExporter(o).collect(mapOf("os" to "macOS"), mapOf("glyph/hardware.json" to """{"token":"abc12345","at":"/Users/me/x"}"""))
        assertFalse(bundle.files.getValue("glyph/hardware.json").let { "abc12345" in it || "/Users/me" in it })
        val zip = bundle.writeTo(File(directory, "out.zip"))
        val names = ZipFile(zip).use { file -> file.entries().toList().map { it.name } }
        assertTrue(names.containsAll(listOf("manifest.json", "environment.json", "application-health.json", "configuration-redacted.json", "logs/recent.json")))
    }

    @Test fun `percentiles are close and hours follow zones with odd offsets`() {
        val zone = ZoneId.of("Asia/Kathmandu")
        val store = AggregateStore(null, zone)
        val now = Instant.parse("2026-12-24T18:20:00Z")
        for (i in 1..1000) store.add("m", "", i.toDouble(), true, now)
        store.add("m", "", 5e6, true, now.minusSeconds(600))
        val total = store.total("m", TimeWindow.of(TimeRange.TODAY, now, zone))
        assertEquals(1000, total.count)
        assertEquals(950.0, total.percentile(0.95), 95.0)
    }

    @Test fun `a full queue drops records instead of blocking`() = open().use { o ->
        val started = System.nanoTime()
        repeat(60_000) { o.logger("flood").debug("F", "line $it") }
        assertTrue((System.nanoTime() - started) / 1e9 < 20)
        assertEquals(10_000, o.logs.snapshot().size)
    }

    @Test fun `crash is saved and still reaches the platform handler`() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        try {
            var passedOn: Throwable? = null
            Thread.setDefaultUncaughtExceptionHandler { _, e -> passedOn = e }
            open().use { o ->
                o.crashes.install(); o.crashes.breadcrumb("opened the studio")
                Thread { error("boom") }.apply { start(); join() }
                assertEquals("boom", passedOn?.message)
                val crash = o.crashes.list().single()
                assertTrue(crash.fatal && crash.breadcrumbs.any { "opened the studio" in it })
            }
            open().use { o -> assertTrue(o.crashes.reportRecovery()); assertFalse(o.crashes.reportRecovery()) }
        } finally { Thread.setDefaultUncaughtExceptionHandler(before) }
    }

    @Test fun `OTLP spans carry nanosecond text times`() {
        val record = open().use { o -> o.tracer.start("x").end(); o.spans.snapshot().single() }
        val json = OtlpTraceExporter("http://localhost:4318/").encode(record).toString()
        assertTrue(Regex(""""startTimeUnixNano":"\d{19}"""").containsMatchIn(json), json)
    }
}
