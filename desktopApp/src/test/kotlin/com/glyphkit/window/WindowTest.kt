package com.glyphkit.window

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import com.glyphkit.engine.insights.*
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.*
import java.io.File
import kotlin.test.*
import kotlinx.coroutines.*
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/** Draws the real window without a screen. With GLYPHKIT_SHOTS set, it uses a running agent and keeps the pictures. */
@OptIn(InternalComposeUiApi::class)
class WindowTest {
    private val records = LocalObservability(ObservedApp("desktop", "test", "0", 1), null)
    private val shots = System.getenv("GLYPHKIT_SHOTS")?.let(::File)
    private val source: InsightSource = if (shots != null) Agent() else LocalInsights(DashboardBuilder(records), Inspector(records, InspectorSources()))

    private fun draw(name: String, place: Place, clicks: List<Offset> = emptyList(), height: Int = 900): Image {
        val scene = ImageComposeScene(1180, height, Density(1f), Dispatchers.Unconfined) { Window(source, { mapOf("manifest.json" to "{}") }, place) }
        try {
            var time = 0L
            fun settle(frames: Int) = repeat(frames) { scene.render(time); time += 50_000_000; Thread.sleep(25) }
            settle(30)
            for (click in clicks) { scene.sendPointerEvent(PointerEventType.Move, click); scene.sendPointerEvent(PointerEventType.Press, click); scene.sendPointerEvent(PointerEventType.Release, click); settle(20) }
            return scene.render(time).also { image -> shots?.let { File(it, "$name.png").writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
        } finally { scene.close() }
    }

    private fun colours(image: Image): Int { val bitmap = org.jetbrains.skia.Bitmap.makeFromImage(image); return (0 until image.width step 7).flatMap { x -> (0 until image.height step 7).map { y -> bitmap.getColor(x, y) } }.toSet().size }

    @Test fun `every place draws, empty or full`() {
        assertTrue(colours(draw("overview", Place.ANALYTICS)) > 5, "empty")
        if (shots == null) {
            for (i in 1..30) records.analytics.track(if (i % 4 == 0) EventType.BUILD_FAILED else EventType.BUILD_SUCCEEDED, EventContext(integration = "gradle", project = "p${i % 2}"), i * 1000L)
            for (i in 1..9) records.analytics.track(EventType.AGENT_TURN_COMPLETED, EventContext(integration = if (i % 2 == 0) "codex" else "claude-code"), i * 60_000L)
            records.metrics.record(Metric.TRANSPORT_ROUND_TRIP, 5.0); records.performance.sampleMemory(); records.tracer.start("Event received").end()
        }
        // The section chips sit in one row under the title.
        for ((i, x) in listOf(264f, 367f, 449f, 548f).withIndex()) assertTrue(colours(draw("analytics-$i", Place.ANALYTICS, listOf(Offset(x, 90f)), 1500)) > 5)
        assertTrue(colours(draw("inspector", Place.INSPECTOR)) > 5); assertTrue(colours(draw("diagnostics", Place.DIAGNOSTICS)) > 5)
    }

    @Test fun `an agent that isn't there gives no answer instead of an error`() = runBlocking<Unit> {
        val nobody = Agent(File("/nonexistent"), 1); assertNull(nobody.dashboard(TimeRange.TODAY)); assertNull(nobody.page(InspectorQuery(InspectorTab.LOGS))); assertNull(nobody.trace("x"))
        assertEquals("The desktop agent isn't running", nobody.state())
    }

    @Test fun `the menu bar says whether a phone is connected`() = runBlocking<Unit> {
        val home = kotlin.io.path.createTempDirectory("glyphkit").toFile().apply { File(this, "token").writeText("t") }
        var answer = "{}"
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/v1/status") { call -> answer.toByteArray().let { call.sendResponseHeaders(200, it.size.toLong()); call.responseBody.use { out -> out.write(it) } } }
        server.start()
        try {
            val agent = Agent(home, server.address.port)
            assertEquals("No phone connected", agent.state())
            answer = """{"phone":null}"""; assertEquals("No phone connected", agent.state())
            answer = """{"phone":{"model":"A142"}}"""; assertEquals("Phone connected", agent.state())
        } finally { server.stop(0); home.deleteRecursively() }
    }
}
