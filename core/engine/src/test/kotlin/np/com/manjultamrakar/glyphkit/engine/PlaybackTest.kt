package np.com.manjultamrakar.glyphkit.engine

import java.time.ZonedDateTime
import kotlin.test.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import np.com.manjultamrakar.glyphkit.engine.playback.*
import np.com.manjultamrakar.glyphkit.glyphscript.*
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.*
import np.com.manjultamrakar.glyphkit.observability.inspector.Queries

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackTest {
    private val o = LocalObservability(ObservedApp("phone", "android", "0.1.0", 1), null)
    private val lights = SimulatedGlyph()
    private val reports = mutableListOf<PlaybackReport>()
    private var time = ZonedDateTime.parse("2026-12-24T12:00:00+05:45")

    @AfterTest fun close() = o.close()

    private fun script(id: String) = BuiltInPatterns.byId.getValue(id)
    private fun hold(ms: Int = 1000, repeat: Int = 1, id: String = "hold") =
        GlyphScript(id = id, name = id, durationMs = ms, repeatCount = repeat, tracks = listOf(Track("ARC", Effect.HOLD)))

    private fun run(settings: PlaybackSettings = PlaybackSettings(), test: suspend TestScope.(GlyphEngine) -> Unit) = runTest {
        val engine = GlyphEngine(o, lights, DeviceProfile.PHONE_2A, CoroutineScope(backgroundScope.coroutineContext), settings,
            nanos = { testScheduler.currentTime * 1_000_000 }, clock = { time }, onReport = { reports += it })
        engine.start()
        test(engine)
    }

    private fun ends() = reports.filter { it.ended != null }.map { it.patternId to it.ended }

    @Test fun `plays to the end, turns the lights off and leaves one trace`() = run { engine ->
        val root = o.tracer.start("root")
        assertTrue(engine.submit(PlayRequest(script = script("all-done"), trace = root.context)).scheduled)
        advanceTimeBy(1_000); assertTrue(lights.isOpen); assertTrue(engine.frame.value.any { it > 0 })
        advanceTimeBy(1_500); assertFalse(lights.isOpen); assertTrue(engine.frame.value.all { it == 0f })
        assertEquals(listOf(Stage.SCHEDULED, Stage.FRAME_SUBMITTED, Stage.SDK_SUCCEEDED), reports.map { it.stage })
        val names = Queries(o).trace(root.context.traceId).map { it.name }
        assertEquals(setOf("Animation scheduled", "Animation played", "Glyph session opened", "First frame submitted"), names.toSet())
    }

    @Test fun `unchanged frames are not sent again`() = run { engine ->
        engine.submit(PlayRequest(script = hold()))
        advanceTimeBy(2_000)
        assertEquals(1, lights.frames.size)
        assertEquals(4000, lights.frames.single()[0])
    }

    @Test fun `frame rate stays at or under the limit`() = run { engine ->
        engine.submit(PlayRequest(script = script("slow-orbit")))
        advanceTimeBy(5_000)
        assertTrue(lights.frames.size in 280..301, "${lights.frames.size}")
        engine.stopAll()
    }

    @Test fun `an urgent short pattern interrupts a repeating one, which carries on`() = run { engine ->
        engine.submit(PlayRequest(script = script("agent-activity"), priority = Priority.LOW, key = "turn"))
        advanceTimeBy(1_000)
        engine.submit(PlayRequest(script = hold(500, id = "alert"), priority = Priority.HIGH))
        advanceTimeBy(100); assertEquals("alert", engine.state().playing?.patternId); assertEquals("agent-activity", engine.state().queue.single().patternId)
        advanceTimeBy(600); assertEquals("agent-activity", engine.state().playing?.patternId)
        assertTrue(engine.finish("turn")); advanceTimeBy(50)
        assertNull(engine.state().playing)
        assertEquals(listOf("alert" to EndReason.PLAYED_TO_END, "agent-activity" to EndReason.NO_LONGER_NEEDED), ends())
        assertEquals(1, lights.opens, "the session stays open between patterns")
    }

    @Test fun `equal short patterns take turns and stale ones are dropped`() = run { engine ->
        engine.submit(PlayRequest(script = hold(3000, id = "a")))
        val second = engine.submit(PlayRequest(script = hold(id = "b")))
        engine.submit(PlayRequest(script = hold(id = "late"), maxWaitMs = 1_000))
        assertEquals(1, second.position)
        advanceTimeBy(5_000)
        assertEquals(listOf("a", "b"), ends().map { it.first })
        assertEquals(SuppressionReason.EXPIRED_IN_QUEUE, reports.single { it.patternId == "late" && it.suppressed != null }.suppressed)
    }

    @Test fun `the same key replaces`() = run { engine ->
        engine.submit(PlayRequest(script = hold(repeat = 0, id = "a"), key = "k", priority = Priority.HIGH))
        engine.submit(PlayRequest(script = hold(repeat = 0, id = "b"), key = "k", priority = Priority.LOW))
        advanceTimeBy(50)
        assertEquals("b", engine.state().playing?.patternId); assertTrue(engine.state().queue.isEmpty())
        engine.stopAll()
    }

    @Test fun `stop is immediate and empties the queue`() = run { engine ->
        repeat(3) { engine.submit(PlayRequest(script = hold(5000, id = "p$it"))) }
        advanceTimeBy(100); engine.stopAll(); advanceTimeBy(20)
        assertFalse(lights.isOpen); assertNull(engine.state().playing); assertTrue(engine.state().queue.isEmpty())
    }

    @Test fun `quiet hours hold back everyone but the person at the phone`() = run(PlaybackSettings(quietHours = QuietHours(true, "22:00", "07:00"))) { engine ->
        time = time.withHour(23)
        assertEquals(SuppressionReason.QUIET_HOURS, engine.submit(PlayRequest(script = hold(), origin = Origin.AGENT, priority = Priority.URGENT)).suppressed)
        assertTrue(engine.submit(PlayRequest(script = hold(), origin = Origin.USER)).scheduled)
        time = time.withHour(12)
        assertTrue(engine.submit(PlayRequest(script = hold(repeat = 0, id = "loop"), priority = Priority.HIGH)).scheduled)
        advanceTimeBy(100); time = time.withHour(22); advanceTimeBy(100)
        assertTrue("loop" to EndReason.STOPPED in ends(), "a running pattern stops when quiet hours begin")
    }

    @Test fun `unsafe patterns never reach the lights`() = run { engine ->
        val strobe = GlyphScript(name = "strobe", durationMs = 1000, tracks = listOf(Track("ALL", Effect.PULSE, durationMs = 100, repeatCount = 10)))
        val answer = engine.submit(PlayRequest(script = strobe, origin = Origin.USER))
        assertEquals(ErrorCode.PATTERN_UNSAFE, answer.errorCode); assertNotNull(answer.message)
        advanceTimeBy(500); assertTrue(lights.frames.isEmpty())
    }

    @Test fun `repeating patterns end at the time limit`() = run(PlaybackSettings(SafetySettings(maxContinuousMinutes = 1))) { engine ->
        engine.submit(PlayRequest(script = hold(repeat = 0)))
        advanceTimeBy(61_000)
        assertEquals(EndReason.TIME_LIMIT, ends().single().second)
    }

    @Test fun `recovers when the session is lost`() = run { engine ->
        engine.submit(PlayRequest(script = script("slow-orbit")))
        advanceTimeBy(500); lights.failSubmits = 5; lights.failOpens = 1
        advanceTimeBy(1_000)
        assertTrue(lights.isOpen); assertEquals(2, lights.opens)
        assertEquals(1, engine.hardware.value.reopenAttempts); assertEquals(5, engine.hardware.value.failedFrames)
        engine.stopAll()
    }

    @Test fun `gives up with the error when the lights can't be taken`() = run { engine ->
        lights.failOpens = 100
        engine.submit(PlayRequest(script = hold()))
        advanceTimeBy(5_000)
        val last = reports.last()
        assertEquals(EndReason.HARDWARE_FAILED, last.ended); assertEquals(ErrorCode.SDK_SESSION_FAILED, last.errorCode); assertEquals(Stage.SCHEDULED, last.stage)
    }

    @Test fun `progress changes glide`() = run { engine ->
        engine.submit(PlayRequest(script = script("build-progress"), key = "b", inputs = mapOf(RuntimeInput.TASK_PROGRESS to 0.0)))
        advanceTimeBy(200); val before = engine.frame.value.take(24).sum()
        engine.update("b", mapOf(RuntimeInput.TASK_PROGRESS to 1.0))
        advanceTimeBy(100); val soon = engine.frame.value.take(24).sum()
        advanceTimeBy(3_000); val after = engine.frame.value.take(24).sum()
        assertTrue(before < soon && soon < after * 0.8, "$before $soon $after")
        engine.stopAll()
    }

    @Test fun `lower limits stop what is playing`() = run { engine ->
        engine.submit(PlayRequest(script = hold(repeat = 0)))
        advanceTimeBy(100); engine.update { it.copy(safety = SafetySettings(maxBrightness = 0.2)) }; advanceTimeBy(50)
        assertFalse(lights.isOpen)
        engine.submit(PlayRequest(script = hold())); advanceTimeBy(50)
        assertEquals(800, lights.frames.last()[0])
    }
}
