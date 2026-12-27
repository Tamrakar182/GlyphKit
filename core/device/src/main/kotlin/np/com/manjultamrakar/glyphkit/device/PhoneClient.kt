package np.com.manjultamrakar.glyphkit.device

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import java.net.Proxy
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import np.com.manjultamrakar.glyphkit.engine.insights.Dashboard
import np.com.manjultamrakar.glyphkit.engine.insights.InsightSource
import np.com.manjultamrakar.glyphkit.engine.insights.InspectorPage
import np.com.manjultamrakar.glyphkit.engine.insights.InspectorQuery
import np.com.manjultamrakar.glyphkit.engine.library.LibraryAction
import np.com.manjultamrakar.glyphkit.engine.library.LibraryItem
import np.com.manjultamrakar.glyphkit.engine.playback.GlyphEngine
import np.com.manjultamrakar.glyphkit.engine.playback.PlaybackReport
import np.com.manjultamrakar.glyphkit.engine.protocol.DEFAULT_PORT
import np.com.manjultamrakar.glyphkit.engine.protocol.Decoded
import np.com.manjultamrakar.glyphkit.engine.protocol.Envelope
import np.com.manjultamrakar.glyphkit.engine.protocol.Link
import np.com.manjultamrakar.glyphkit.engine.protocol.LinkRecord
import np.com.manjultamrakar.glyphkit.engine.protocol.Message
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkHost
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkPath
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkRoute
import np.com.manjultamrakar.glyphkit.engine.protocol.PairingCodes
import np.com.manjultamrakar.glyphkit.engine.protocol.PairingExchange
import np.com.manjultamrakar.glyphkit.engine.protocol.Proof
import np.com.manjultamrakar.glyphkit.engine.protocol.Seal
import np.com.manjultamrakar.glyphkit.engine.protocol.Wire
import np.com.manjultamrakar.glyphkit.engine.protocol.linkName
import np.com.manjultamrakar.glyphkit.engine.rules.Rule
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsEvent
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.Ids
import np.com.manjultamrakar.glyphkit.observability.api.LogRecord
import np.com.manjultamrakar.glyphkit.observability.api.Metric
import np.com.manjultamrakar.glyphkit.observability.api.Severity
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.TimeRange
import np.com.manjultamrakar.glyphkit.observability.api.TraceContext

@Serializable
data class Pairing(val desktopName: String, val secret: String, val network: NetworkRoute? = null)

interface PairingStore {
    val deviceId: String
    var pairing: Pairing?
}

sealed interface ConnectionState {
    data object NotPaired : ConnectionState
    data class Connecting(val lastError: ErrorCode? = null) : ConnectionState
    data class Connected(val desktopName: String, val path: NetworkPath? = null) : ConnectionState
}

@Serializable
data class PhoneLibrary(val items: List<LibraryItem> = emptyList(), val rules: List<Rule> = emptyList())

class PhoneClient(
    private val observability: LocalObservability,
    private val engine: GlyphEngine,
    private val reports: SharedFlow<PlaybackReport>,
    private val store: PairingStore,
    private val model: String,
    private val appVersion: String,
    private val scope: CoroutineScope,
    private val port: Int = DEFAULT_PORT,
) {
    private val log = observability.logger("connection")
    private val http = HttpClient(OkHttp) {
        engine { config { pingInterval(10, TimeUnit.SECONDS); retryOnConnectionFailure(false) } }
        install(WebSockets)
    }
    private val networkHttp = HttpClient(OkHttp) {
        engine {
            config {
                val trust = OnlyThisComputer { store.pairing?.network?.fingerprint }
                sslSocketFactory(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust)
                hostnameVerifier { _, _ -> true }
                proxy(Proxy.NO_PROXY)
                connectTimeout(3, TimeUnit.SECONDS); pingInterval(30, TimeUnit.SECONDS); retryOnConnectionFailure(false)
            }
        }
        install(WebSockets)
    }
    @Volatile private var lastHost: String? = null
    private val _state = MutableStateFlow(if (store.pairing == null) ConnectionState.NotPaired else ConnectionState.Connecting())
    val state: StateFlow<ConnectionState> = _state.asStateFlow()
    private val _library = MutableStateFlow(PhoneLibrary())
    val library: StateFlow<PhoneLibrary> = _library.asStateFlow()
    private var arriving = PhoneLibrary()
    @Volatile private var link: Link? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var job: Job? = null

    @Synchronized
    fun start() {
        if (job?.isActive == true) { wake.trySend(Unit); return }
        job = scope.launch {
            var failures = 0
            while (isActive) {
                if (store.pairing == null) { _state.value = ConnectionState.NotPaired; wake.receive(); continue }
                val was = _state.value
                val result = connect(code = null, attempt = failures + 1)
                if (result.connected) failures = 0 else failures++
                if (store.pairing != null) _state.value = ConnectionState.Connecting(result.error)
                if (result.connected && was != _state.value) log.info("DISCONNECTED", "The desktop closed the connection")
                withTimeoutOrNull(minOf(30_000L, 1_000L shl failures.coerceAtMost(5))) { wake.receive() }
            }
        }
    }

    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        if (store.pairing != null) _state.value = ConnectionState.Connecting()
    }

    suspend fun pair(code: String): ErrorCode? {
        stop()
        val error = connect(code, attempt = 1, pairOnly = true).error
        start()
        return error
    }

    fun unpair() {
        store.pairing = null
        observability.analytics.track(EventType.DEVICE_UNPAIRED)
        stop()
        _state.value = ConnectionState.NotPaired
        start()
    }

    suspend fun act(action: LibraryAction): ErrorCode? = (link ?: return ErrorCode.TRANSPORT_LOST).request(Message.Act(action))

    private val questions = ConcurrentHashMap<String, Question>()
    private class Question { val text = StringBuilder(); val answer = CompletableDeferred<String>() }

    val insights: InsightSource = object : InsightSource {
        override suspend fun dashboard(range: TimeRange) = ask { Message.GetInsight(it, dashboard = range) }?.let { GlyphJson.decodeFromString<Dashboard>(it) }
        override suspend fun page(query: InspectorQuery) = ask { Message.GetInsight(it, page = query) }?.let { GlyphJson.decodeFromString<InspectorPage>(it) }
        override suspend fun trace(id: String) = ask { Message.GetInsight(it, traceId = id) }?.let { GlyphJson.decodeFromString<List<SpanRecord>>(it) }
    }

    private suspend fun ask(message: (String) -> Message): String? {
        val link = link ?: return null
        val id = Ids.shortId()
        val question = Question().also { questions[id] = it }
        try {
            link.send(message(id))
            return withTimeoutOrNull(5_000) { question.answer.await() }
        } finally {
            questions -= id
        }
    }

    val network: NetworkRoute? get() = store.pairing?.network

    val traffic: List<LinkRecord> get() = link?.recent().orEmpty()

    fun close() { stop(); http.close(); networkHttp.close() }

    private class Result(val connected: Boolean, val error: ErrorCode? = null)

    private class Way(val http: HttpClient, val url: String, val host: NetworkHost?)

    private fun ways(code: String?): List<Way> {
        val route = if (code == null) network else null
        val hosts = route?.hosts.orEmpty().sortedBy { it.host != lastHost }
        return listOf(Way(http, "ws://127.0.0.1:$port/device", null)) + hosts.map { Way(networkHttp, "wss://${it.host}:${route!!.port}/device", it) }
    }

    private suspend fun connect(code: String?, attempt: Int, pairOnly: Boolean = false): Result {
        val report = attempt == 1 || attempt % 20 == 0
        if (report) observability.analytics.track(EventType.CONNECTION_STARTED, properties = mapOf("attempt" to attempt))
        var connected = false
        var error: ErrorCode? = null
        for (way in ways(code)) {
            val problem = try {
                var refused: ErrorCode? = null
                var seal: Seal? = null
                way.http.webSocket(way.url) {
                    refused = greet(code) { seal = it }
                    if (refused == null) {
                        connected = true
                        lastHost = way.host?.host
                        if (!pairOnly) {
                            observability.analytics.track(if (attempt == 1) EventType.CONNECTION_ESTABLISHED else EventType.CONNECTION_RESTORED, properties = mapOf("attempt" to attempt, "path" to linkName(way.host?.path)))
                            if (attempt > 1) observability.metrics.count(Metric.TRANSPORT_RECONNECTS)
                            _state.value = ConnectionState.Connected(store.pairing!!.desktopName, way.host?.path)
                            refused = serve(seal!!)
                        }
                    }
                }
                refused
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val code = if (connected) ErrorCode.TRANSPORT_LOST else ErrorCode.DAEMON_UNREACHABLE
                if (report) log.warn("CONNECTION_ERROR", "The connection failed", attributes = mapOf("attempt" to attempt, "path" to linkName(way.host?.path)), errorCode = code, error = error)
                code
            }
            if (connected) { error = problem; break }
            if (error == null || error == ErrorCode.DAEMON_UNREACHABLE) error = problem
        }
        if (connected && !pairOnly) observability.analytics.track(EventType.CONNECTION_LOST, errorCode = error)
        else if (error != null && report) observability.analytics.track(EventType.CONNECTION_FAILED, errorCode = error, properties = mapOf("attempt" to attempt))
        return Result(connected, error)
    }

    private suspend fun DefaultClientWebSocketSession.next(): Message? = withTimeoutOrNull(5_000) {
        val text = (incoming.receive() as? Frame.Text)?.readText() ?: return@withTimeoutOrNull null
        (Wire.decode(text) as? Decoded.Ok)?.envelope?.body
    }

    private suspend fun DefaultClientWebSocketSession.greet(code: String?, sealed: (Seal) -> Unit): ErrorCode? {
        val challenge = next() as? Message.Challenge ?: return ErrorCode.PROTOCOL_VERSION_MISMATCH
        val known = store.pairing
        if (code == null && !challenge.seals) return ErrorCode.PROTOCOL_VERSION_MISMATCH
        val nonce = Ids.secret()
        val proof = if (code == null && known != null) Proof.of(known.secret, Proof.Side.PHONE, Seal.wish(challenge.nonce)) else null
        val exchange = if (code == null) null else PairingExchange()
        val meeting = exchange?.let { PairingExchange.Meeting(store.deviceId, challenge.nonce, nonce, challenge.pairingKey ?: return ErrorCode.PROTOCOL_VERSION_MISMATCH, it.key) }
        val codeProof = meeting?.let { withContext(Dispatchers.Default) { PairingExchange.CodeProof(PairingCodes.clean(code!!), it) } }
        val hello = Message.Hello(store.deviceId, model, engine.device.id, appVersion, nonce, proof, pairingKey = exchange?.key, pairingProof = codeProof?.of(Proof.Side.PHONE), sealed = code == null)
        send(Frame.Text(Wire.encode(Envelope(body = hello))))
        return when (val answer = next()) {
            is Message.Refused -> answer.errorCode
            is Message.Welcome -> {
                if (codeProof != null && !codeProof.matches(Proof.Side.DESKTOP, answer.pairingProof)) return ErrorCode.TRANSPORT_AUTH_FAILED
                val secret = if (exchange != null) exchange.secret(challenge.pairingKey!!, meeting!!) else known?.secret
                if (secret == null || !Proof.matches(secret, Proof.Side.DESKTOP, nonce, answer.proof)) return ErrorCode.TRANSPORT_AUTH_FAILED
                if (code != null) {
                    store.pairing = Pairing(answer.desktopName, secret)
                    observability.analytics.track(EventType.DEVICE_PAIRED, properties = mapOf("model" to model))
                } else {
                    val route = answer.network?.takeIf { Proof.matches(secret, Proof.Side.NETWORK, it.sealed(nonce), answer.networkProof) }
                    val now = known!!.copy(desktopName = answer.desktopName, network = route)
                    if (now != known) store.pairing = now
                    sealed(Seal(secret, Proof.Side.PHONE, challenge.nonce, nonce))
                }
                null
            }
            else -> ErrorCode.PROTOCOL_MALFORMED
        }
    }

    private suspend fun DefaultClientWebSocketSession.serve(seal: Seal): ErrorCode? = coroutineScope {
        val link = Link(observability, this, { text -> seal.send(text) { outgoing.send(Frame.Binary(true, it)) } }) { act(it) }
        this@PhoneClient.link = link
        val senders = launch {
            launch { reports.collect { link.send(Message.Report(it)) } }
            launch { sendTelemetry(link) }
        }
        try {
            for (frame in incoming) {
                val text = (frame as? Frame.Binary)?.let { seal.open(it.readBytes()) } ?: return@coroutineScope link.unsealed()
                val envelope = (link.receive(text) as? Decoded.Ok)?.envelope
                if (envelope?.body is Message.GetState) link.send(Message.State(engine.state(), engine.hardware.value))
            }
            null
        } finally {
            this@PhoneClient.link = null
            senders.cancel()
            link.close()
        }
    }

    private fun act(envelope: Envelope): ErrorCode? {
        val trace = TraceContext.parse(envelope.traceparent)
        when (val body = envelope.body) {
            is Message.Play -> {
                val span = observability.tracer.start("Message received", trace, mapOf("messageType" to "Play"))
                val answer = engine.submit(body.request.copy(trace = span.context))
                span.end()
                return answer.errorCode
            }
            is Message.Finish -> engine.finish(body.key)
            is Message.StopAll -> engine.stopAll()
            is Message.Inputs -> engine.update(body.key, body.inputs)
            is Message.Insight -> questions[body.of]?.let { it.text.append(body.part); if (body.last) it.answer.complete(it.text.toString()) }
            is Message.Library -> {
                if (body.first) arriving = PhoneLibrary(rules = body.rules)
                arriving = arriving.copy(items = arriving.items + body.items)
                if (body.last) _library.value = arriving
            }
            else -> Unit
        }
        return null
    }

    private suspend fun sendTelemetry(link: Link) {
        val spans = Channel<SpanRecord>(500, BufferOverflow.DROP_OLDEST)
        val events = Channel<AnalyticsEvent>(500, BufferOverflow.DROP_OLDEST)
        val logs = Channel<LogRecord>(500, BufferOverflow.DROP_OLDEST)
        val listeners = listOf(
            observability.spans.listen { spans.trySend(it) },
            observability.events.listen { events.trySend(it) },
            observability.logs.listen { if (it.level >= Severity.INFO) logs.trySend(it) },
        )
        observability.metrics.forwarding = true
        try {
            for (crash in observability.crashes.list().take(20)) link.send(Message.Telemetry(crashes = listOf(crash)))
            var round = 0
            while (true) {
                delay(500)
                if (round++ % 20 == 19) observability.metrics.take().chunked(100).forEach { link.send(Message.Telemetry(metrics = it)) }
                do {
                    val batch = Message.Telemetry(spans.take(60), events.take(60), logs.take(30))
                    val empty = batch.spans.isEmpty() && batch.events.isEmpty() && batch.logs.isEmpty()
                    if (!empty) link.send(batch)
                } while (!empty)
            }
        } finally {
            listeners.forEach { it.close() }
        }
    }

    private fun <T> Channel<T>.take(limit: Int): List<T> = buildList { while (size < limit) add(tryReceive().getOrNull() ?: break) }
}

private class OnlyThisComputer(private val fingerprint: () -> String?) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val given = MessageDigest.getInstance("SHA-256").digest(chain.first().encoded).joinToString("") { "%02x".format(it) }
        if (given != fingerprint()) throw CertificateException("Not the paired computer")
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException("Not a server")
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
