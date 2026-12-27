package np.com.manjultamrakar.glyphkit.desktop

import java.io.File
import java.net.ServerSocket
import java.net.URI
import java.net.http.*
import java.nio.file.Files
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import np.com.manjultamrakar.glyphkit.device.*
import np.com.manjultamrakar.glyphkit.engine.playback.*
import np.com.manjultamrakar.glyphkit.engine.rules.Activity
import np.com.manjultamrakar.glyphkit.glyphscript.DeviceProfile
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.*
import np.com.manjultamrakar.glyphkit.observability.inspector.Queries

class EndToEndTest {
    private val rig = Rig()
    private val home = rig.home
    private val port = rig.port
    private val daemon = rig.daemon
    private val lights = rig.lights
    private val engine = rig.engine
    private val store = rig.store
    private val phone = rig.phone
    private val directory = rig.directory

    @AfterTest fun close() = rig.close()

    private suspend fun connect() = rig.connect()

    private fun http(path: String, body: String? = null, token: String? = home.token, vararg headers: String): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/v1$path"))
        if (token != null) request.header("Authorization", "Bearer $token")
        if (headers.isNotEmpty()) request.headers(*headers)
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body))
        return HttpClient.newHttpClient().send(request.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun play(body: String) = GlyphJson.decodeFromString<PlayResult>(http("/play", body).body())

    private suspend fun trace(id: String, until: String): List<SpanRecord> = withTimeout(8_000) {
        while (true) { val spans = Queries(daemon.observability).trace(id); if (spans.any { it.name == until }) return@withTimeout spans; delay(50) }
        @Suppress("UNREACHABLE_CODE") emptyList()
    }

    @Test fun `play lights the phone and leaves one trace across both devices`() = runBlocking {
        connect()
        val result = play("""{"patternId":"all-done"}""")
        assertEquals(Stage.FRAME_SUBMITTED, result.stage); assertNull(result.errorCode); assertTrue(lights.frames.isNotEmpty())
        val spans = trace(result.traceId, "Animation played")
        assertEquals(setOf("desktop", "phone"), spans.map { it.node }.toSet())
        assertEquals("Play requested", spans.first().name)
        assertTrue(spans.map { it.name }.containsAll(listOf("Device resolved", "Transport message sent", "Message received", "Animation scheduled", "Glyph session opened", "First frame submitted")), spans.map { it.name }.toString())
        val ids = spans.map { it.spanId }.toSet()
        assertEquals(1, spans.count { it.parentSpanId !in ids }, "every step hangs under the first")
    }

    @Test fun `a build event plays through the rules`() = runBlocking {
        connect()
        val body = GlyphJson.encodeToString(Activity(type = EventType.BUILD_FAILED, source = "gradle", project = "app"))
        val decision = GlyphJson.decodeFromString<ActivityResult>(http("/activity", body).body()).decision
        assertEquals("build-failed", decision.winner?.id)
        val names = trace(decision.traceId!!, "First frame submitted").map { it.name }
        assertTrue(names.containsAll(listOf("Event received", "Automation rule evaluated", "Pattern selected")))
    }

    @Test fun `quiet hours on the phone are reported as such`() = runBlocking {
        connect(); engine.update { it.copy(quietHours = QuietHours(true, "00:00", "23:59")) }
        assertEquals(SuppressionReason.QUIET_HOURS, play("""{"patternId":"all-done"}""").suppressed)
        assertTrue(lights.frames.isEmpty())
    }

    @Test fun `stop turns the lights off`() = runBlocking {
        connect(); play("""{"patternId":"slow-orbit"}"""); assertTrue(lights.isOpen)
        assertEquals(200, http("/stop", "").statusCode()); delay(200); assertFalse(lights.isOpen)
    }

    @Test fun `without a phone the reason is clear`() {
        assertEquals(ErrorCode.TRANSPORT_NO_DEVICE, play("""{"patternId":"all-done"}""").errorCode)
        assertEquals(404, http("/play", """{"patternId":"nope"}""").statusCode())
        val unsafe = http("/play", """{"script":{"name":"x","durationMs":1000,"tracks":[{"effect":"PULSE","durationMs":100,"repeatCount":10}]}}""")
        assertEquals(400, unsafe.statusCode()); assertTrue("PATTERN_UNSAFE" in unsafe.body())
        assertEquals(400, http("/play", "nonsense").statusCode())
    }

    @Test fun `strangers are kept out`() = runBlocking<Unit> {
        assertEquals(403, http("/status", token = null).statusCode())
        assertEquals(403, http("/status", token = "wrong").statusCode())
        assertEquals(403, http("/status", null, home.token, "Origin", "https://example.com").statusCode())
        assertEquals(ErrorCode.TRANSPORT_AUTH_FAILED, phone.pair("00000000"), "no pairing window is open")
        store.pairing = Pairing("x", "made-up"); phone.start(); delay(500)
        assertNull(daemon.phones.connection)
    }

    @Test fun `five wrong codes close the window and a code works once`() = runBlocking<Unit> {
        val code = daemon.phones.openPairing()
        val wrong = if (code == "11111111") "22222222" else "11111111"
        repeat(5) { assertEquals(ErrorCode.TRANSPORT_AUTH_FAILED, phone.pair(wrong)) }
        assertEquals(ErrorCode.TRANSPORT_AUTH_FAILED, phone.pair(code))
        val second = daemon.phones.openPairing()
        assertNull(phone.pair(second)); assertEquals(ErrorCode.TRANSPORT_AUTH_FAILED, phone.pair(second))
    }

    @Test fun `the phone comes back after the daemon restarts`() = runBlocking<Unit> {
        connect(); daemon.close()
        withTimeout(5_000) { phone.state.first { it !is ConnectionState.Connected } }
        Daemon(Home(directory), port).start().use { again ->
            withTimeout(15_000) { phone.state.first { it is ConnectionState.Connected } }
            withTimeout(2_000) { while (again.phones.connection == null) delay(10) }
        }
    }
}
