package np.com.manjultamrakar.glyphkit.desktop

import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import np.com.manjultamrakar.glyphkit.desktop.integrations.*
import np.com.manjultamrakar.glyphkit.engine.insights.SessionState
import np.com.manjultamrakar.glyphkit.observability.api.*

class IntegrationsTest {
    private val rig = Rig()
    private val projects = Projects(rig.home)
    private val waits = mutableListOf<Long>()
    private val integrations = Integrations(projects) { _, _, ms -> waits += ms }
    private val start = Instant.parse("2026-12-25T10:00:00Z")
    @AfterTest fun close() = rig.close()

    private fun hook(event: String, second: Long, vararg more: Pair<String, String>, source: String = "claude-code") =
        integrations.translate(source, buildJsonObject {
            put("session_id", "s-1"); put("cwd", "/Users/someone/secret-client/app"); put("transcript_path", "/Users/someone/.claude/x.jsonl"); put("hook_event_name", event)
            for ((key, value) in more) put(key, value.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(value))
        }.toString(), start.plusSeconds(second)).singleOrNull()

    @Test fun `a turn has a start, an end and a length, and nothing private`() {
        val first = hook("UserPromptSubmit", 0, "prompt_id" to "p-1", "prompt" to "my hidden plan")!!
        assertEquals(EventType.AGENT_TURN_STARTED, first.type); assertNull(hook("UserPromptSubmit", 0, "prompt_id" to "p-1"), "the same prompt from a second hook")
        val end = hook("Stop", 42, "last_assistant_message" to "my hidden answer")!!
        assertEquals(EventType.AGENT_TURN_COMPLETED to 42_000L, end.type to end.durationMs); assertEquals(first.subject, end.subject)
        assertNull(hook("Stop", 43), "a turn ends once")
        for (activity in listOf(first, end)) GlyphJson.encodeToString(activity).let { assertFalse("hidden" in it || "someone" in it || "secret-client" in it, it) }
        assertTrue(first.project!!.matches(Regex("project-[0-9a-f]{6}")))
    }

    @Test fun `every other agent event finds its meaning`() {
        assertEquals(EventType.AGENT_SESSION_STARTED, hook("SessionStart", 0, "source" to "startup")?.type); assertNull(hook("SessionStart", 1, "source" to "compact"))
        hook("UserPromptSubmit", 2, "turn_id" to "t")
        assertEquals(EventType.AGENT_APPROVAL_REQUESTED, hook("PermissionRequest", 5, "tool_name" to "Bash")?.type); assertNull(hook("PermissionRequest", 6, "tool_name" to "Bash"), "the same question twice")
        hook("PostToolUse", 25, "duration_ms" to "4000"); hook("PostToolUse", 30); assertEquals(listOf(16_000L), waits)
        assertEquals(EventType.AGENT_INPUT_REQUIRED, hook("PermissionRequest", 31, "tool_name" to "AskUserQuestion")?.type)
        assertEquals("a1", hook("SubagentStart", 32, "agent_id" to "a1")?.taskId); assertEquals(EventType.AGENT_SUBAGENT_COMPLETED, hook("SubagentStop", 33, "agent_id" to "a1")?.type)
        assertEquals(EventType.AGENT_TURN_INTERRUPTED, hook("Interrupt", 34)?.type)
        hook("UserPromptSubmit", 40, "turn_id" to "u"); assertEquals("rate_limit", hook("StopFailure", 41, "error" to "rate_limit")?.properties?.get("reason"))
        assertNull(hook("Notification", 42, "notification_type" to "permission_prompt"), "already known from the request itself")
        assertEquals(60_000L, hook("SessionEnd", 60)?.durationMs); assertNull(hook("SomethingNew", 61))
        assertEquals(EventType.AGENT_TURN_COMPLETED, hook("Stop", 70)?.type, "GlyphKit may have started in the middle of a turn")
    }

    @Test fun `builds carry their outcome, tests and kind of failure`() {
        fun build(fields: String) = integrations.translate("gradle", """{"build":"b1","root":"/tmp/x","startedBy":"android-studio",$fields}""")
        assertEquals(EventType.BUILD_STARTED, build(""""event":"started"""").single().type)
        val failed = build(""""event":"failed","durationMs":15000,"tasks":9,"testsPassed":3,"testsFailed":2,"testsSkipped":1,"failureType":"TEST","failedTask":"testDebugUnitTest"""")
        assertEquals(listOf(EventType.TEST_FAILED, EventType.BUILD_FAILED), failed.map { it.type }); assertEquals("TEST" to "android-studio", failed.last().properties.let { it["failureType"] to it["startedBy"] })
        assertEquals(listOf(EventType.INSTALL_COMPLETED, EventType.BUILD_SUCCEEDED), build(""""event":"succeeded","durationMs":1,"installed":true""").map { it.type })
        assertFailsWith<Refusal> { integrations.translate("nope", "{}") }; assertFailsWith<Refusal> { integrations.translate("codex", "[]") }
    }

    @Test fun `a subfolder is the same project and a chosen name wins`() {
        val root = Files.createTempDirectory("project").toFile(); File(root, ".git").mkdir(); val inner = File(root, "a/b").apply { mkdirs() }
        assertEquals(projects.alias(root.path), projects.alias(inner.path)); assertNotEquals(projects.alias(root.path), projects.alias(root.parent))
        assertEquals("Garden app", projects.name(ProjectBody(inner.path, "Garden app")).name); assertEquals("Garden app", Projects(Home(rig.directory)).alias(root.path)); root.deleteRecursively()
    }

    @DisabledOnOs(OS.WINDOWS)
    @Test fun `the hook script plays the lights, ends them and never says a word`() = runBlocking<Unit> {
        rig.connect()
        fun run(event: String, port: Int = rig.port, home: String = rig.directory.path) {
            val process = ProcessBuilder("sh", "src/dist/bin/glyphkit-hook", "codex").redirectErrorStream(true).apply { environment() += mapOf("GLYPHKIT_HOME" to home, "GLYPHKIT_PORT" to "$port") }.start()
            process.outputStream.use { it.write("""{"session_id":"z","turn_id":"t1","hook_event_name":"$event","cwd":"/tmp","prompt":"hunter2hunter2"}""".toByteArray()) }
            assertTrue(process.waitFor(5, TimeUnit.SECONDS)); assertEquals(0 to "", process.exitValue() to process.inputStream.bufferedReader().readText())
        }
        run("UserPromptSubmit")
        withTimeout(5_000) { while (rig.engine.state().playing?.patternId != "agent-activity") delay(20) }
        assertEquals(SessionState.WORKING, rig.daemon.activities.sessions().single().state)
        run("Interrupt")
        withTimeout(5_000) { while (rig.engine.state().playing != null) delay(20) }
        run("Stop", port = 1); run("Stop", home = "/nonexistent")
        rig.daemon.observability.flush()
        assertFalse(rig.directory.walk().filter { it.isFile }.any { "hunter2" in it.readText() })
    }

    @Test fun `Antigravity's model calls become whole turns`() {
        fun send(event: String, second: Long, more: String = "", id: String = "c-1") = integrations.translate("antigravity", """{"hookEventName":"$event","conversationId":"$id","rootConversationId":"c-1","cwd":"","workspacePaths":["/Users/someone/secret-client"],"lastUserInput":"my hidden plan"$more}""", start.plusSeconds(second)).singleOrNull()
        assertEquals(EventType.AGENT_SESSION_STARTED, send("SessionStart", 0)?.type)
        val first = send("PreInvocation", 1, ""","invocationNum":0""")!!
        assertEquals(EventType.AGENT_TURN_STARTED, first.type); assertNull(send("PreInvocation", 5, ""","invocationNum":1"""), "the same turn goes on")
        GlyphJson.encodeToString(first).let { assertFalse("hidden" in it || "secret-client" in it, it) }; assertNotNull(first.project)
        assertEquals(EventType.AGENT_SUBAGENT_STARTED, send("PreInvocation", 6, id = "c-2")?.type); assertNull(send("PreInvocation", 7, id = "c-2")); assertEquals(EventType.AGENT_SUBAGENT_COMPLETED, send("Stop", 8, id = "c-2")?.type)
        assertEquals(EventType.AGENT_INPUT_REQUIRED, send("PreToolUse", 10, ""","toolCall":{"id":"t","name":"ask_question"}""")?.type); assertNull(send("PreToolUse", 10, ""","toolCall":{"id":"u","name":"run_command"}"""))
        send("PostToolUse", 25, ""","toolCall":{"id":"t","name":"ask_question"}"""); assertEquals(listOf(15_000L), waits)
        val end = send("Stop", 41, ""","terminationReason":"NO_TOOL_CALL"""")!!; assertEquals(EventType.AGENT_TURN_COMPLETED to 40_000L, end.type to end.durationMs)
        send("PreInvocation", 50, ""","invocationNum":7"""); assertEquals(EventType.AGENT_TURN_INTERRUPTED, send("Stop", 51, ""","terminationReason":"USER_CANCELED"""")?.type)
        send("PreInvocation", 60, ""","invocationNum":0"""); assertEquals("error", send("Stop", 61, ""","terminationReason":"ERROR"""")?.properties?.get("reason"))
    }

    @DisabledOnOs(OS.WINDOWS)
    @Test fun `Antigravity gets the empty answer it waits for at once`() {
        val process = ProcessBuilder("sh", "src/dist/bin/glyphkit-hook", "antigravity").redirectErrorStream(true).apply { environment() += mapOf("GLYPHKIT_HOME" to rig.directory.path, "GLYPHKIT_PORT" to "${rig.port}") }.start()
        process.outputStream.use { it.write("""{"hookEventName":"PreInvocation","conversationId":"c-9","rootConversationId":"c-9"}""".toByteArray()) }
        assertEquals("{}\n", process.inputStream.bufferedReader().readText()); assertTrue(process.waitFor(5, TimeUnit.SECONDS)); assertEquals(0, process.exitValue())
        runBlocking { withTimeout(5_000) { while (rig.daemon.activities.sessions().none { it.source == "antigravity" }) delay(20) } }
    }
}
