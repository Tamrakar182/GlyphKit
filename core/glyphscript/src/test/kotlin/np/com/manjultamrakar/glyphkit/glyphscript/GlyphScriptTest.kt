package np.com.manjultamrakar.glyphkit.glyphscript

import kotlin.math.abs
import kotlin.test.*

class GlyphScriptTest {
    private fun one(track: Track, ms: Int = 2400, repeat: Int = 1, brightness: Double = 1.0) =
        GlyphScript(name = "Test", durationMs = ms, repeatCount = repeat, brightness = brightness, tracks = listOf(track))
    private fun compiled(script: GlyphScript) = GlyphScripts.compile(script).let { it.pattern ?: fail(it.problems.toString()) }
    private fun arc(frame: FloatArray) = frame.take(24)
    private fun errors(json: String) = GlyphScripts.compile(json).errors

    private val example = """{"schemaVersion":1,"name":"Midnight Comet","description":"A slow traveling comet with a soft tail","durationMs":2400,"repeatCount":3,"brightness":0.45,
      "tracks":[{"target":"ARC","effect":"COMET","direction":"FORWARD","tailLength":8,"easing":"EASE_IN_OUT","startMs":0,"durationMs":2400},
      {"target":"A","effect":"BREATHE","minimumBrightness":0.05,"maximumBrightness":0.30,"durationMs":2400}]}"""

    @Test fun `the two examples from the specification compile`() {
        assertTrue(GlyphScripts.compile(example).ok, GlyphScripts.compile(example).problems.toString())
        val reactive = """{"name":"Agent Activity","parameters":{"activeAgents":{"type":"NUMBER","minimum":0,"maximum":10,"default":1}},
          "tracks":[{"target":"ARC","effect":"COMET","speedBinding":{"parameter":"activeAgents","inputRange":[1,10],"outputRange":[0.5,2.0]}}]}"""
        assertTrue(GlyphScripts.compile(reactive).ok, GlyphScripts.compile(reactive).problems.toString())
    }

    @Test fun `built-in patterns are valid, safe and round-trip`() {
        for (script in BuiltInPatterns.all) {
            val result = GlyphScripts.compile(GlyphScripts.encode(script))
            assertTrue(result.ok, "${script.id}: ${result.problems}")
            assertEquals(script, result.script)
            assertTrue(result.analysis!!.peakBrightness > 0.2, script.id)
        }
    }

    @Test fun `every effect lights something, stays in range and repeats exactly`() {
        for (effect in Effect.entries) for (direction in Direction.entries) {
            val frames = if (effect == Effect.KEYFRAMES) listOf(Keyframe(0.0, 0.0), Keyframe(0.5, 1.0), Keyframe(1.0, 0.0)) else emptyList()
            val pattern = compiled(one(Track("ARC", effect, direction = direction, keyframes = frames), ms = 4000))
            val samples = (0 until 240).map { pattern.sample(it * 4000.0 / 240) }
            assertTrue(samples.all { frame -> frame.all { it in 0f..1f } }, "$effect")
            assertTrue(samples.maxOf { it.max() } > 0.6f, "$effect never gets bright")
            assertTrue(samples.all { it[24] == 0f && it[25] == 0f }, "$effect leaks out of its target")
            assertContentEquals(samples[77], pattern.sample(77 * 4000.0 / 240))
        }
    }

    @Test fun `comet moves up the arc and leaves`() {
        val pattern = compiled(one(Track("ARC", Effect.COMET, tailLength = 6.0)))
        val heads = listOf(300.0, 900.0, 1500.0).map { time -> arc(pattern.sample(time)).let { it.indexOf(it.max()) } }
        assertEquals(heads.sorted().distinct(), heads)
        assertTrue(arc(pattern.sample(2399.0)).max() < 0.1f)
        assertTrue(pattern.sample(2500.0).all { it == 0f })
    }

    @Test fun `scanner returns with its tail behind it`() {
        val pattern = compiled(one(Track("ARC", Effect.SCANNER, tailLength = 6.0)))
        val out = arc(pattern.sample(600.0)); val back = arc(pattern.sample(1800.0))
        val head = out.indexOf(out.max()); val returning = back.indexOf(back.max())
        assertTrue(abs(head - 11.5) <= 1.5 && abs(returning - 11.5) <= 1.5, "$head $returning")
        assertTrue(out[head - 3] > 0.1f && out[head + 3] == 0f)
        assertTrue(back[returning + 3] > 0.1f && back[returning - 3] == 0f)
    }

    @Test fun `progress lights the matching share`() {
        val pattern = compiled(one(Track("ARC", Effect.PROGRESS, progress = 0.5)))
        assertEquals(List(24) { if (it < 12) 1f else 0f }, arc(pattern.sample(100.0)))
    }

    @Test fun `sequence plays children one after another`() {
        val pattern = compiled(one(Track(arrangement = Arrangement.SEQUENCE, children = listOf(
            Track("A", Effect.HOLD, durationMs = 500), Track("B", Effect.HOLD, durationMs = 500, delayMs = 200))), ms = 1500))
        assertEquals(listOf(1f, 0f), pattern.sample(250.0).let { listOf(it[25], it[24]) })
        assertEquals(listOf(0f, 0f), pattern.sample(600.0).let { listOf(it[25], it[24]) })
        assertEquals(listOf(0f, 1f), pattern.sample(900.0).let { listOf(it[25], it[24]) })
        assertEquals(listOf(0f, 0f), pattern.sample(1300.0).let { listOf(it[25], it[24]) })
    }

    @Test fun `blend modes combine as named`() {
        fun mix(blend: Blend) = compiled(GlyphScript(name = "b", tracks = listOf(
            Track("A", Effect.HOLD, maximumBrightness = 0.6), Track("A", Effect.HOLD, maximumBrightness = 0.5, blend = blend)))).sample(10.0)[25]
        assertEquals(0.5f, mix(Blend.REPLACE), 1e-5f); assertEquals(0.6f, mix(Blend.MAXIMUM), 1e-5f)
        assertEquals(1f, mix(Blend.ADD), 1e-5f); assertEquals(0.3f, mix(Blend.MULTIPLY), 1e-5f); assertEquals(0.55f, mix(Blend.AVERAGE), 1e-5f)
    }

    @Test fun `changing a parameter mid-play does not make the light jump`() {
        val run = compiled(BuiltInPatterns.byId.getValue("agent-activity")).start()
        var before = run.frame(0.0, mapOf("activeAgents" to 1.0)); var biggest = 0f
        for (i in 1..600) {
            val now = run.frame(i * 16.0, mapOf("activeAgents" to if (i < 300) 1.0 else 10.0))
            biggest = maxOf(biggest, now.indices.maxOf { abs(now[it] - before[it]) }); before = now
        }
        assertTrue(biggest < 0.35f, "jumped by $biggest")
    }

    @Test fun `continuous tracks have no seam when the pattern repeats`() {
        val pattern = compiled(one(Track("ARC", Effect.WAVE, speed = 1.3), repeat = 0))
        val a = pattern.sample(2399.0); val b = pattern.sample(2401.0)
        assertTrue(a.indices.all { abs(a[it] - b[it]) < 0.05f })
    }

    @Test fun `strobes are refused with advice`() {
        val strobe = GlyphScripts.compile(one(Track("ALL", Effect.PULSE, durationMs = 120, repeatCount = 0)))
        assertFalse(strobe.ok); assertTrue("Flashes" in strobe.errors.first().message)
        val hidden = GlyphScripts.compile(one(Track("ARC", Effect.ALTERNATING, durationMs = 100, repeatCount = 0)))
        assertFalse(hidden.ok, "opposite blinking cancels out in the average but must still be caught")
        val square = GlyphScripts.compile(one(Track("ALL", Effect.KEYFRAMES, durationMs = 200, repeatCount = 0,
            keyframes = listOf(Keyframe(0.0, 1.0), Keyframe(0.49, 1.0), Keyframe(0.5, 0.0), Keyframe(1.0, 0.0)))))
        assertFalse(square.ok)
    }

    @Test fun `a parameter that could speed a pattern into a strobe is refused`() {
        val script = GlyphScript(name = "x", durationMs = 800, repeatCount = 0, parameters = mapOf("n" to Parameter(minimum = 0.0, maximum = 1.0, default = 0.0)),
            tracks = listOf(Track("ALL", Effect.PULSE, speedBinding = Binding("n", listOf(0.0, 1.0), listOf(1.0, 8.0)))))
        assertFalse(GlyphScripts.compile(script).ok)
    }

    @Test fun `reduced flashing is stricter and brightness is capped`() {
        val script = one(Track("ALL", Effect.PULSE, durationMs = 500, repeatCount = 0))
        assertTrue(GlyphScripts.compile(script).ok)
        assertFalse(GlyphScripts.compile(script, safety = SafetySettings(reducedFlashing = true)).ok)
        val capped = GlyphScripts.compile(one(Track("ALL", Effect.HOLD)), safety = SafetySettings(maxBrightness = 0.3))
        assertEquals(0.3f, capped.pattern!!.sample(5.0).max(), 1e-5f)
    }

    @Test fun `mistakes get a path and a usable message`() {
        assertTrue("tial" in errors("""{"name":"x","tracks":[{"effect":"COMET","tial":3}]}""").single().message)
        assertEquals("tracks[0].target", errors("""{"name":"x","tracks":[{"effect":"HOLD","target":"D9"}]}""").single().path)
        assertEquals("tracks[0].expressions.speed", errors("""{"name":"x","tracks":[{"effect":"HOLD","expressions":{"speed":"nope*2"}}]}""").single().path)
        assertTrue(errors("not json").isNotEmpty()); assertTrue(errors("[]").isNotEmpty()); assertTrue(errors("""{"name":"x","tracks":[]}""").isNotEmpty())
        assertTrue("64 KB" in errors(" ".repeat(70_000)).single().message)
        var nested = """{"effect":"HOLD"}"""; repeat(6) { nested = """{"children":[$nested]}""" }
        assertTrue(errors("""{"name":"x","tracks":[$nested]}""").any { "nested" in it.message })
        assertTrue(errors("""{"name":"x","tracks":[{"children":[{"effect":"HOLD"},{"effect":"HOLD"},{"effect":"HOLD"}],"repeatCount":32,"durationMs":100}],"durationMs":9000}""").any { "Expands" in it.message })
    }

    @Test fun `formulas are bounded and never produce nonsense`() {
        val values = mapOf("a" to 3.0)
        fun run(text: String) = Expression.parse(text).evaluate { values.getValue(it) }
        assertEquals(7.0, run("1 + 2 * a")); assertEquals(-9.0, run("-(a*a)")); assertEquals(0.0, run("a/0"))
        assertEquals(1.0, run("clamp(a, 0, 1)")); assertEquals(1.5, run("lerp(0, a, .5)"))
        for (bad in listOf("a;b", "exec(1)", "1+", "(1", "min(1)", "a b", "", "(".repeat(30) + "1" + ")".repeat(30), "1+".repeat(90) + "1"))
            assertFailsWith<ExpressionException>(bad) { Expression.parse(bad) }
    }

    @Test fun `inheritance overrides, and circles are refused`() {
        val parents = mapOf("base" to BuiltInPatterns.all.first(), "loop" to GlyphScript(id = "loop", name = "l", extends = "loop", tracks = listOf(Track(effect = Effect.HOLD))))
        val child = GlyphScripts.compile("""{"extends":"base","name":"Slower","durationMs":4000}""", parents = parents::get)
        assertEquals(4000, child.script!!.durationMs); assertEquals(parents.getValue("base").tracks, child.script.tracks); assertTrue(child.ok)
        assertFalse(GlyphScripts.compile("""{"extends":"loop","name":"x"}""", parents = parents::get).ok)
        assertFalse(GlyphScripts.compile("""{"extends":"gone","name":"x"}""").ok)
    }

    @Test fun `every refinement of every built-in pattern stays playable`() {
        for (script in BuiltInPatterns.all) for (change in Refinement.entries) {
            val result = GlyphScripts.compile(Refiner.refine(script, change))
            assertTrue(result.ok || result.errors.all { "limit is" in it.message }, "${script.id} $change ${result.errors}")
        }
    }

    @Test fun `variations differ, are safe and repeat for the same seed`() {
        val base = BuiltInPatterns.byId.getValue("knight-scanner")
        val three = Variations.generate(base, 3)
        assertEquals(3, three.map { it.copy(name = "") }.distinct().size)
        assertEquals(three, Variations.generate(base, 3))
        assertNotEquals(three, Variations.generate(base, 3, seed = 9))
    }

    @Test fun `targets resolve in travel order`() {
        val device = DeviceProfile.PHONE_2A
        assertEquals(26, device.resolve("ALL")!!.toSet().size); assertEquals(25, device.resolve("ALL")!!.first())
        assertEquals(listOf(2, 1, 0), device.resolve("C3-C1")); assertEquals(listOf(25, 24), device.resolve("a, b"))
        assertEquals(listOf(0, 23), device.resolve("tips", mapOf("tips" to "C1,C24"))); assertNull(device.resolve("self", mapOf("self" to "self")))
        assertTrue(device.channels[0].path.first().y > device.channels[23].path.last().y, "C1 is at the bottom")
    }
}
