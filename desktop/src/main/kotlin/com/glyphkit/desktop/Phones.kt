package com.glyphkit.desktop

import com.glyphkit.engine.insights.InsightSource
import com.glyphkit.engine.library.LibraryItem
import com.glyphkit.engine.playback.HardwareState
import com.glyphkit.engine.playback.PlayRequest
import com.glyphkit.engine.playback.PlaybackReport
import com.glyphkit.engine.playback.SchedulerState
import com.glyphkit.engine.playback.Stage
import com.glyphkit.engine.protocol.Decoded
import com.glyphkit.engine.protocol.Envelope
import com.glyphkit.engine.protocol.Link
import com.glyphkit.engine.protocol.LinkRecord
import com.glyphkit.engine.protocol.Message
import com.glyphkit.engine.protocol.NetworkPath
import com.glyphkit.engine.protocol.NetworkRoute
import com.glyphkit.engine.protocol.PairingCodes
import com.glyphkit.engine.protocol.PairingExchange
import com.glyphkit.engine.protocol.Proof
import com.glyphkit.engine.protocol.Seal
import com.glyphkit.engine.protocol.Wire
import com.glyphkit.engine.protocol.linkName
import com.glyphkit.engine.rules.Dispatcher
import com.glyphkit.glyphscript.RuntimeInput
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.Ids
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.SpanStatus
import com.glyphkit.observability.api.TraceContext
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The phones that may connect, and the one that is connected. The newest connection gets the messages. */
class Phones(private val home: Home, private val library: Library, private val observability: LocalObservability, private val nanos: () -> Long = System::nanoTime) : Dispatcher {
    /** [path] is null through the cable. */
    class Connection(val hello: Message.Hello, val link: Link, val since: Instant, val path: NetworkPath?, val close: suspend () -> Unit)

    private class PairingWindow(val code: String, val endsAt: Long) { var attemptsLeft = 5 }

    private val log = observability.logger("connection")
    @Volatile var connection: Connection? = null; private set
    @Volatile private var pairing: PairingWindow? = null
    @Volatile private var stateAnswer: CompletableDeferred<Message.State>? = null
    private val _reports = MutableSharedFlow<PlaybackReport>(replay = 50, extraBufferCapacity = 200)
    val reports: SharedFlow<PlaybackReport> = _reports.asSharedFlow()

    val traffic: List<LinkRecord> get() = connection?.link?.recent().orEmpty()

    /** Opens a two-minute window for one phone. */
    @Synchronized
    fun openPairing(): String {
        val code = PairingCodes.create()
        pairing = PairingWindow(code, nanos() + PAIRING_NANOS)
        return code
    }

    val pairingOpen: Boolean get() = pairing?.let { nanos() < it.endsAt } == true

    @Synchronized
    private fun redeem(meeting: PairingExchange.Meeting, proof: String?): PairingExchange.CodeProof? {
        val window = pairing?.takeIf { nanos() < it.endsAt } ?: return null
        val expected = PairingExchange.CodeProof(window.code, meeting)
        if (expected.matches(Proof.Side.PHONE, proof)) { pairing = null; return expected }
        // A short code is only safe with few guesses.
        if (--window.attemptsLeft == 0) pairing = null
        return null
    }

    /** Set by the daemon: how phones can come back without the cable. */
    var route: () -> NetworkRoute? = { null }

    suspend fun accept(socket: DefaultWebSocketServerSession, path: NetworkPath? = null) = with(socket) {
        val nonce = Ids.secret()
        val exchange = PairingExchange()
        send(Frame.Text(Wire.encode(Envelope(body = Message.Challenge(nonce, exchange.key, seals = true)))))
        val first = withTimeoutOrNull(5_000) { (incoming.receive() as? Frame.Text)?.readText()?.let(Wire::decode) }
        if (first is Decoded.Rejected) return@with refuse(first.errorCode)
        val hello = (first as? Decoded.Ok)?.envelope?.body as? Message.Hello ?: return@with refuse(ErrorCode.PROTOCOL_MALFORMED)
        if (hello.pairingCode != null) return@with refuse(ErrorCode.PROTOCOL_VERSION_MISMATCH)
        val theirKey = hello.pairingKey
        if (theirKey != null) {
            // A new phone can't check who answers yet, so the first meeting is through the cable.
            if (path != null) return@with refuse(ErrorCode.TRANSPORT_AUTH_FAILED)
            val meeting = PairingExchange.Meeting(hello.deviceId, nonce, hello.nonce, exchange.key, theirKey)
            val proof = withContext(Dispatchers.Default) { redeem(meeting, hello.pairingProof) } ?: return@with refuse(ErrorCode.TRANSPORT_AUTH_FAILED)
            val secret = exchange.secret(theirKey, meeting)
            home.saveDevice(PairedDevice(hello.deviceId, hello.model, secret, Instant.now()))
            observability.analytics.track(EventType.DEVICE_PAIRED, properties = mapOf("model" to hello.model))
            // The phone connects again with the new secret, which both sides worked out and neither sent.
            send(Frame.Text(Wire.encode(Envelope(body = Message.Welcome(computerName, Proof.of(secret, Proof.Side.DESKTOP, hello.nonce), pairingProof = proof.of(Proof.Side.DESKTOP))))))
            close()
            return@with
        }
        val secret = home.devices.firstOrNull { it.id == hello.deviceId }?.secret
        if (secret == null || !Proof.matches(secret, Proof.Side.PHONE, if (hello.sealed) Seal.wish(nonce) else nonce, hello.proof)) return@with refuse(ErrorCode.TRANSPORT_AUTH_FAILED)
        val network = route()
        val networkProof = network?.let { Proof.of(secret, Proof.Side.NETWORK, it.sealed(hello.nonce)) }
        send(Frame.Text(Wire.encode(Envelope(body = Message.Welcome(computerName, Proof.of(secret, Proof.Side.DESKTOP, hello.nonce), network = network, networkProof = networkProof)))))
        // Apps from before sealing still get in. A newer one's proof fails if the wish was taken out on the way.
        serve(hello, path, if (hello.sealed) Seal(secret, Proof.Side.DESKTOP, nonce, hello.nonce) else null)
    }

    private suspend fun DefaultWebSocketServerSession.refuse(error: ErrorCode) {
        observability.analytics.track(EventType.CONNECTION_FAILED, errorCode = error)
        send(Frame.Text(Wire.encode(Envelope(body = Message.Refused(error, error.hint)))))
        close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, error.name))
    }

    private suspend fun DefaultWebSocketServerSession.serve(hello: Message.Hello, path: NetworkPath?, seal: Seal?) = coroutineScope {
        val link = Link(observability, this, { text -> if (seal == null) outgoing.send(Frame.Text(text)) else seal.send(text) { outgoing.send(Frame.Binary(true, it)) } }) { act(it) }
        val mine = Connection(hello, link, Instant.now(), path) { close(CloseReason(CloseReason.Codes.GOING_AWAY, "Replaced or settings changed")) }
        val before = synchronized(this@Phones) { connection.also { connection = mine } }
        before?.close?.invoke()
        observability.analytics.track(EventType.CONNECTION_ESTABLISHED, properties = mapOf("model" to hello.model, "path" to linkName(path)))
        log.info("PHONE_CONNECTED", "A phone connected", attributes = mapOf("model" to hello.model, "appVersion" to hello.appVersion))
        val heartbeat = launch {
            var missed = 0
            while (true) {
                // Without a cable every message may wake a sleeping phone.
                delay(if (path == null) HEARTBEAT_MS else NETWORK_HEARTBEAT_MS)
                observability.metrics.gauge(Metric.TRANSPORT_UPTIME, (Instant.now().epochSecond - mine.since.epochSecond).toDouble())
                if (link.request(Message.Ping) == null) { missed = 0; continue }
                missed++
                observability.analytics.track(EventType.HEARTBEAT_MISSED, properties = mapOf("missed" to missed))
                if (missed == 3) close(CloseReason(CloseReason.Codes.GOING_AWAY, "No answer"))
            }
        }
        val sync = launch { library.version.collect { sendLibrary(link) } }
        try {
            for (frame in incoming) {
                val text = if (seal == null) (frame as? Frame.Text)?.readText() ?: continue else (frame as? Frame.Binary)?.let { seal.open(it.readBytes()) }
                if (text == null) { close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, link.unsealed().name)); break }
                val body = (link.receive(text) as? Decoded.Ok)?.envelope?.body
                // Beside the loop, because building an answer may itself ask the phone something.
                if (body is Message.GetInsight) launch { answer(link, body) }
            }
        } finally {
            heartbeat.cancel()
            sync.cancel()
            link.close()
            synchronized(this@Phones) { if (connection === mine) connection = null }
            observability.analytics.track(EventType.CONNECTION_LOST, errorCode = ErrorCode.TRANSPORT_LOST)
        }
    }

    /** Set by the daemon, which knows everything the answers need. */
    var insights: InsightSource? = null

    private suspend fun answer(link: Link, question: Message.GetInsight) {
        val source = insights ?: return
        val text = question.dashboard?.let { source.dashboard(it) }?.let { GlyphJson.encodeToString(it) }
            ?: question.page?.let { source.page(it) }?.let { GlyphJson.encodeToString(it) }
            ?: question.traceId?.let { source.trace(it) }?.let { GlyphJson.encodeToString(it) }
            ?: return
        // Quoting makes the text longer, so parts are kept well below the limit.
        val parts = text.chunked(PART_CHARS / 2)
        parts.forEachIndexed { i, part -> link.send(Message.Insight(question.id, part, i == parts.lastIndex)) }
    }

    /** In parts, because a message has a size limit. Old versions are left out of an item too large to send. */
    private suspend fun sendLibrary(link: Link) {
        val items = library.all().map { item ->
            generateSequence(item) { it.copy(revisions = it.revisions.drop(1)) }.first { it.revisions.size == 1 || GlyphJson.encodeToString(it).length < PART_CHARS }
        }
        val parts = mutableListOf(mutableListOf<LibraryItem>())
        var size = 0
        for (item in items) {
            val length = GlyphJson.encodeToString(item).length
            if (size + length > PART_CHARS && parts.last().isNotEmpty()) { parts += mutableListOf<LibraryItem>(); size = 0 }
            parts.last() += item
            size += length
        }
        parts.forEachIndexed { i, part -> link.send(Message.Library(part, if (i == 0) home.rules else emptyList(), first = i == 0, last = i == parts.lastIndex)) }
    }

    private fun act(envelope: Envelope): ErrorCode? {
        when (val body = envelope.body) {
            is Message.Report -> _reports.tryEmit(body.report)
            is Message.Telemetry -> observability.ingest(body.spans, body.events, body.logs, body.metrics, body.crashes)
            is Message.State -> stateAnswer?.complete(body)
            is Message.Act -> try {
                library.act(body.action)
            } catch (error: Refusal) {
                log.info("LIBRARY_ACTION_REFUSED", error.message.orEmpty())
                return error.errorCode
            }
            else -> Unit
        }
        return null
    }

    override suspend fun play(request: PlayRequest): ErrorCode? = deliver(request.trace) { trace -> Message.Play(request.copy(trace = trace)) }
    override suspend fun finish(key: String, trace: TraceContext?): ErrorCode? = deliver(trace) { Message.Finish(key) }
    override suspend fun update(key: String, inputs: Map<RuntimeInput, Double>): ErrorCode? = connection?.link?.request(Message.Inputs(key, inputs)) ?: noPhone()
    suspend fun stopAll(): ErrorCode? = deliver(null) { Message.StopAll }

    private fun noPhone() = if (connection == null) ErrorCode.TRANSPORT_NO_DEVICE else null

    private suspend fun deliver(trace: TraceContext?, message: (TraceContext) -> Message): ErrorCode? {
        val span = observability.tracer.start("Device resolved", trace)
        val target = connection
        if (target == null) {
            span.end(SpanStatus.ERROR, ErrorCode.TRANSPORT_NO_DEVICE)
            return ErrorCode.TRANSPORT_NO_DEVICE
        }
        span.attribute("model", target.hello.model).end()
        return target.link.request(message(trace ?: span.context), trace ?: span.context)
    }

    /** Waits for the phone to say how [requestId] went: first light handed over, held back, or failed. */
    suspend fun outcome(requestId: String, timeoutMs: Long = 5_000): PlaybackReport? {
        var latest: PlaybackReport? = null
        withTimeoutOrNull(timeoutMs) {
            reports.filter { it.requestId == requestId }.onEach { latest = it }
                .first { it.stage >= Stage.FRAME_SUBMITTED || it.suppressed != null || it.ended != null }
        }
        return latest
    }

    suspend fun phoneState(): Pair<SchedulerState, HardwareState>? {
        val link = connection?.link ?: return null
        val answer = CompletableDeferred<Message.State>().also { stateAnswer = it }
        link.send(Message.GetState)
        return withTimeoutOrNull(2_000) { answer.await() }?.let { it.scheduler to it.hardware }
    }

    private companion object {
        const val PAIRING_NANOS = 120_000_000_000L
        const val HEARTBEAT_MS = 10_000L
        const val NETWORK_HEARTBEAT_MS = 30_000L
        const val PART_CHARS = 120_000
    }
}
