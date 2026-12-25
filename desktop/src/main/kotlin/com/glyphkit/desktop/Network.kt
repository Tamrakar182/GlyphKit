package com.glyphkit.desktop

import com.glyphkit.engine.protocol.NetworkHost
import com.glyphkit.engine.protocol.NetworkPath
import com.glyphkit.engine.protocol.NetworkRoute
import com.glyphkit.engine.protocol.Seal
import com.glyphkit.engine.protocol.Wire
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.ErrorCode
import io.ktor.http.HttpStatusCode
import io.ktor.network.tls.certificates.buildKeyStore
import io.ktor.network.tls.extensions.HashAlgorithm
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.engine.sslConnector
import io.ktor.server.netty.Netty
import io.ktor.server.response.respond
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.security.auth.x500.X500Principal

/**
 * The phone's way in without a cable. It is off until the person turns it on, always encrypted,
 * and knows only `/device`: the commands and tools stay on this computer.
 */
class NetworkListener(
    private val home: Home,
    private val observability: LocalObservability,
    val port: Int,
    private val addresses: () -> List<NetworkHost> = ::ownAddresses,
    private val pathOf: (InetAddress) -> NetworkPath? = ::pathOf,
    private val accept: suspend (DefaultWebSocketServerSession, NetworkPath) -> Unit,
) : AutoCloseable {
    private var server: EmbeddedServer<*, *>? = null
    @Volatile var problem: String? = null; private set
    private val identity by lazy { Identity.of(home) }

    val hosts: List<NetworkHost> get() = addresses().filter { it.path in home.network }

    /** What a phone needs to come back without the cable. */
    fun route(): NetworkRoute? = if (server == null) null else NetworkRoute(port, identity.fingerprint, hosts)

    /** Starts or stops listening to match the settings. The desktop agent works without it, so a failure is only reported. */
    @Synchronized
    fun apply() {
        problem = null
        if (home.network.isEmpty()) return close()
        if (server != null) return
        try {
            server = listen()
        } catch (error: Exception) {
            problem = "Port $port can't be used: ${error.message ?: error.javaClass.simpleName}"
            observability.logger("connection").error("NETWORK_LISTENER_FAILED", "The network port couldn't be opened", errorCode = ErrorCode.INTERNAL, error = error)
        }
    }

    private fun listen(): EmbeddedServer<*, *> {
        val password = home.token.toCharArray()
        return embeddedServer(Netty, configure = {
            sslConnector(identity.keys, Identity.ALIAS, { password }, { password }) { host = "0.0.0.0"; port = this@NetworkListener.port }
        }) {
            install(WebSockets) { maxFrameSize = Wire.MAX_BYTES.toLong() + Seal.EXTRA_BYTES }
            // Addresses come and go, so it listens on all of them and answers only on the chosen ones.
            intercept(ApplicationCallPipeline.Plugins) {
                if (path(call.request.local.localAddress) == null) { call.respond(HttpStatusCode.Forbidden); finish() }
            }
            routing { webSocket("/device") { path(call.request.local.localAddress)?.let { accept(this, it) } } }
        }.start(wait = false)
    }

    private fun path(address: String): NetworkPath? = pathOf(InetAddress.getByName(address))?.takeIf { it in home.network }

    @Synchronized
    override fun close() {
        server?.stop(200, 1_000)
        server = null
    }

    companion object {
        /** Null for addresses the internet can reach: those are never answered. */
        fun pathOf(address: InetAddress): NetworkPath? {
            if (address !is Inet4Address) return null
            val (first, second) = address.address.map { it.toInt() and 0xff }
            return when {
                // Tailscale hands out 100.64.0.0/10.
                first == 100 && second in 64..127 -> NetworkPath.TAILSCALE
                address.isSiteLocalAddress -> NetworkPath.WIFI
                else -> null
            }
        }

        /** Likeliest first. The name outlives a change of address, but looking it up can be slow. */
        fun ownAddresses(): List<NetworkHost> {
            val found = NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) && !VIRTUAL.containsMatchIn(it.name) }
                .flatMap { net -> net.inetAddresses.asSequence().mapNotNull { address -> pathOf(address)?.takeIf { it == NetworkPath.TAILSCALE || !net.isPointToPoint }?.let { NetworkHost(address.hostAddress, it) } } }
                .sortedBy { it.path }.toList()
            val name = localName?.takeIf { found.any { it.path == NetworkPath.WIFI } }?.let { NetworkHost(it, NetworkPath.WIFI) }
            return found + listOfNotNull(name)
        }

        /** Virtual machines and containers. No phone is on those. */
        private val VIRTUAL = Regex("^(bridge|docker|br-|veth|vmnet|vboxnet|virbr)")

        /** The name a Mac answers to on its own network. */
        private val localName: String? by lazy {
            if (!System.getProperty("os.name").startsWith("Mac")) return@lazy null
            runCatching {
                val process = ProcessBuilder("scutil", "--get", "LocalHostName").start()
                process.inputStream.bufferedReader().readText().trim().takeIf { process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0 && it.isNotEmpty() }?.let { "$it.local" }
            }.getOrNull()
        }
    }
}

/** This computer's certificate. No authority signs it: phones learn its fingerprint over the cable and accept nothing else. */
private class Identity(val keys: KeyStore, val fingerprint: String) {
    companion object {
        const val ALIAS = "glyphkit"

        fun of(home: Home): Identity {
            val file = File(home.directory, "network.p12")
            val password = home.token.toCharArray()
            val keys = read(file, password) ?: create(home.token).also { made ->
                val fresh = File(home.directory, "network.p12.new")
                fresh.outputStream().use { made.store(it, password) }
                check(fresh.renameTo(file)) { "The certificate can't be saved" }
            }
            return Identity(keys, MessageDigest.getInstance("SHA-256").digest(keys.getCertificate(ALIAS).encoded).joinToString("") { "%02x".format(it) })
        }

        private fun read(file: File, password: CharArray): KeyStore? = if (!file.exists()) null else runCatching {
            KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, password) } }.takeIf { it.containsAlias(ALIAS) }
        }.getOrNull()

        private fun create(password: String): KeyStore {
            val made = buildKeyStore {
                certificate(ALIAS) {
                    this.password = password
                    hash = HashAlgorithm.SHA256
                    keySizeInBits = 2048
                    daysValid = 3650
                    subject = X500Principal("CN=GlyphKit")
                }
            }
            val secret = password.toCharArray()
            return KeyStore.getInstance("PKCS12").apply { load(null, secret); setKeyEntry(ALIAS, made.getKey(ALIAS, secret), secret, made.getCertificateChain(ALIAS)) }
        }
    }
}
