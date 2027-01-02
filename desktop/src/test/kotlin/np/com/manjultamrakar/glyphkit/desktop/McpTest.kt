package np.com.manjultamrakar.glyphkit.desktop

import java.net.URI
import java.net.http.*
import java.util.Base64
import javax.imageio.ImageIO
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import np.com.manjultamrakar.glyphkit.desktop.mcp.*
import np.com.manjultamrakar.glyphkit.engine.library.*
import np.com.manjultamrakar.glyphkit.engine.playback.*
import np.com.manjultamrakar.glyphkit.engine.rules.Activity
import np.com.manjultamrakar.glyphkit.glyphscript.*
import np.com.manjultamrakar.glyphkit.observability.api.*

class McpTest {
    private val rig = Rig()
    @AfterTest fun close() = rig.close()

    private fun scanner(name: String, ms: Int, tail: Int) = """{"name":"$name","durationMs":$ms,"repeatCount":2,"tracks":[{"target":"ARC","effect":"SCANNER","tailLength":$tail}]}"""
    private val three = """{"scripts":[${scanner("Slow", 3000, 9)},${scanner("Medium", 2200, 6)},${scanner("Fast", 1500, 4)}],"note":"Three scanners"}"""
    private fun event(activity: Activity) {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:${rig.port}/v1/activity")).header("Authorization", "Bearer ${rig.home.token}")
        assertEquals(200, HttpClient.newHttpClient().send(request.POST(HttpRequest.BodyPublishers.ofString(GlyphJson.encodeToString(activity))).build(), HttpResponse.BodyHandlers.ofString()).statusCode())
    }
    private fun ToolAnswer.ok(): JsonElement { assertNull(failure, failure.toString()); return result!! }
    private suspend fun until(what: String, condition: suspend () -> Boolean) { withTimeoutOrNull(6_000) { while (!condition()) delay(30) } ?: fail("Never: $what") }

    @Test fun `every tool the specification names is there, with a schema`() {
        val names = rig.daemon.toolbox.infos.map { it.name }
        val wanted = "health metrics analytics recent_errors logs trace connection_health hardware_health scheduler_state rule_evaluation animation_metrics mcp_metrics crash_summary animation_schema effect_catalog device_geometry".split(" ").map { "glyph_get_$it" } +
            "find_event diagnose_event run_self_test generate_variations validate_pattern compile_pattern render_preview render_contact_sheet compare_patterns analyze_pattern preview_pattern preview_variations refine_pattern save_pattern assign_pattern export_pattern import_pattern".split(" ").map { "glyph_$it" }
        assertEquals(emptySet(), wanted.toSet() - names.toSet()); assertEquals(names.size, names.toSet().size)
    }

    @Test fun `an agent designs, the person chooses, and it plays the next time the agent works`() = runBlocking<Unit> {
        rig.connect()
        val suggested = rig.call("glyph_preview_variations", three).ok().jsonObject
        assertEquals(true, suggested["shownOnPhone"]?.jsonPrimitive?.boolean)
        until("three suggestions on the phone") { rig.phone.library.value.items.size == 3 }
        val pick = rig.phone.library.value.items.first { it.script.name == "Fast" }
        assertEquals("claude-code", pick.author); assertEquals(1, rig.phone.library.value.items.map { it.batch }.toSet().size)
        assertNull(rig.phone.act(LibraryAction.Ask(pick.id, Refinement.LONGER_TRAIL, "a bit more")))
        val feedback = GlyphJson.decodeFromJsonElement<List<FeedbackItem>>(rig.call("glyph_get_preview_feedback").ok()).first { it.patternId == pick.id }
        assertEquals("a bit more", feedback.requests.single().text)
        rig.call("glyph_refine_pattern", """{"patternId":"${pick.id}","changes":["LONGER_TRAIL"]}""").ok()
        until("version 2 on the phone") { rig.phone.library.value.items.first { it.id == pick.id }.current == 2 }
        assertNull(rig.phone.act(LibraryAction.Save(pick.id)))
        assertNull(rig.phone.act(LibraryAction.Assign(pick.id, EventType.AGENT_TURN_STARTED, "claude-code")))
        event(Activity(type = EventType.AGENT_TURN_STARTED, source = "claude-code", sessionId = "s"))
        until("the pattern plays") { rig.engine.state().playing?.patternId == pick.id }
        assertTrue(rig.engine.state().playing!!.repeats, "it goes on while the agent works")
        event(Activity(type = EventType.AGENT_TURN_COMPLETED, source = "claude-code", sessionId = "s", durationMs = 1_000))
        until("it ends with the turn") { rig.engine.state().playing == null }
        event(Activity(type = EventType.AGENT_TURN_STARTED, source = "codex", sessionId = "t"))
        until("other agents keep theirs") { rig.engine.state().playing?.patternId == "agent-activity" }
    }

    @Test fun `diagnosis names the verified cause`() = runBlocking<Unit> {
        suspend fun diagnose(): Diagnosis = GlyphJson.decodeFromJsonElement(rig.call("glyph_diagnose_event", """{"source":"gradle"}""", "codex").ok())
        assertEquals("NOT_FOUND", diagnose().outcome)
        val failed = { ms: Long -> Activity(type = EventType.BUILD_SUCCEEDED, source = "gradle", durationMs = ms) }
        event(failed(4_000)); diagnose().let { assertEquals("SUPPRESSED" to "SUPPRESSED_DURATION_THRESHOLD", it.outcome to it.reason); assertTrue(it.evidence.any { line -> "Duration is at least 10 s: FAIL" in line }) }
        event(failed(20_000)); diagnose().let { assertEquals("FAILED" to "TRANSPORT_NO_DEVICE", it.outcome to it.reason); assertEquals(false, it.transportDelivered) }
        rig.connect()
        rig.engine.update { it.copy(quietHours = QuietHours(true, "00:00", "23:59")) }
        event(failed(20_000)); until("the phone's trace arrives") { diagnose().outcome == "SUPPRESSED" }
        diagnose().let { assertEquals("QUIET_HOURS", it.reason); assertEquals(true, it.transportDelivered); assertEquals(true, it.ruleMatched); assertEquals(false, it.animationScheduled) }
        rig.engine.update { it.copy(quietHours = QuietHours()) }
        event(failed(20_000)); until("it played") { diagnose().outcome == "PLAYED" }
        assertTrue(diagnose().missing.any { "only a person" in it }, "it must not claim that light was seen")
    }

    @Test fun `pictures are real and show light`() = runBlocking<Unit> {
        val calls = listOf(
            "glyph_render_contact_sheet" to """{"patternId":"midnight-comet"}""", "glyph_render_preview" to """{"patternId":"all-done","timesMs":[0,600]}""",
            "glyph_compare_patterns" to """{"patternIds":["midnight-comet","knight-scanner"]}""", "glyph_analyze_pattern" to """{"script":${scanner("x", 2000, 5)}}""",
        )
        for ((tool, arguments) in calls) {
            val answer = rig.call(tool, arguments); answer.ok(); assertTrue(answer.images.isNotEmpty(), tool)
            for (image in answer.images) {
                val picture = ImageIO.read(Base64.getDecoder().decode(image).inputStream())
                assertTrue(picture.width in 200..1600, "$tool ${picture.width}")
            }
            val last = ImageIO.read(Base64.getDecoder().decode(answer.images.first()).inputStream())
            if (tool != "glyph_render_preview") assertTrue((0 until last.width).any { x -> (0 until last.height).any { y -> last.getRGB(x, y) and 0xFF > 142 } }, "$tool is dark")
        }
    }

    @Test fun `mistakes come back with something to act on`() = runBlocking<Unit> {
        suspend fun code(tool: String, arguments: String) = rig.call(tool, arguments).failure?.errorCode
        assertEquals(ErrorCode.MCP_INVALID_ARGUMENTS, code("glyph_find_event", """{"sorce":"gradle"}"""))
        assertEquals(ErrorCode.MCP_INVALID_ARGUMENTS, code("glyph_render_contact_sheet", """{"patternId":"midnight-comet","frameCount":5000}"""))
        assertEquals(ErrorCode.MCP_UNKNOWN_TOOL, code("glyph_nope", "{}")); assertEquals(ErrorCode.PATTERN_NOT_FOUND, code("glyph_export_pattern", """{"patternId":"nope"}"""))
        assertEquals(ErrorCode.TRANSPORT_NO_DEVICE, code("glyph_get_scheduler_state", "{}"))
        val strobe = """{"script":{"name":"x","durationMs":1000,"tracks":[{"effect":"PULSE","durationMs":100,"repeatCount":10}]}}"""
        val failure = rig.call("glyph_save_pattern", strobe).failure!!
        assertEquals(ErrorCode.PATTERN_UNSAFE, failure.errorCode); assertTrue(failure.problems.isNotEmpty()); assertTrue(rig.daemon.library.all().isEmpty())
        val half = """{"scripts":[${scanner("Fine", 2000, 5)},{"name":"Broken","tracks":[]}]}"""
        assertEquals(ErrorCode.PATTERN_INVALID, code("glyph_preview_variations", half)); assertTrue(rig.daemon.library.all().isEmpty(), "nothing is added when one is wrong")
    }

    @Test fun `permissions hold and assigning needs one`() = runBlocking<Unit> {
        val assign = """{"patternId":"slow-orbit","events":["AGENT_TURN_STARTED"],"source":"codex"}"""
        val refused = rig.call("glyph_assign_pattern", assign, "Codex CLI").failure!!
        assertEquals(ErrorCode.MCP_PERMISSION_DENIED, refused.errorCode); assertTrue("glyphkit mcp allow codex-cli ASSIGN" in refused.message)
        rig.home.savePermissions(mapOf("codex-cli" to setOf(Permission.ASSIGN)))
        rig.call("glyph_assign_pattern", assign, "Codex CLI").ok()
        assertEquals(ErrorCode.MCP_PERMISSION_DENIED, rig.call("glyph_get_logs", client = "Codex CLI").failure?.errorCode)
        val endless = rig.call("glyph_assign_pattern", """{"patternId":"slow-orbit","events":["BUILD_FAILED"]}""", "Codex CLI").failure!!
        assertEquals(ErrorCode.RULE_INVALID, endless.errorCode)
    }

    @Test fun `the server answers and ends when its input has already ended`() = runBlocking<Unit> {
        val initialize = """{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"test","version":"1"}}}"""
        repeat(300) { round ->
            val output = java.io.ByteArrayOutputStream()
            withTimeoutOrNull(5_000) { McpServer(emptyList(), { null }, {}).run((initialize + "\n").byteInputStream(), output) } ?: fail("It never ended in round $round")
            assertTrue("serverInfo" in output.toString(), "no answer in round $round")
        }
    }

    @Test fun `an agent is known by name in the old and the new protocol`() = runBlocking<Unit> {
        val info = """{"name":"claude-code","version":"1"}"""
        val old = listOf("""{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":$info}}""", """{"jsonrpc":"2.0","method":"notifications/initialized"}""", """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"glyph_get_health","arguments":{}}}""")
        val meta = """"_meta":{"io.modelcontextprotocol/protocolVersion":"2026-07-28","io.modelcontextprotocol/clientInfo":$info,"io.modelcontextprotocol/clientCapabilities":{}}"""
        val new = listOf("""{"jsonrpc":"2.0","id":"p","method":"server/discover","params":{$meta}}""", """{"jsonrpc":"2.0","id":2,"method":"tools/call","params":{"name":"glyph_get_health","arguments":{},$meta}}""")
        val tools = Rig().use { it.daemon.toolbox.infos }
        for (lines in listOf(old, new)) {
            val caller = CompletableDeferred<String>()
            val changes = java.util.concurrent.CopyOnWriteArrayList<ClientChange>()
            val input = java.io.PipedInputStream()
            val writer = java.io.PipedOutputStream(input)
            val server = launch(Dispatchers.IO) { McpServer(tools, { caller.complete(it.client); null }, { changes += it }).run(input, java.io.ByteArrayOutputStream()) }
            withContext(Dispatchers.IO) { for (line in lines) { writer.write((line + "\n").toByteArray()); writer.flush(); delay(200) } }
            assertEquals("claude-code", withTimeout(5_000) { caller.await() })
            writer.close()
            withTimeout(5_000) { server.join() }
            assertEquals(listOf(ClientChange("claude-code", true), ClientChange("claude-code", false)), changes.toList())
        }
    }

    @Test fun `history can be restored and built-in patterns stay as they are`() = runBlocking<Unit> {
        val library = rig.daemon.library
        val copy = library.revise("midnight-comet", BuiltInPatterns.byId.getValue("midnight-comet").copy(name = "Mine"), "user", "x")
        assertNotEquals("midnight-comet", copy.id); assertEquals("Midnight Comet", library.script("midnight-comet")?.name)
        library.act(LibraryAction.Rename(copy.id, "Other")); library.act(LibraryAction.Restore(copy.id, 1))
        assertEquals("Mine" to 3, library.item(copy.id)!!.let { it.script.name to it.current })
        assertEquals("Mine", Library(rig.home, np.com.manjultamrakar.glyphkit.observability.Observability.None).script(copy.id)?.name, "it survives a restart")
        library.act(LibraryAction.Assign(copy.id, EventType.BUILD_SUCCEEDED))
        assertFailsWith<Refusal> { library.act(LibraryAction.Delete(copy.id)) }
    }

    @Test fun `arguments never reach the records`() = runBlocking<Unit> {
        rig.call("glyph_get_logs", """{"text":"hunter2hunter2"}"""); rig.call("glyph_import_pattern", """{"text":"hunter2hunter2"}""")
        assertTrue(rig.daemon.observability.flush())
        assertFalse(rig.directory.resolve("observability").walk().filter { it.isFile }.any { "hunter2" in it.readText() })
    }
}
