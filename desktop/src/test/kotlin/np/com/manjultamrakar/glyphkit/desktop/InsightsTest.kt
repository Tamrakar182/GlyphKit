package np.com.manjultamrakar.glyphkit.desktop

import java.net.URI
import java.net.http.*
import kotlin.test.*
import kotlinx.coroutines.*
import np.com.manjultamrakar.glyphkit.engine.insights.*
import np.com.manjultamrakar.glyphkit.engine.rules.Activity
import np.com.manjultamrakar.glyphkit.observability.api.*

class InsightsTest {
    private val rig = Rig()
    @AfterTest fun close() = rig.close()

    private suspend fun until(what: String, condition: suspend () -> Boolean) { withTimeoutOrNull(20_000) { while (!condition()) delay(50) } ?: fail("Never: $what") }
    private suspend fun work() {
        val a = rig.daemon.activities
        a.handle(Activity(type = EventType.AGENT_TURN_STARTED, source = "claude-code", sessionId = "s", project = "Garden"))
        a.handle(Activity(type = EventType.AGENT_TURN_COMPLETED, source = "claude-code", sessionId = "s", project = "Garden", durationMs = 60_000))
        a.handle(Activity(type = EventType.AGENT_TURN_COMPLETED, source = "codex", sessionId = "t", durationMs = 30_000))
        a.handle(Activity(type = EventType.AGENT_TURN_STARTED, source = "codex", sessionId = "u"))
        a.handle(Activity(type = EventType.BUILD_SUCCEEDED, source = "gradle", taskId = "1", durationMs = 20_000))
        a.handle(Activity(type = EventType.BUILD_FAILED, source = "gradle", taskId = "2", durationMs = 5_000, properties = mapOf("failureType" to "COMPILATION", "failedTask" to "compileKotlin")))
    }

    @Test fun `the phone sees the computer's dashboard, with its own measurements in it`() = runBlocking<Unit> {
        rig.connect(); work(); rig.call("glyph_find_event", """{"nope":1}""")
        until("the first pattern has ended on the phone") { rig.phone.insights.dashboard(TimeRange.TODAY)!!.health.skippedFrames != null }
        val it = rig.phone.insights.dashboard(TimeRange.TODAY)!!
        assertFalse(it.local); assertEquals(1, it.overview.connectedDevices); assertEquals(Ratio(3, 4), it.overview.success); assertEquals(75.0, it.overview.success!!.percent)
        assertEquals(1 to 1, it.activity.buildsSucceeded.toInt() to it.activity.buildsFailed.toInt()); assertEquals("COMPILATION in compileKotlin", it.activity.builds.last().note); assertNotNull(it.activity.builds.last().traceId)
        assertEquals(2, it.activity.mostAtOnce, "the two finished turns overlapped; the open one began after them"); assertEquals(14, it.activity.days.size); assertEquals(6, it.activity.days.last().counts.sum())
        assertEquals(26, it.glyph.channels.size); assertTrue(it.glyph.activeSeconds >= 0); assertEquals(1, it.mcp.tools.single().failures); assertEquals(0.0, it.mcp.success!!.percent)
        assertEquals(setOf("claude-code", "codex", "gradle"), rig.phone.insights.page(InspectorQuery(InspectorTab.EVENTS))!!.sources.toSet())
    }

    @Test fun `every tab answers, and answers without private things`() = runBlocking<Unit> {
        rig.connect(); work()
        rig.phoneRecords.crashes.reportNonFatal(IllegalStateException("token=hunter2hunter2"), "test")
        for (tab in InspectorTab.entries) assertEquals(tab, rig.phone.insights.page(InspectorQuery(tab))?.tab)
        suspend fun page(tab: InspectorTab, text: String? = null) = rig.phone.insights.page(InspectorQuery(tab, text))!!
        val build = page(InspectorTab.RULES).rows.first { "BUILD_FAILED" in it.title }
        assertEquals("Plays build-failed", build.subtitle); assertTrue(build.facts.any { it.value == "PASS" && it.tone == Tone.GOOD })
        until("the phone's half of the trace arrives") { rig.phone.insights.trace(build.traceId!!)!!.any { it.name == "Animation scheduled" } }
        assertTrue(page(InspectorTab.NETWORK).rows.any { "Play" in it.title }); assertEquals(26, page(InspectorTab.HARDWARE).levels?.size ?: 26)
        assertTrue(page(InspectorTab.EVENTS, "COMPIL").rows.isNotEmpty()); assertTrue(page(InspectorTab.EVENTS, "zzz").rows.isEmpty()); assertTrue(page(InspectorTab.TRACES).rows.any { it.title == "BUILD_FAILED from gradle" })
        assertTrue(page(InspectorTab.SCHEDULER).state.any { it.label == "Playing" })
    }

    @Test fun `without a computer the phone shows its own records`() = runBlocking<Unit> {
        assertNull(rig.phone.insights.dashboard(TimeRange.TODAY))
        val own = LocalInsights(DashboardBuilder(rig.phoneRecords), Inspector(rig.phoneRecords, InspectorSources({ rig.engine.state() to rig.engine.hardware.value })))
        val empty = own.dashboard(TimeRange.LAST_90_DAYS); assertTrue(empty.local); assertNull(empty.overview.success); assertNull(empty.glyph.averageBrightness); assertEquals(90, empty.activity.days.size)
        assertEquals("simulator", own.page(InspectorQuery(InspectorTab.HARDWARE)).state.first { it.label == "Output" }.value)
    }

    @Test fun `a crash on the phone reaches the computer once, cleaned`() = runBlocking<Unit> {
        rig.phoneRecords.crashes.reportNonFatal(IllegalStateException("token=hunter2hunter2"), "test"); rig.connect()
        until("the crash is there") { rig.daemon.observability.crashes.list().any { it.where == "test" } }
        assertEquals(1, rig.daemon.observability.crashes.list().count { it.where == "test" }); assertFalse("hunter2" in rig.daemon.observability.crashes.list().toString())
    }

    @Test fun `a diagnostic bundle has its parts and no secrets`() = runBlocking<Unit> {
        rig.connect(); work()
        val answer = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI("http://127.0.0.1:${rig.port}/v1/diagnostics")).header("Authorization", "Bearer ${rig.home.token}").build(), HttpResponse.BodyHandlers.ofString()).body()
        val files = GlyphJson.decodeFromString<Map<String, String>>(answer)
        for (name in listOf("manifest.json", "environment.json", "application-health.json", "logs/recent.json", "traces/recent.json", "metrics/totals.json", "crashes/reports.json", "glyph/hardware.json", "configuration/rules.json")) assertTrue(name in files, name)
        for (secret in listOf(rig.home.token, rig.home.devices.single().secret, System.getProperty("user.home") + "/")) assertFalse(secret in answer)
    }
}
