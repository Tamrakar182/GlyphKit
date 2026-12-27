package np.com.manjultamrakar.glyphkit.engine

import java.time.Instant
import java.time.ZoneId
import kotlin.test.*
import kotlinx.coroutines.test.runTest
import np.com.manjultamrakar.glyphkit.engine.playback.*
import np.com.manjultamrakar.glyphkit.engine.rules.*
import np.com.manjultamrakar.glyphkit.glyphscript.*
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.*
import np.com.manjultamrakar.glyphkit.observability.inspector.Queries

class AutomationTest {
    private val o = LocalObservability(ObservedApp("desktop", "daemon", "0.1.0", 1), null)
    private val calls = mutableListOf<String>()
    private var problem: ErrorCode? = null
    private val dispatcher = object : Dispatcher {
        override suspend fun play(request: PlayRequest) = problem.also { calls += "play ${request.patternId}" }
        override suspend fun finish(key: String, trace: TraceContext?) = problem.also { calls += "finish $key" }
        override suspend fun update(key: String, inputs: Map<RuntimeInput, Double>) = problem.also { calls += "update ${inputs.values.single()}" }
    }
    private val automation = Automation(o, RuleEngine({ DefaultRules.all }), BuiltInPatterns.byId::get, dispatcher)

    @AfterTest fun close() = o.close()

    private fun agent(type: EventType, task: String? = null, ms: Long? = null) = Activity(type = type, source = "claude-code", sessionId = "s1", taskId = task, durationMs = ms)

    @Test fun `every condition is explained, also after the first failure`() {
        val rule = Rule("r", "Long builds", setOf(EventType.BUILD_SUCCEEDED), "build-success", source = "gradle", minDurationMs = 10_000)
        val engine = RuleEngine({ listOf(rule) }, { QuietHours(true, "22:00", "07:00") }, { ZoneId.of("UTC") })
        val result = engine.evaluate(Activity(type = EventType.BUILD_SUCCEEDED, source = "Gradle", durationMs = 4_200), now = Instant.parse("2026-12-24T23:00:00Z")).evaluations.single()
        assertEquals(RuleOutcome.SUPPRESSED_DURATION_THRESHOLD, result.outcome)
        assertEquals(
            listOf("Event is BUILD_SUCCEEDED: PASS", "Source equals gradle: PASS", "Rule is switched on: PASS", "Duration is at least 10 s: FAIL", "Quiet hours inactive: FAIL"),
            result.conditions.map { it.toString() },
        )
        assertEquals("4.2 s", result.conditions[3].actual)
    }

    @Test fun `cooldown is per project`() {
        val rule = Rule("r", "r", setOf(EventType.BUILD_FAILED), "build-failed", cooldownMs = 5_000)
        val engine = RuleEngine({ listOf(rule) })
        val t = Instant.parse("2026-12-24T12:00:00Z")
        fun at(seconds: Long, project: String) = engine.evaluate(Activity(type = EventType.BUILD_FAILED, source = "gradle", project = project), now = t.plusSeconds(seconds)).evaluations.single().outcome
        assertEquals(RuleOutcome.MATCHED, at(0, "a")); assertEquals(RuleOutcome.SUPPRESSED_COOLDOWN, at(3, "a"))
        assertEquals(RuleOutcome.MATCHED, at(3, "b")); assertEquals(RuleOutcome.MATCHED, at(5, "a"))
    }

    @Test fun `the more specific rule wins and the other says why not`() {
        val general = Rule("general", "g", setOf(EventType.BUILD_SUCCEEDED), "a")
        val special = Rule("special", "s", setOf(EventType.BUILD_SUCCEEDED), "b", project = "app")
        val decision = RuleEngine({ listOf(general, special) }).evaluate(Activity(type = EventType.BUILD_SUCCEEDED, source = "gradle", project = "app"))
        assertEquals("special", decision.winner?.id)
        assertEquals(RuleOutcome.OUTRANKED to "special", decision.evaluations.first().let { it.outcome to it.outrankedBy })
    }

    @Test fun `a whole agent turn`() = runTest {
        automation.handle(agent(EventType.AGENT_TURN_STARTED))
        automation.handle(agent(EventType.AGENT_SUBAGENT_STARTED, "x")); automation.handle(agent(EventType.AGENT_SUBAGENT_STARTED, "y"))
        automation.handle(agent(EventType.AGENT_SUBAGENT_COMPLETED, "x"))
        automation.handle(agent(EventType.AGENT_APPROVAL_REQUESTED))
        automation.handle(agent(EventType.AGENT_TURN_COMPLETED, ms = 60_000))
        assertEquals(listOf("play agent-activity", "update 1.0", "update 2.0", "update 1.0", "play needs-you", "finish agent-working:claude-code/s1", "play all-done"), calls)
    }

    @Test fun `the same event twice plays once`() = runTest {
        val event = Activity(type = EventType.BUILD_FAILED, source = "gradle")
        automation.handle(event)
        assertTrue(automation.handle(event).duplicate)
        assertEquals(1, calls.size)
        assertEquals(1, Queries(o).events().count { it.type == EventType.BUILD_FAILED })
    }

    @Test fun `failures end up in the trace`() = runTest {
        problem = ErrorCode.TRANSPORT_NO_DEVICE
        val decision = automation.handle(Activity(type = EventType.BUILD_FAILED, source = "gradle"))
        val spans = Queries(o).trace(decision.traceId!!)
        assertEquals("Event received", spans.first().name); assertEquals(ErrorCode.TRANSPORT_NO_DEVICE, spans.first().errorCode)
        assertTrue(Queries(o).events().any { it.type == EventType.RULE_FAILED })
    }

    @Test fun `default rules use patterns that exist and pass the checks`() {
        for (rule in DefaultRules.all) assertTrue(GlyphScripts.compile(BuiltInPatterns.byId.getValue(rule.patternId)).ok, rule.id)
    }
}
