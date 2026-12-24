package com.glyphkit.desktop

import com.glyphkit.device.*
import com.glyphkit.engine.protocol.NetworkHost
import com.glyphkit.engine.protocol.NetworkPath
import com.glyphkit.observability.api.ErrorCode
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.*
import java.security.cert.X509Certificate
import javax.net.ssl.*
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** This computer's own address stands in for its Wi-Fi. The encryption and the sockets are real. */
class NetworkTest {
    private val networkPort = ServerSocket(0).use { it.localPort }
    private val rig = Rig { daemon, home ->
        NetworkListener(home, daemon.observability, networkPort, { listOf(NetworkHost("127.0.0.1", NetworkPath.WIFI)) }, { NetworkPath.WIFI }) { socket, path -> daemon.phones.accept(socket, path) }
    }
    private val nowhere = ServerSocket(0).use { it.localPort }
    /** The same phone after the cable is gone: nothing listens on its own port any more. */
    private val unplugged = PhoneClient(rig.phoneRecords, rig.engine, rig.reports, rig.store, "Test phone", "0.1.0", rig.scope, nowhere)

    @AfterTest fun close() { unplugged.close(); rig.close() }

    private suspend fun meetOverCable() { rig.connect(); rig.phone.stop(); withTimeout(5_000) { while (rig.daemon.phones.connection != null) delay(10) } }
    private fun open(vararg paths: NetworkPath) { rig.home.saveNetwork(paths.toSet()); rig.daemon.network.apply(); assertNull(rig.daemon.network.problem) }
    private fun listening() = runCatching { Socket().use { it.connect(InetSocketAddress("127.0.0.1", networkPort), 500) } }.isSuccess

    @Test fun `it is off until someone turns it on`() = runBlocking<Unit> {
        assertFalse(listening()); meetOverCable(); assertNull(rig.store.pairing!!.network)
        open(NetworkPath.WIFI); assertTrue(listening())
        open(); assertFalse(listening())
    }

    @Test fun `a phone that met the computer over the cable comes back without it`() = runBlocking<Unit> {
        open(NetworkPath.WIFI); meetOverCable()
        unplugged.start()
        val state = withTimeout(10_000) { unplugged.state.first { it is ConnectionState.Connected } }
        assertEquals(NetworkPath.WIFI, (state as ConnectionState.Connected).path)
        withTimeout(5_000) { while (rig.daemon.phones.connection == null) delay(10) }
        assertEquals(NetworkPath.WIFI, rig.daemon.phones.connection!!.path)
        assertNotNull(rig.daemon.phones.phoneState())
    }

    @Test fun `another certificate is refused`() = runBlocking<Unit> {
        open(NetworkPath.WIFI); meetOverCable()
        val known = rig.store.pairing!!
        rig.store.pairing = known.copy(network = known.network!!.copy(fingerprint = "0".repeat(64)))
        unplugged.start(); delay(2_500)
        assertNull(rig.daemon.phones.connection)
    }

    @Test fun `a changed route isn't believed`() {
        val route = com.glyphkit.engine.protocol.NetworkRoute(1, "aa", listOf(NetworkHost("10.0.0.1", NetworkPath.WIFI)))
        val proof = com.glyphkit.engine.protocol.Proof
        val side = com.glyphkit.engine.protocol.Proof.Side.NETWORK
        val seal = proof.of("secret", side, route.sealed("n"))
        assertTrue(proof.matches("secret", side, route.sealed("n"), seal))
        assertFalse(proof.matches("secret", side, route.copy(fingerprint = "bb").sealed("n"), seal))
        // Nor can the everyday greeting be passed off as one.
        assertFalse(proof.matches("secret", side, route.sealed("n"), proof.of("secret", com.glyphkit.engine.protocol.Proof.Side.DESKTOP, route.sealed("n"))))
    }

    @Test fun `a forgotten phone and a closed network keep it out`() = runBlocking<Unit> {
        open(NetworkPath.WIFI); meetOverCable(); rig.home.forgetDevices()
        unplugged.start()
        withTimeout(10_000) { unplugged.state.first { it == ConnectionState.Connecting(ErrorCode.TRANSPORT_AUTH_FAILED) } }
        assertNull(rig.daemon.phones.connection)
    }

    /** Knows nothing of fingerprints, like any program on the network. */
    private val stranger: HttpClient = HttpClient.newBuilder().sslContext(SSLContext.getInstance("TLS").apply {
        init(null, arrayOf(object : X509ExtendedTrustManager() {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) = Unit
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) = Unit
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String, s: Socket) = Unit
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String, s: Socket) = Unit
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String, e: SSLEngine) = Unit
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String, e: SSLEngine) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }), null)
    }).build()

    private class Heard : WebSocket.Listener {
        val messages = java.util.concurrent.LinkedBlockingQueue<String>()
        override fun onText(socket: WebSocket, data: CharSequence, last: Boolean): java.util.concurrent.CompletionStage<*>? { messages += data.toString(); socket.request(1); return null }
        fun next() = assertNotNull(messages.poll(5, java.util.concurrent.TimeUnit.SECONDS))
    }

    @Test fun `the network offers no commands, not even with the token, and no pairing`() {
        open(NetworkPath.WIFI)
        val status = HttpRequest.newBuilder(URI("https://127.0.0.1:$networkPort/v1/status")).header("Authorization", "Bearer ${rig.home.token}").build()
        assertEquals(404, stranger.send(status, HttpResponse.BodyHandlers.ofString()).statusCode())
        val code = rig.daemon.phones.openPairing()
        val heard = Heard()
        val socket = stranger.newWebSocketBuilder().buildAsync(URI("wss://127.0.0.1:$networkPort/device"), heard).join()
        assertTrue("challenge" in heard.next())
        socket.sendText("""{"v":1,"id":"x","body":{"type":"hello","deviceId":"evil","model":"m","profileId":"p","appVersion":"1","nonce":"n","pairingKey":"x","pairingProof":"$code"}}""", true).join()
        assertTrue("TRANSPORT_AUTH_FAILED" in heard.next())
        assertTrue(rig.home.devices.isEmpty()); assertTrue(rig.daemon.phones.pairingOpen, "the real phone can still use its code")
        socket.abort()
    }

    @Test fun `a network that isn't chosen gets no answer`() {
        open(NetworkPath.TAILSCALE)
        val request = HttpRequest.newBuilder(URI("https://127.0.0.1:$networkPort/device")).build()
        assertEquals(403, stranger.send(request, HttpResponse.BodyHandlers.ofString()).statusCode())
    }

    @Test fun `addresses are told apart`() {
        fun of(text: String) = NetworkListener.pathOf(InetAddress.getByName(text))
        assertEquals(NetworkPath.WIFI, of("192.168.1.20")); assertEquals(NetworkPath.WIFI, of("10.0.0.4"))
        assertEquals(NetworkPath.TAILSCALE, of("100.101.102.103"))
        for (other in listOf("100.128.0.1", "100.63.0.1", "8.8.8.8", "127.0.0.1", "::1")) assertNull(of(other), other)
    }

    @Test fun `the certificate stays the same after a restart`() {
        open(NetworkPath.WIFI)
        val first = rig.daemon.network.route()!!.fingerprint
        rig.daemon.network.close()
        val again = NetworkListener(Home(rig.directory), rig.daemon.observability, networkPort) { _, _ -> }
        try { again.apply(); assertNull(again.problem); assertEquals(first, again.route()!!.fingerprint) } finally { again.close() }
    }
}
