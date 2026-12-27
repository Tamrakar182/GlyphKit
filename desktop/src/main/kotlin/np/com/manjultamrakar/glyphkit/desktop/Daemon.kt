package np.com.manjultamrakar.glyphkit.desktop

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.path
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.Timer
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.schedule
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import np.com.manjultamrakar.glyphkit.desktop.integrations.Activities
import np.com.manjultamrakar.glyphkit.desktop.integrations.Integrations
import np.com.manjultamrakar.glyphkit.desktop.integrations.ProjectBody
import np.com.manjultamrakar.glyphkit.desktop.integrations.Projects
import np.com.manjultamrakar.glyphkit.desktop.mcp.ClientChange
import np.com.manjultamrakar.glyphkit.desktop.mcp.DesignTools
import np.com.manjultamrakar.glyphkit.desktop.mcp.DiagnosticTools
import np.com.manjultamrakar.glyphkit.desktop.mcp.Permission
import np.com.manjultamrakar.glyphkit.desktop.mcp.ToolCall
import np.com.manjultamrakar.glyphkit.desktop.mcp.Toolbox
import np.com.manjultamrakar.glyphkit.engine.insights.DashboardBuilder
import np.com.manjultamrakar.glyphkit.engine.insights.Fact
import np.com.manjultamrakar.glyphkit.engine.insights.InsightSource
import np.com.manjultamrakar.glyphkit.engine.insights.Inspector
import np.com.manjultamrakar.glyphkit.engine.insights.InspectorQuery
import np.com.manjultamrakar.glyphkit.engine.insights.InspectorSources
import np.com.manjultamrakar.glyphkit.engine.insights.LocalInsights
import np.com.manjultamrakar.glyphkit.engine.insights.Tone
import np.com.manjultamrakar.glyphkit.engine.library.ItemStatus
import np.com.manjultamrakar.glyphkit.engine.library.RuleAction
import np.com.manjultamrakar.glyphkit.engine.playback.Origin
import np.com.manjultamrakar.glyphkit.engine.protocol.DEFAULT_PORT
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkPath
import np.com.manjultamrakar.glyphkit.engine.protocol.PROTOCOL_VERSION
import np.com.manjultamrakar.glyphkit.engine.protocol.Seal
import np.com.manjultamrakar.glyphkit.engine.protocol.Wire
import np.com.manjultamrakar.glyphkit.engine.protocol.linkName
import np.com.manjultamrakar.glyphkit.engine.rules.Activity
import np.com.manjultamrakar.glyphkit.engine.rules.Automation
import np.com.manjultamrakar.glyphkit.engine.rules.RuleEngine
import np.com.manjultamrakar.glyphkit.glyphscript.BuiltInPatterns
import np.com.manjultamrakar.glyphkit.glyphscript.DeviceProfile
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScripts
import np.com.manjultamrakar.glyphkit.glyphscript.Problem
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.Metric
import np.com.manjultamrakar.glyphkit.observability.api.ObservedApp
import np.com.manjultamrakar.glyphkit.observability.api.SpanStatus
import np.com.manjultamrakar.glyphkit.observability.api.TimeRange
import np.com.manjultamrakar.glyphkit.observability.api.TimeWindow
import np.com.manjultamrakar.glyphkit.observability.diagnostics.DiagnosticExporter
import np.com.manjultamrakar.glyphkit.observability.inspector.EventFilter
import np.com.manjultamrakar.glyphkit.observability.inspector.Queries

const val VERSION = "0.1.0"

class Daemon(private val home: Home, private val port: Int = DEFAULT_PORT, network: ((Daemon) -> NetworkListener)? = null) : AutoCloseable {
    val observability = LocalObservability(ObservedApp("desktop", "daemon", VERSION, PROTOCOL_VERSION), File(home.directory, "observability"))
    val library = Library(home, observability)
    val phones = Phones(home, library, observability)
    val network: NetworkListener = network?.invoke(this) ?: NetworkListener(home, observability, port + 1) { socket, path -> phones.accept(socket, path) }
    private val player = Player(phones)
    private val automation = Automation(observability, RuleEngine({ home.rules }), library::script, phones)
    val activities = Activities(observability, automation)
    private val projects = Projects(home)
    private val integrations = Integrations(projects, activities::resumed)
    private val queries = Queries(observability)
    private val startedAt = Instant.now()

    val quitting = CountDownLatch(1)
    val toolbox = Toolbox(
        DesignTools(library, player, { home.rules }, observability).tools + DiagnosticTools(observability, phones, player, library, { home.devices.size }, automation::recent, startedAt).tools,
        observability,
    ) { home.permissions[it] ?: Permission.DEFAULT }
    private val insights: InsightSource = LocalInsights(
        DashboardBuilder(observability, activities::sessions, { if (phones.connection == null) 0 else 1 }, { home.rules }),
        Inspector(observability, InspectorSources(phones::phoneState, { phones.traffic }, ::linkFacts, automation::recent, { home.rules })),
    ).also { phones.insights = it }
    private val sampler = Timer("glyphkit-sampler", true)
    private var server: EmbeddedServer<*, *>? = null

    fun start(): Daemon {
        home.writeHookConfig()
        observability.crashes.install()
        observability.crashes.reportRecovery()
        server = embeddedServer(CIO, port = port, host = "127.0.0.1") {
            install(WebSockets) { maxFrameSize = Wire.MAX_BYTES.toLong() + Seal.EXTRA_BYTES }
            intercept(ApplicationCallPipeline.Plugins) {
                val refusal = refusal(call)
                if (refusal != null) { call.fail(HttpStatusCode.Forbidden, ErrorCode.TRANSPORT_AUTH_FAILED, refusal); finish() }
            }
            routing {
                webSocket("/device") { phones.accept(this) }
                route("/v1") {
                    get("/status") { call.safely { respond(status()) } }
                    get("/patterns") { call.safely { respond((BuiltInPatterns.all + library.all().filter { it.status == ItemStatus.SAVED }.map { it.script }).map { PatternSummary(it.id!!, it.name, it.description, it.durationMs, it.repeatCount == 0) }) } }
                    get("/rules") { call.safely { respond(home.rules) } }
                    post("/rules") { call.safely { library.act(GlyphJson.decodeFromString<RuleAction>(call.receiveText())); respond(home.rules) } }
                    get("/decisions") { call.safely { respond(automation.recent().take(limit())) } }
                    get("/traffic") { call.safely { respond(phones.traffic.take(limit())) } }
                    get("/traces") { call.safely { respond(queries.traces(limit = limit())) } }
                    get("/traces/{id}") { call.safely { respond(queries.trace(call.parameters["id"].orEmpty())) } }
                    get("/events") { call.safely { respond(queries.events(EventFilter(failuresOnly = call.request.queryParameters["failures"] == "true"), limit())) } }
                    post("/play") { call.safely { play(call, GlyphJson.decodeFromString<PlayBody>(call.receiveText())) } }
                    post("/stop") { call.safely { player.stop()?.let { call.fail(HttpStatusCode.ServiceUnavailable, it, it.hint) } ?: respond(JsonObject(emptyMap())) } }
                    post("/activity") { call.safely { respond(ActivityResult(activities.handle(GlyphJson.decodeFromString<Activity>(call.receiveText())))) } }
                    post("/integrations/{source}") { call.safely { for (it in integrations.translate(call.parameters["source"].orEmpty(), call.receiveText())) activities.handle(it); respond(JsonObject(emptyMap())) } }
                    get("/sessions") { call.safely { respond(activities.sessions()) } }
                    get("/dashboard") { call.safely { respond(insights.dashboard(TimeRange.valueOf(call.request.queryParameters["range"] ?: "TODAY"))) } }
                    post("/inspect") { call.safely { respond(insights.page(GlyphJson.decodeFromString<InspectorQuery>(call.receiveText()))) } }
                    get("/diagnostics") { call.safely { respond(bundle()) } }
                    post("/project") { call.safely { respond(projects.name(GlyphJson.decodeFromString<ProjectBody>(call.receiveText()))) } }
                    post("/mcp/call") { call.safely { respond(toolbox.call(GlyphJson.decodeFromString<ToolCall>(call.receiveText()))) } }
                    post("/mcp/permissions") { call.safely { home.savePermissions(home.permissions + GlyphJson.decodeFromString<Map<String, Set<Permission>>>(call.receiveText())); respond(JsonObject(emptyMap())) } }
                    post("/mcp/client") { call.safely { toolbox.changed(GlyphJson.decodeFromString<ClientChange>(call.receiveText())); respond(JsonObject(emptyMap())) } }
                    get("/network") { call.safely { respond(networkStatus()) } }
                    post("/network") {
                        call.safely {
                            home.saveNetwork(GlyphJson.decodeFromString<Set<NetworkPath>>(call.receiveText()))
                            network.apply()
                            phones.connection?.close?.invoke()
                            respond(networkStatus())
                        }
                    }
                    post("/quit") { call.safely { respond(JsonObject(emptyMap())); quitting.countDown() } }
                    post("/pair") { call.safely { respond(PairingCode(phones.openPairing())) } }
                    post("/unpair") { call.safely { home.forgetDevices(); phones.connection?.close?.invoke(); respond(JsonObject(emptyMap())) } }
                }
            }
        }.start(wait = false)
        phones.route = network::route
        network.apply()
        observability.analytics.track(EventType.DESKTOP_AGENT_STARTED)
        observability.performance.startupFinished()
        val _ = sampler.schedule(0L, 60_000L) { observability.performance.sampleMemory() }
        return this
    }

    private fun refusal(call: ApplicationCall): String? {
        val request = call.request
        if (request.header(HttpHeaders.Origin) != null && request.path() != "/device") return "Not for web pages"
        val host = request.header(HttpHeaders.Host)?.substringBeforeLast(':')
        if (host != "127.0.0.1" && host != "localhost") return "Unknown host"
        if (request.path() == "/device") return null
        val given = request.header(HttpHeaders.Authorization).orEmpty()
        return if (MessageDigest.isEqual(given.toByteArray(), "Bearer ${home.token}".toByteArray())) null else "Missing or wrong token"
    }

    private suspend fun play(call: ApplicationCall, body: PlayBody) {
        val root = observability.tracer.start("Play requested", attributes = mapOf("patternId" to body.patternId))
        try {
            val compiled = library.compile(body.script?.toString() ?: GlyphScripts.encode(library.require(body.patternId ?: throw Refusal(ErrorCode.PATTERN_NOT_FOUND, "Say what to play"))))
            if (!compiled.ok) throw library.refusal(compiled)
            val result = player.play(compiled.script!!.copy(extends = null), Origin.CLI, body.priority, root.context)
            root.end(if (result.errorCode != null) SpanStatus.ERROR else if (result.suppressed != null) SpanStatus.SUPPRESSED else SpanStatus.OK, result.errorCode)
            call.respond(result)
        } catch (error: Refusal) {
            root.end(SpanStatus.ERROR, error.errorCode)
            throw error
        }
    }

    private fun linkFacts(): List<Fact> {
        val phone = phones.connection ?: return listOf(Fact("Connection", "No phone", Tone.WARNING))
        return listOf(Fact("Connection", "${phone.hello.model}, app ${phone.hello.appVersion}", Tone.GOOD), Fact("Through", linkName(phone.path)), Fact("Since", phone.since.toString()), Fact("Protocol", "version $PROTOCOL_VERSION"))
    }

    private suspend fun bundle(): Map<String, String> {
        val phone = phones.phoneState()
        val environment = mapOf(
            "appVersion" to VERSION, "protocolVersion" to "$PROTOCOL_VERSION", "os" to "${System.getProperty("os.name")} ${System.getProperty("os.version")} ${System.getProperty("os.arch")}",
            "java" to System.getProperty("java.version"), "kotlin" to KotlinVersion.CURRENT.toString(), "phone" to (phones.connection?.hello?.let { "${it.model}, app ${it.appVersion}" } ?: "not connected"),
            "gitCommit" to (Daemon::class.java.getResource("/glyphkit-commit")?.readText()?.trim()?.ifEmpty { null } ?: "not built from a git checkout"),
            "libraries" to File(System.getProperty("java.class.path").split(File.pathSeparator).first()).parentFile?.list().orEmpty().filter { it.endsWith(".jar") }.sorted().joinToString(),
        )
        val extras = buildMap {
            put("configuration/rules.json", GlyphJson.encodeToString(home.rules))
            put("integrations/mcp-permissions.json", GlyphJson.encodeToString(home.permissions))
            put("glyph/device-profile.json", GlyphJson.encodeToString(DeviceProfile.PHONE_2A))
            if (phone != null) { put("glyph/scheduler.json", GlyphJson.encodeToString(phone.first)); put("glyph/hardware.json", GlyphJson.encodeToString(phone.second)) }
        }
        return DiagnosticExporter(observability).collect(environment, extras).files
    }

    private fun networkStatus() = NetworkStatus(home.network, network.port, network.hosts, network.problem)

    private suspend fun status(): DaemonStatus {
        val connection = phones.connection
        val state = phones.phoneState()
        val trip = observability.aggregates.total(Metric.TRANSPORT_ROUND_TRIP.name, TimeWindow.of(TimeRange.LAST_HOUR))
        return DaemonStatus(
            VERSION, PROTOCOL_VERSION, startedAt, home.devices.size,
            connection?.let { PhoneStatus(it.hello.model, it.hello.profileId, it.hello.appVersion, it.since, linkName(it.path)) },
            trip.takeIf { it.count > 0 }?.percentile(0.5), state?.first, state?.second,
        )
    }

    private class Handler(val call: ApplicationCall) {
        suspend inline fun <reified T> respond(value: T) = call.respond(value)
        fun limit() = (call.request.queryParameters["limit"]?.toIntOrNull() ?: 50).coerceIn(1, 500)
    }

    private suspend fun ApplicationCall.safely(block: suspend Handler.() -> Unit) = try {
        Handler(this).block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Refusal) {
        fail(if (error.errorCode == ErrorCode.PATTERN_NOT_FOUND) HttpStatusCode.NotFound else HttpStatusCode.BadRequest, error.errorCode, error.message.orEmpty(), error.problems)
    } catch (_: SerializationException) {
        fail(HttpStatusCode.BadRequest, ErrorCode.PROTOCOL_MALFORMED, "The request isn't in the expected form")
    } catch (_: IllegalArgumentException) {
        fail(HttpStatusCode.BadRequest, ErrorCode.PROTOCOL_MALFORMED, "A value in the request is out of range")
    } catch (error: Exception) {
        observability.crashes.reportNonFatal(error, "http")
        fail(HttpStatusCode.InternalServerError, ErrorCode.INTERNAL, ErrorCode.INTERNAL.hint)
    }

    override fun close() {
        sampler.cancel()
        network.close()
        server?.stop(200, 1_000)
        observability.analytics.track(EventType.DESKTOP_AGENT_STOPPED)
        observability.close()
    }
}

private suspend inline fun <reified T> ApplicationCall.respond(value: T, status: HttpStatusCode = HttpStatusCode.OK) =
    respondText(GlyphJson.encodeToString(value), ContentType.Application.Json, status)

private suspend fun ApplicationCall.fail(status: HttpStatusCode, code: ErrorCode, message: String, problems: List<Problem> = emptyList()) =
    respond(Failure(code, message, problems), status)
