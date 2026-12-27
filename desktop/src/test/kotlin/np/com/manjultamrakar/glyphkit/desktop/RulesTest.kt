package np.com.manjultamrakar.glyphkit.desktop

import java.net.URI
import java.net.http.*
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import np.com.manjultamrakar.glyphkit.engine.library.RuleAction
import np.com.manjultamrakar.glyphkit.engine.rules.*
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventType

class RulesTest {
    private val rig = Rig()
    private val home = rig.home
    private val library = rig.daemon.library
    @AfterTest fun close() = rig.close()

    private fun rule(id: String) = home.rules.first { it.id == id }
    private fun change(id: String, change: (RuleSettings) -> RuleSettings) = library.act(RuleAction.Change(id, change(rule(id).settings)))
    private fun refused(id: String, change: (RuleSettings) -> RuleSettings) { val before = home.rules; assertEquals(ErrorCode.RULE_INVALID, assertFailsWith<Refusal> { change(id, change) }.errorCode); assertEquals(before, home.rules) }

    @Test fun `the phone switches a rule off and sees it`() = runBlocking<Unit> {
        rig.connect()
        assertNull(rig.phone.act(RuleAction.Change("build-failed", rule("build-failed").settings.copy(enabled = false))))
        withTimeout(5_000) { rig.phone.library.first { seen -> seen.rules.any { it.id == "build-failed" && !it.enabled } } }
        assertNull(rig.daemon.activities.handle(Activity(type = EventType.BUILD_FAILED, source = "gradle")).winner)
        assertEquals(ErrorCode.RULE_INVALID, rig.phone.act(RuleAction.Delete("nope")))
    }

    @Test fun `a shorter limit lets short builds through, also after a restart`() = runBlocking<Unit> {
        val build = Activity(type = EventType.BUILD_SUCCEEDED, source = "gradle", durationMs = 4_000)
        assertNull(rig.daemon.activities.handle(build).winner)
        change("build-success") { it.copy(minDurationMs = 3_000) }
        assertEquals("build-success", rig.daemon.activities.handle(build.copy(id = "again")).winner?.id)
        assertEquals(3_000, Home(rig.directory).rules.first { it.id == "build-success" }.minDurationMs)
    }

    @Test fun `changes that can't work are refused`() {
        refused("build-success") { it.copy(patternId = "slow-orbit") }
        refused("build-success") { it.copy(minDurationMs = -1) }
        refused("build-success") { it.copy(minDurationMs = 20_000, maxDurationMs = 10_000) }
        assertEquals(ErrorCode.PATTERN_NOT_FOUND, assertFailsWith<Refusal> { change("build-success") { it.copy(patternId = "nope") } }.errorCode)
        change("agent-working") { it.copy(patternId = "slow-orbit") }; assertEquals("slow-orbit", rule("agent-working").patternId)
    }

    @Test fun `a rule whose pattern is gone can still be switched off`() {
        home.saveRules(home.rules.map { if (it.id == "agent-done") it.copy(patternId = "gone") else it })
        change("agent-done") { it.copy(enabled = false) }; assertFalse(rule("agent-done").enabled)
    }

    @Test fun `restoring brings back built-in rules and keeps others`() {
        home.saveRules(home.rules + Rule("mine", "Mine", setOf(EventType.TEST_FAILED), "all-done"))
        library.act(RuleAction.Delete("agent-done")); change("build-failed") { it.copy(enabled = false) }
        assertTrue(home.rules.none { it.id == "agent-done" })
        library.act(RuleAction.Restore())
        assertEquals(DefaultRules.all, home.rules.dropLast(1)); assertEquals("mine", home.rules.last().id)
    }

    @Test fun `only rule actions are taken over HTTP`() {
        fun post(body: String) = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI("http://127.0.0.1:${rig.port}/v1/rules")).header("Authorization", "Bearer ${home.token}").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).statusCode()
        assertEquals(200, post("""{"type":"delete_rule","id":"agent-done"}""")); assertTrue(home.rules.none { it.id == "agent-done" })
        assertEquals(400, post("""{"type":"delete","id":"agent-failed"}"""))
    }
}
