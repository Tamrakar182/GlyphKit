package com.glyphkit.desktop

import com.glyphkit.device.*
import com.glyphkit.engine.protocol.*
import com.glyphkit.observability.api.ErrorCode
import java.io.ByteArrayOutputStream
import java.net.*
import java.net.http.*
import java.nio.ByteBuffer
import java.util.concurrent.*
import kotlin.concurrent.thread
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** The way through the cable, seen by a program that got in between. */
class SealedLinkTest {
    private val rig = Rig()
    @AfterTest fun close() = rig.close()

    private suspend fun pairOnly() { rig.connect(); rig.phone.stop(); withTimeout(5_000) { while (rig.daemon.phones.connection != null) delay(10) } }

    /** Passes everything on and keeps what the computer said. */
    private inner class Tap : AutoCloseable {
        private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
        val port = server.localPort
        private val heard = ByteArrayOutputStream()
        val text get() = synchronized(heard) { heard.toString(Charsets.ISO_8859_1) }
        init {
            thread(isDaemon = true) {
                while (true) {
                    val phone = try { server.accept() } catch (_: SocketException) { break }
                    val computer = Socket("127.0.0.1", rig.port)
                    pass(phone, computer, null); pass(computer, phone, heard)
                }
            }
        }
        private fun pass(from: Socket, to: Socket, keep: ByteArrayOutputStream?) = thread(isDaemon = true) {
            val buffer = ByteArray(8192)
            try {
                while (true) { val n = from.getInputStream().read(buffer); if (n < 0) break; keep?.let { synchronized(it) { it.write(buffer, 0, n) } }; to.getOutputStream().write(buffer, 0, n) }
            } catch (_: java.io.IOException) { } finally { from.close(); to.close() }
        }
        override fun close() = server.close()
    }

    @Test fun `someone in between sees the greeting and nothing after it`() = runBlocking<Unit> {
        pairOnly()
        Tap().use { tap ->
            val phone = PhoneClient(rig.phoneRecords, rig.engine, rig.reports, rig.store, "Test phone", "0.1.0", rig.scope, tap.port)
            try {
                phone.start()
                withTimeout(10_000) { phone.state.first { it is ConnectionState.Connected }; while (rig.daemon.phones.connection == null) delay(10) }
                assertNotNull(rig.daemon.phones.phoneState()); assertNull(rig.daemon.phones.stopAll())
                assertTrue("welcome" in tap.text, "the tap works")
                for (word in listOf("get_state", "stop_all", "library", "traceparent")) assertFalse("\"$word\"" in tap.text.substringAfter("\"welcome\""), word)
            } finally { phone.close() }
        }
    }

    /** A phone app written by hand, to say things the real one never would. */
    private inner class Raw : WebSocket.Listener {
        val texts = LinkedBlockingQueue<String>(); val closed = CompletableFuture<Int>(); val binary = LinkedBlockingQueue<Int>()
        val socket: WebSocket = HttpClient.newHttpClient().newWebSocketBuilder().buildAsync(URI("ws://127.0.0.1:${rig.port}/device"), this).join()
        override fun onText(s: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? { texts += data.toString(); s.request(1); return null }
        override fun onBinary(s: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? { binary += data.remaining(); s.request(1); return null }
        override fun onClose(s: WebSocket, code: Int, reason: String): CompletionStage<*>? { closed.complete(code); return null }
        fun next(): Message = (Wire.decode(assertNotNull(texts.poll(5, TimeUnit.SECONDS))) as Decoded.Ok).envelope.body
        fun greet(sealed: Boolean, covered: (String) -> String): Seal {
            val challenge = next() as Message.Challenge; val secret = rig.store.pairing!!.secret
            assertTrue(challenge.seals)
            val hello = Message.Hello(rig.store.deviceId, "m", "PHONE_2A", "0", "n", Proof.of(secret, Proof.Side.PHONE, covered(challenge.nonce)), sealed = sealed)
            socket.sendText(Wire.encode(Envelope(body = hello)), true).join()
            return Seal(secret, Proof.Side.PHONE, challenge.nonce, "n")
        }
    }

    @Test fun `the wish for sealing can't be taken out on the way`() = runBlocking<Unit> {
        pairOnly()
        val raw = Raw(); raw.greet(sealed = false, Seal::wish)
        assertEquals(ErrorCode.TRANSPORT_AUTH_FAILED, (raw.next() as Message.Refused).errorCode); assertNull(rig.daemon.phones.connection)
    }

    @Test fun `an app from before sealing still gets in`() = runBlocking<Unit> {
        pairOnly()
        val raw = Raw(); raw.greet(sealed = false) { it }
        assertIs<Message.Welcome>(raw.next()); assertIs<Message.Library>(raw.next()); raw.socket.abort()
    }

    @Test fun `a changed or unsealed message ends the connection`() = runBlocking<Unit> {
        pairOnly()
        for (bad in listOf<suspend (Raw, Seal) -> Unit>(
            { raw, seal -> seal.send(Wire.encode(Envelope(body = Message.Ping))) { it[it.size - 1] = (it.last() + 1).toByte(); raw.socket.sendBinary(ByteBuffer.wrap(it), true).join() } },
            { raw, _ -> raw.socket.sendText(Wire.encode(Envelope(body = Message.Ping)), true).join() },
        )) {
            val raw = Raw(); val seal = raw.greet(sealed = true, Seal::wish)
            assertIs<Message.Welcome>(raw.next()); assertNotNull(raw.binary.poll(5, TimeUnit.SECONDS))
            bad(raw, seal)
            assertEquals(1008, raw.closed.get(5, TimeUnit.SECONDS)); assertTrue(raw.texts.isEmpty())
        }
    }
}
