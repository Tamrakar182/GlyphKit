package com.glyphkit.desktop

import com.glyphkit.desktop.integrations.ProjectBody
import com.glyphkit.desktop.integrations.ProjectName
import com.glyphkit.desktop.integrations.Setup
import com.glyphkit.desktop.mcp.DesignTools
import com.glyphkit.desktop.mcp.DiagnosticTools
import com.glyphkit.desktop.mcp.McpServer
import com.glyphkit.desktop.mcp.Permission
import com.glyphkit.desktop.mcp.ToolAnswer
import com.glyphkit.desktop.mcp.Toolbox
import com.glyphkit.device.ConnectionState
import com.glyphkit.device.Pairing
import com.glyphkit.device.PairingStore
import com.glyphkit.device.PhoneClient
import com.glyphkit.engine.insights.LiveSession
import com.glyphkit.engine.playback.GlyphEngine
import com.glyphkit.engine.playback.PlaybackReport
import com.glyphkit.engine.playback.SimulatedGlyph
import com.glyphkit.engine.playback.Stage
import com.glyphkit.engine.protocol.DEFAULT_PORT
import com.glyphkit.engine.protocol.PROTOCOL_VERSION
import com.glyphkit.engine.rules.Activity
import com.glyphkit.engine.rules.RuleDecision
import com.glyphkit.engine.library.RuleAction
import com.glyphkit.engine.protocol.NetworkPath
import com.glyphkit.engine.rules.Rule
import com.glyphkit.engine.rules.RuleOutcome
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.AnalyticsEvent
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.ObservedApp
import com.glyphkit.observability.api.SpanRecord
import com.glyphkit.observability.api.SpanStatus
import com.glyphkit.observability.diagnostics.DiagnosticBundle
import com.glyphkit.observability.inspector.TraceSummary
import java.io.File
import java.io.IOException
import java.net.BindException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

private const val HELP = """glyphkit: your development tools on your phone's lights

  daemon                     Run the desktop agent (keep it running)
  connect                    Let a phone on USB reach the desktop agent
  network [off | wifi | tailscale | both]
                             Let a paired phone connect without a cable
  pair                       Show a code to type into the phone app
  unpair                     Forget all phones
  status                     What is connected and what is playing
  patterns                   List the patterns
  play <id | file.json>      Play a pattern
  stop                       Lights off, now
  event <type> [--source s] [--project p] [--session s] [--task t] [--seconds n]
                             Pretend something happened, for example: event BUILD_SUCCEEDED --seconds 30
  rules                      List the rules
  rules restore              Put the built-in rules back as they were
  rule <id> <on | off | delete>
  rule <id> [--play pattern] [--min seconds] [--max seconds] [--pause seconds] [--source s] [--project p]
                             Change a rule. The word any lifts a condition
  why                        Explain the last decisions
  traces                     List recent traces
  trace <id | last>          Show one trace step by step
  events [--failures]        List recent events
  sessions                   Which agents are working, waiting or idle
  project [name]             Show or choose the name of the project in this folder
  setup <claude-code | codex | gradle>
                             Show what to add so that tool reports to GlyphKit
  diagnostics [file.zip]     List what a bug report would contain, or write it to a file
  mcp                        Serve the tools to an agent (its MCP settings run this)
  mcp clients                What each agent may do
  mcp allow <agent> <PERMISSION>
  mcp deny <agent> <PERMISSION>
  simulate                   Run a simulated phone on this computer
"""

/** A message for the person at the terminal, not a crash. */
private class Stop(message: String) : Exception(message)

fun main(arguments: Array<String>) {
    val port = System.getenv("GLYPHKIT_PORT")?.toIntOrNull() ?: DEFAULT_PORT
    try {
        Cli(Home(), port).run(arguments.toList())
        exitProcess(0)
    } catch (stop: Stop) {
        System.err.println(stop.message)
        exitProcess(1)
    }
}

private class Cli(private val home: Home, private val port: Int) {
    fun run(arguments: List<String>) {
        val rest = arguments.drop(1)
        when (arguments.firstOrNull()) {
            "daemon" -> daemon()
            "connect" -> connect()
            "network" -> network(rest.firstOrNull())
            "pair" -> pair()
            "unpair" -> { post<JsonObject>("/unpair"); println("Forgot all phones.") }
            "status" -> status()
            "patterns" -> for (it in get<List<PatternSummary>>("/patterns")) println("${it.id.padEnd(18)} ${it.description}")
            "play" -> play(rest.firstOrNull() ?: throw Stop("Say what to play, for example: glyphkit play midnight-comet"))
            "stop" -> { post<JsonObject>("/stop"); println("Stopped.") }
            "event" -> event(rest)
            "rules" -> when (rest.firstOrNull()) {
                null -> home.rules.forEach(::show)
                "restore" -> post<List<Rule>>("/rules", encode(RuleAction.Restore())).forEach(::show)
                else -> throw Stop("Use: glyphkit rules, or glyphkit rules restore")
            }
            "rule" -> rule(rest)
            "why" -> why()
            "traces" -> for (it in get<List<TraceSummary>>("/traces")) println("${time(it.start)}  ${it.traceId}  ${it.status.toString().padEnd(10)} ${it.name} (${it.spans} steps, ${it.nodes.joinToString(" and ")})")
            "trace" -> trace(rest.firstOrNull() ?: "last")
            "events" -> for (it in get<List<AnalyticsEvent>>("/events?failures=${"--failures" in rest}").asReversed()) println("${time(it.timestamp)}  ${it.node.padEnd(8)} ${it.type.toString().padEnd(30)} ${listOfNotNull(it.source, it.errorCode, it.properties["patternId"], it.properties["reason"]).joinToString(" ")}")
            "simulate" -> simulate()
            "sessions" -> sessions()
            "diagnostics" -> diagnostics(rest.firstOrNull())
            "project" -> println("This folder counts as project \"${post<ProjectName>("/project", GlyphJson.encodeToString(ProjectBody(File("").absolutePath, rest.joinToString(" ").ifBlank { null }))).name}\".")
            "setup" -> print(Setup.text(rest.firstOrNull().orEmpty()) ?: throw Stop("Name one of: ${Setup.names.joinToString()}"))
            "mcp" -> mcp(rest)
            null, "help", "--help", "-h" -> print(HELP)
            else -> throw Stop("Unknown command \"${arguments.first()}\". Run glyphkit help.")
        }
    }

    private fun daemon() {
        val daemon = try {
            Daemon(home, port).start()
        } catch (error: Exception) {
            if (generateSequence<Throwable>(error) { it.cause }.any { it is BindException }) throw Stop("Port $port is taken. The desktop agent may already be running: try glyphkit status.")
            throw error
        }
        Runtime.getRuntime().addShutdownHook(Thread { daemon.close() })
        println("The desktop agent is listening on 127.0.0.1:$port. Press Ctrl+C to stop it.")
        if (home.devices.isEmpty()) println("No phone is paired yet. Run glyphkit pair in another window.")
        while (true) {
            // Replugging the cable loses the route, so it is set up again while no phone is there.
            if (System.getenv("GLYPHKIT_NO_ADB") == null && Adb.available && home.devices.isNotEmpty() && daemon.phones.connection == null) Adb.connect(port)
            Thread.sleep(10_000)
        }
    }

    private fun connect() {
        if (!Adb.available) throw Stop("adb wasn't found. Install the Android platform tools or set ANDROID_HOME.")
        val phones = Adb.connect(port)
        if (phones.isEmpty()) throw Stop("No phone found. Plug it in, turn on USB debugging and accept the question on its screen.")
        println("${phones.size} phone${if (phones.size == 1) "" else "s"} can reach the desktop agent now. Open GlyphKit on the phone.")
    }

    private fun network(choice: String?) {
        val paths = when (choice) {
            null -> null
            "off" -> emptySet()
            "wifi" -> setOf(NetworkPath.WIFI)
            "tailscale" -> setOf(NetworkPath.TAILSCALE)
            "both" -> NetworkPath.entries.toSet()
            else -> throw Stop("Use: glyphkit network off, wifi, tailscale or both")
        }
        val now = if (paths == null) get<NetworkStatus>("/network") else post<NetworkStatus>("/network", GlyphJson.encodeToString(paths))
        if (now.paths.isEmpty()) return println("Phones can only connect through a cable. Change it with glyphkit network wifi, tailscale or both.")
        now.problem?.let { throw Stop(it) }
        println("A paired phone can connect over ${now.paths.joinToString(" and ") { it.label }}, encrypted, on port ${now.port}.")
        for (host in now.hosts) println("  ${host.path.label.padEnd(10)} ${host.host}")
        for (path in now.paths - now.hosts.map { it.path }.toSet()) println("  ${path.label.padEnd(10)} not connected on this computer now")
        println("The phone learns new addresses whenever it connects. The first time, that has to be through the cable.")
    }

    private fun pair() {
        val pairing = post<PairingCode>("/pair")
        if (Adb.available) Adb.connect(port)
        println("Type this code into GlyphKit on the phone within ${pairing.seconds / 60} minutes:\n\n    ${pairing.code.chunked(4).joinToString(" ")}\n")
        val before = status0().pairedPhones
        repeat(pairing.seconds) {
            Thread.sleep(1_000)
            val now = status0()
            if (now.pairedPhones > before || before > 0 && now.phone != null) { println("Paired."); return }
        }
        throw Stop("No phone used the code in time.")
    }

    private fun status0() = get<DaemonStatus>("/status")

    private fun status() {
        val status = status0()
        println("Desktop agent ${status.version}, running since ${time(status.startedAt)}")
        val phone = status.phone
        if (phone == null) return println(if (status.pairedPhones == 0) "No phone is paired. Run glyphkit pair." else "The phone isn't connected. Open GlyphKit on it, and plug it in if glyphkit network is off.")
        println("Phone ${phone.model} (${phone.profileId}), connected${phone.path?.let { " over $it" } ?: ""} since ${time(phone.connectedSince)}${status.roundTripMs?.let { ", round trip %.0f ms".format(it) } ?: ""}")
        status.hardware?.let { println("Lights through ${it.output}, ${if (it.sessionOpen) "in use" else "idle"}${it.lastError?.let { error -> ", last error $error" } ?: ""}") }
        status.scheduler?.let { state ->
            println(state.playing?.let { "Playing ${it.patternId}, ${state.queue.size} waiting" } ?: "Nothing is playing")
            if (state.quietNow) println("Quiet hours are on, so nothing plays by itself")
        }
    }

    private fun play(what: String) {
        val file = File(what)
        val body = if (what.endsWith(".json")) {
            if (!file.exists()) throw Stop("There is no file $what.")
            PlayBody(script = runCatching { GlyphJson.parseToJsonElement(file.readText()).jsonObject }.getOrElse { throw Stop("$what isn't valid JSON.") })
        } else PlayBody(what)
        val result = post<PlayResult>("/play", GlyphJson.encodeToString(body))
        when {
            result.errorCode != null -> throw Stop("${result.patternId} didn't play: ${result.errorCode}. ${result.message}\nSteps: glyphkit trace ${result.traceId}")
            result.suppressed != null -> println("${result.patternId} was held back: ${result.suppressed}")
            result.stage >= Stage.FRAME_SUBMITTED -> println("${result.patternId}: playing, the phone app has handed over the first frame")
            else -> println("${result.patternId}: the phone has it, but it hasn't started yet")
        }
        println("Steps: glyphkit trace ${result.traceId}")
    }

    private fun encode(action: RuleAction) = GlyphJson.encodeToString<RuleAction>(action)

    private fun show(rule: Rule) {
        val limits = listOfNotNull(
            rule.source?.let { "from $it" }, rule.project?.let { "in $it" }, rule.minDurationMs?.let { "at least ${it / 1000.0} s" }, rule.maxDurationMs?.let { "at most ${it / 1000.0} s" },
            rule.cooldownMs.takeIf { it > 0 }?.let { "pause ${it / 1000.0} s" },
        )
        println("${rule.id.padEnd(18)} ${if (rule.enabled) "on " else "off"} ${rule.events.joinToString(" or ")} plays ${rule.patternId}${if (limits.isEmpty()) "" else limits.joinToString(", ", " (", ")")}")
    }

    private fun rule(rest: List<String>) {
        val id = rest.firstOrNull() ?: throw Stop("Name a rule. glyphkit rules lists them.")
        val rule = get<List<Rule>>("/rules").firstOrNull { it.id == id } ?: throw Stop("There is no rule called \"$id\". glyphkit rules lists them.")
        val action = when (rest.getOrNull(1)) {
            null -> return show(rule)
            "on" -> RuleAction.Change(id, rule.settings.copy(enabled = true))
            "off" -> RuleAction.Change(id, rule.settings.copy(enabled = false))
            "delete" -> RuleAction.Delete(id)
            else -> RuleAction.Change(id, rest.drop(1).chunked(2).fold(rule.settings) { now, option ->
                val value = option.getOrNull(1) ?: throw Stop("${option[0]} needs a value.")
                val given = value.takeIf { it != "any" }
                fun time() = given?.let { it.toDoubleOrNull()?.times(1000)?.toLong() ?: throw Stop("${option[0]} needs a number of seconds, or any.") }
                when (option[0]) {
                    "--play" -> now.copy(patternId = value)
                    "--min" -> now.copy(minDurationMs = time())
                    "--max" -> now.copy(maxDurationMs = time())
                    "--pause" -> now.copy(cooldownMs = time() ?: 0)
                    "--source" -> now.copy(source = given)
                    "--project" -> now.copy(project = given)
                    else -> throw Stop("Unknown option ${option[0]}. Run glyphkit help.")
                }
            })
        }
        post<List<Rule>>("/rules", encode(action)).firstOrNull { it.id == id }?.let(::show) ?: println("Deleted $id. glyphkit rules restore brings the built-in ones back.")
    }

    private fun event(rest: List<String>) {
        val options = rest.drop(1).chunked(2).associate { it[0] to (it.getOrNull(1) ?: throw Stop("${it[0]} needs a value.")) }
        val type = rest.firstOrNull()?.let { name -> EventType.entries.firstOrNull { it.name.equals(name, true) } } ?: throw Stop("Name an event such as BUILD_SUCCEEDED or AGENT_TURN_STARTED.")
        val seconds = options["--seconds"]?.let { it.toDoubleOrNull() ?: throw Stop("--seconds needs a number.") }
        val activity = Activity(type = type, source = options["--source"] ?: "cli", project = options["--project"], sessionId = options["--session"], taskId = options["--task"], durationMs = seconds?.let { (it * 1000).toLong() })
        val decision = post<ActivityResult>("/activity", GlyphJson.encodeToString(activity)).decision
        println(decision.winner?.let { "${it.name}: plays ${it.patternId}" } ?: "No rule answers this. glyphkit why explains it.")
        decision.traceId?.let { println("Steps: glyphkit trace $it") }
    }

    private fun diagnostics(target: String?) {
        val bundle = DiagnosticBundle(get<Map<String, String>>("/diagnostics"))
        if (target != null) return println("Wrote ${bundle.writeTo(File(target)).absolutePath}. Nothing was sent anywhere; read it before you share it.")
        for ((name, text) in bundle.files) println("${"%8d".format(text.length)}  $name")
        println("Write it with glyphkit diagnostics glyphkit-diagnostics.zip, then open it to read every file.")
    }

    private fun sessions() {
        val sessions = get<List<LiveSession>>("/sessions")
        if (sessions.isEmpty()) println("No agent has reported anything since the desktop agent started. glyphkit setup shows how to connect one.")
        for (it in sessions) println("${it.source.padEnd(12)} ${it.state.toString().lowercase().padEnd(8)} since ${time(it.since)}  ${it.project ?: "-"}${if (it.subagents > 0) ", ${it.subagents} subagents" else ""}")
    }

    private fun why() {
        for (decision in get<List<RuleDecision>>("/decisions?limit=5")) {
            println("${time(decision.activity.at)}  ${decision.activity.type} from ${decision.activity.source}")
            if (decision.duplicate) println("  Ignored: the same event had already arrived")
            for (rule in decision.evaluations.filter { it.outcome != RuleOutcome.NOT_APPLICABLE }) {
                println("  ${rule.ruleName}: ${rule.outcome}${rule.outrankedBy?.let { " by $it" } ?: ""}")
                for (condition in rule.conditions) println("    $condition${if (!condition.passed && condition.actual != null) " (it was ${condition.actual})" else ""}")
            }
            if (!decision.duplicate && decision.evaluations.all { it.outcome == RuleOutcome.NOT_APPLICABLE }) println("  No rule is about this event")
        }
    }

    private fun trace(id: String) {
        val traceId = if (id == "last") get<List<TraceSummary>>("/traces?limit=1").firstOrNull()?.traceId ?: throw Stop("There are no traces yet.") else id
        val spans = get<List<SpanRecord>>("/traces/$traceId")
        if (spans.isEmpty()) throw Stop("There is no trace $traceId.")
        val parents = spans.associate { it.spanId to it.parentSpanId }
        println("Trace $traceId")
        for (span in spans) {
            val depth = generateSequence(parents[span.spanId]) { parents[it] }.count { it in parents }
            val status = if (span.status == SpanStatus.OK) "" else "  ${span.status}${span.errorCode?.let { " $it" } ?: ""}"
            println("${span.node.padEnd(8)}${"%9.1f ms".format(span.durationMs)}  ${"  ".repeat(depth)}${span.name}$status")
        }
        // The two clocks aren't in step, so no total across them is shown.
        if (spans.map { it.node }.distinct().size > 1) println("Times are per step, each on its own device's clock.")
    }

    private fun mcp(rest: List<String>) {
        if (rest.isEmpty()) return runBlocking {
            // The list is the same whether or not the agent is running, so tools never seem to vanish.
            val observability = LocalObservability(ObservedApp("desktop", "mcp", VERSION, PROTOCOL_VERSION), null)
            val library = Library(home, observability)
            val phones = Phones(home, library, observability)
            val tools = DesignTools(library, Player(phones), { emptyList() }, observability).tools + DiagnosticTools(observability, phones, Player(phones), library, { 0 }, { emptyList() }, Instant.now()).tools
            McpServer(Toolbox(tools, observability) { emptySet() }.infos, { call -> runCatching { post<ToolAnswer>("/mcp/call", GlyphJson.encodeToString(call)) }.getOrNull() }) { change ->
                runCatching { post<JsonObject>("/mcp/client", GlyphJson.encodeToString(change)) }
            }.run()
        }
        if (rest.first() == "clients") {
            println("By default an agent may:")
            for (it in Permission.DEFAULT) println("  ${it.name.padEnd(12)} ${it.summary}")
            for ((name, granted) in home.permissions) println("$name: ${granted.joinToString().ifEmpty { "nothing" }}")
            return
        }
        val permission = rest.getOrNull(2)?.let { name -> Permission.entries.firstOrNull { it.name.equals(name, true) } }
        if (rest.first() !in setOf("allow", "deny") || permission == null) throw Stop("Use: glyphkit mcp allow <agent> <${Permission.entries.joinToString("|")}>")
        val name = Toolbox.clean(rest[1])
        val now = home.permissions[name] ?: Permission.DEFAULT
        val granted = if (rest.first() == "allow") now + permission else now - permission
        post<JsonObject>("/mcp/permissions", GlyphJson.encodeToString(mapOf(name to granted)))
        println("$name may now: ${granted.joinToString().ifEmpty { "nothing" }}")
    }

    private fun simulate(): Unit = runBlocking {
        val store = object : PairingStore {
            private val file = File(home.directory, "simulated-phone.json")
            override val deviceId = "simulated-" + home.token.take(8)
            override var pairing: Pairing? = runCatching { GlyphJson.decodeFromString<Pairing>(file.readText()) }.getOrNull()
                set(value) { field = value; if (value == null) file.delete() else file.writeText(GlyphJson.encodeToString(value)) }
        }
        val reports = MutableSharedFlow<PlaybackReport>(extraBufferCapacity = 64)
        val observability = LocalObservability(ObservedApp("phone", "simulator", VERSION, PROTOCOL_VERSION), null)
        val scope = CoroutineScope(Dispatchers.Default)
        val engine = GlyphEngine(observability, SimulatedGlyph(keepFrames = 0), DeviceProfile.PHONE_2A, scope, onReport = { reports.tryEmit(it) })
        engine.start()
        val client = PhoneClient(observability, engine, reports, store, "Simulated Phone (2a)", VERSION, scope, port)
        // On the same computer and as the same user, the token already proves what the code would.
        val error = if (store.pairing == null) client.pair(post<PairingCode>("/pair").code) else null
        if (error != null) throw Stop("Couldn't pair: $error. ${error.hint}")
        client.start()
        launch { client.state.collect { println(if (it is ConnectionState.Connected) "Connected to ${it.desktopName}. Press Ctrl+C to stop." else "Connecting…") } }
        launch { reports.collect { println("${it.patternId}: ${it.suppressed ?: it.errorCode ?: it.ended ?: it.stage}") } }
        awaitCancellation()
    }

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
    private inline fun <reified T> get(path: String): T = GlyphJson.decodeFromString(call(path, null))
    private inline fun <reified T> post(path: String, body: String = ""): T = GlyphJson.decodeFromString(call(path, body))

    private fun call(path: String, body: String?): String {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/v1$path")).timeout(Duration.ofSeconds(20)).header("Authorization", "Bearer ${home.token}")
        if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body))
        val response = try {
            http.send(request.build(), HttpResponse.BodyHandlers.ofString())
        } catch (_: IOException) {
            throw Stop("The desktop agent isn't running. Start it with glyphkit daemon.")
        }
        if (response.statusCode() == 200) return response.body()
        val failure = runCatching { GlyphJson.decodeFromString<Failure>(response.body()) }.getOrNull() ?: throw Stop("The desktop agent answered with ${response.statusCode()}.")
        throw Stop((listOf("${failure.errorCode}: ${failure.message}") + failure.problems.map { "  ${it.path}: ${it.message}" }).joinToString("\n"))
    }

    private fun time(at: Instant): String = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(at)
}
