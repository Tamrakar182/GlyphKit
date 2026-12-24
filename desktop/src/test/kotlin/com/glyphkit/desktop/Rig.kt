package com.glyphkit.desktop

import com.glyphkit.desktop.mcp.ToolAnswer
import com.glyphkit.desktop.mcp.ToolCall
import com.glyphkit.device.*
import com.glyphkit.engine.playback.*
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.*
import java.io.File
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.test.assertNull
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*

/** The real daemon and the real phone client over real sockets. Only the lights are simulated. */
class Rig(network: ((Daemon, Home) -> NetworkListener)? = null) : AutoCloseable {
    val directory: File = Files.createTempDirectory("glyphkit-e2e").toFile()
    val home = Home(directory)
    val port = ServerSocket(0).use { it.localPort }
    val daemon = Daemon(home, port, network?.let { make -> { daemon: Daemon -> make(daemon, home) } }).start()
    val scope = CoroutineScope(Dispatchers.Default)
    val lights = SimulatedGlyph()
    val reports = MutableSharedFlow<PlaybackReport>(extraBufferCapacity = 64)
    val phoneRecords = LocalObservability(ObservedApp("phone", "test", "0.1.0", 1), null)
    val engine = GlyphEngine(phoneRecords, lights, DeviceProfile.PHONE_2A, scope, onReport = { reports.tryEmit(it) }).also { it.start() }
    val store = object : PairingStore { override val deviceId = "phone-1"; override var pairing: Pairing? = null }
    val phone = PhoneClient(phoneRecords, engine, reports, store, "Test phone", "0.1.0", scope, port)

    suspend fun connect() {
        assertNull(phone.pair(daemon.phones.openPairing()), phoneRecords.logs.snapshot().lastOrNull()?.exception.toString())
        withTimeout(5_000) { phone.state.first { it is ConnectionState.Connected } }
        withTimeout(5_000) { while (daemon.phones.connection == null) delay(10) }
    }

    suspend fun call(tool: String, arguments: String = "{}", client: String = "claude-code"): ToolAnswer =
        daemon.toolbox.call(ToolCall(client, tool, Json.parseToJsonElement(arguments).jsonObject))

    override fun close() { phone.close(); scope.cancel(); daemon.close(); phoneRecords.close(); directory.deleteRecursively() }
}
