package com.glyphkit.desktop

import com.glyphkit.desktop.integrations.*
import com.glyphkit.engine.insights.SessionState
import com.glyphkit.observability.api.*
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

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

    /** The script itself, as Claude Code or Codex would run it. */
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

    @Test fun `the setup texts are valid and name every hook we read`() {
        for (tool in Setup.names) assertNotNull(Setup.text(tool, File("/opt/glyphkit")))
        val hooks = Json.parseToJsonElement(Setup.text("claude-code", File("/opt/glyphkit"))!!.let { it.substring(it.indexOf("\n{"), it.lastIndexOf("}") + 1) }).jsonObject["hooks"]!!.jsonObject
        assertTrue(hooks.keys.containsAll(listOf("UserPromptSubmit", "Stop", "StopFailure", "PermissionRequest"))); assertNull(Setup.text("vim"))
    }
}
