package np.com.manjultamrakar.glyphkit.engine

import kotlin.test.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.*
import np.com.manjultamrakar.glyphkit.engine.playback.PlayRequest
import np.com.manjultamrakar.glyphkit.engine.protocol.*
import np.com.manjultamrakar.glyphkit.glyphscript.BuiltInPatterns
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.*
import np.com.manjultamrakar.glyphkit.observability.inspector.Queries

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LinkTest {
    private val o = LocalObservability(ObservedApp("desktop", "daemon", "0.1.0", 1), null)
    private val acted = mutableListOf<Envelope>()

    @AfterTest fun close() = o.close()

    private fun TestScope.pair(answer: ErrorCode? = null, lose: (from: String, count: Int) -> Boolean = { _, _ -> false }): Link {
        val scope = CoroutineScope(backgroundScope.coroutineContext)
        lateinit var phone: Link
        lateinit var desktop: Link
        var sent = 0
        var returned = 0
        desktop = Link(o, scope, { if (!lose("desktop", ++sent)) phone.receive(it) }) { null }
        phone = Link(o, scope, { if (!lose("phone", ++returned)) desktop.receive(it) }) { acted += it; answer }
        return desktop
    }

    @Test fun `messages survive the trip with their trace`() = runTest {
        val span = o.tracer.start("root")
        assertNull(pair().request(Message.Play(PlayRequest(script = BuiltInPatterns.all.first())), span.context))
        val received = acted.single()
        assertEquals(BuiltInPatterns.all.first(), (received.body as Message.Play).request.script)
        assertEquals(span.context.traceId, TraceContext.parse(received.traceparent)?.traceId)
    }

    @Test fun `a lost message is sent again`() = runTest {
        assertNull(pair { from, count -> from == "desktop" && count == 1 }.request(Message.StopAll)); assertEquals(1, acted.size)
    }

    @Test fun `a lost answer doesn't make it happen twice`() = runTest {
        assertNull(pair { from, count -> from == "phone" && count == 1 }.request(Message.StopAll)); assertEquals(1, acted.size)
    }

    @Test fun `silence is reported as a timeout`() = runTest {
        assertEquals(ErrorCode.TRANSPORT_ACK_TIMEOUT, pair { from, _ -> from == "desktop" }.request(Message.StopAll))
        assertEquals(4_500, testScheduler.currentTime)
        assertEquals(EventType.MESSAGE_DROPPED, Queries(o).events().first().type)
    }

    @Test fun `the other side's problem comes back`() = runTest {
        assertEquals(ErrorCode.PATTERN_UNSAFE, pair(ErrorCode.PATTERN_UNSAFE).request(Message.StopAll))
    }

    @Test fun `bad messages are refused without repeating their content`() {
        fun code(text: String) = (Wire.decode(text) as Decoded.Rejected).errorCode
        assertEquals(ErrorCode.PROTOCOL_VERSION_MISMATCH, code("""{"v":99,"new":"shape"}"""))
        for (text in listOf("nonsense", "[]", "{}", """{"v":"x"}""", """{"v":1,"body":{"type":"unknown","secret":"abc"}}""", "x".repeat(300_000))) assertEquals(ErrorCode.PROTOCOL_MALFORMED, code(text), text.take(40))
        assertFalse((Wire.decode("""{"v":1,"body":{"type":"play","secret":"hunter2"}}""") as Decoded.Rejected).reason.contains("hunter2"))
    }

    @Test fun `a proof is bound to its secret, side and nonce`() {
        val proof = Proof.of("secret", Proof.Side.PHONE, "n1")
        assertTrue(Proof.matches("secret", Proof.Side.PHONE, "n1", proof))
        assertFalse(Proof.matches("secret", Proof.Side.DESKTOP, "n1", proof)); assertFalse(Proof.matches("other", Proof.Side.PHONE, "n1", proof))
        assertFalse(Proof.matches("secret", Proof.Side.PHONE, "n2", proof)); assertFalse(Proof.matches("secret", Proof.Side.PHONE, "n1", null))
    }
}
