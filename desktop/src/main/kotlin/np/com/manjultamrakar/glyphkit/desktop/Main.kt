package np.com.manjultamrakar.glyphkit.desktop

import np.com.manjultamrakar.glyphkit.desktop.integrations.ProjectBody
import np.com.manjultamrakar.glyphkit.desktop.integrations.ProjectName
import np.com.manjultamrakar.glyphkit.desktop.integrations.Setup
import np.com.manjultamrakar.glyphkit.desktop.integrations.Step
import np.com.manjultamrakar.glyphkit.desktop.integrations.Tool
import np.com.manjultamrakar.glyphkit.desktop.mcp.DesignTools
import np.com.manjultamrakar.glyphkit.desktop.mcp.DiagnosticTools
import np.com.manjultamrakar.glyphkit.desktop.mcp.McpServer
import np.com.manjultamrakar.glyphkit.desktop.mcp.Permission
import np.com.manjultamrakar.glyphkit.desktop.mcp.ToolAnswer
import np.com.manjultamrakar.glyphkit.desktop.mcp.Toolbox
import np.com.manjultamrakar.glyphkit.device.ConnectionState
import np.com.manjultamrakar.glyphkit.device.Pairing
import np.com.manjultamrakar.glyphkit.device.PairingStore
import np.com.manjultamrakar.glyphkit.device.PhoneClient
import np.com.manjultamrakar.glyphkit.engine.insights.LiveSession
import np.com.manjultamrakar.glyphkit.engine.playback.GlyphEngine
import np.com.manjultamrakar.glyphkit.engine.playback.PlaybackReport
import np.com.manjultamrakar.glyphkit.engine.playback.SimulatedGlyph
import np.com.manjultamrakar.glyphkit.engine.playback.Stage
import np.com.manjultamrakar.glyphkit.engine.protocol.DEFAULT_PORT
import np.com.manjultamrakar.glyphkit.engine.protocol.PROTOCOL_VERSION
import np.com.manjultamrakar.glyphkit.engine.rules.Activity
import np.com.manjultamrakar.glyphkit.engine.rules.RuleDecision
import np.com.manjultamrakar.glyphkit.engine.library.RuleAction
import np.com.manjultamrakar.glyphkit.engine.protocol.NetworkPath
import np.com.manjultamrakar.glyphkit.engine.rules.Rule
import np.com.manjultamrakar.glyphkit.engine.rules.RuleOutcome
import np.com.manjultamrakar.glyphkit.glyphscript.DeviceProfile
import np.com.manjultamrakar.glyphkit.observability.LocalObservability
import np.com.manjultamrakar.glyphkit.observability.api.AnalyticsEvent
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.ObservedApp
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.SpanStatus
import np.com.manjultamrakar.glyphkit.observability.diagnostics.DiagnosticBundle
import np.com.manjultamrakar.glyphkit.observability.inspector.TraceSummary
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
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

private open class Stop(message: String) : Exception(message)
private class NotRunning : Stop("The desktop agent isn't running. Start it with glyphkit start.")

private const val APP_HELP = "https://github.com/Tamrakar182/GlyphKit#install-the-phone-app"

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
        if (rest.firstOrNull() in setOf("--help", "-h")) return print(Commands.help(arguments.first()) ?: throw Stop(unknown(arguments.first())))
        when (arguments.firstOrNull()) {
            "setup" -> setup(rest)
            "doctor" -> doctor()
            "start" -> start()
            "quit" -> quit()
            "completions" -> print(Commands.completions(rest.firstOrNull().orEmpty()) ?: throw Stop("Name one of: bash, zsh, fish"))
            "version", "--version", "-v" -> println("glyphkit $VERSION")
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
            "mcp" -> mcp(rest)
            null, "help", "--help", "-h" -> print(rest.firstOrNull()?.let { Commands.help(it) ?: throw Stop(unknown(it)) } ?: Commands.help(::bold))
            else -> throw Stop(unknown(arguments.first()))
        }
    }

    private fun unknown(name: String) = "There is no command \"$name\"." + (Commands.closest(name)?.let { " Did you mean $it?" } ?: " Run glyphkit help.")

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
        while (!daemon.quitting.await(10, TimeUnit.SECONDS)) {
            if (System.getenv("GLYPHKIT_NO_ADB") == null && Adb.available && home.devices.isNotEmpty() && daemon.phones.connection == null) Adb.connect(port)
        }
        Thread.sleep(200)
    }

    private fun running(): DaemonStatus? = try { status0() } catch (_: NotRunning) { null }

    private val usual = System.getenv("GLYPHKIT_HOME") == null && System.getenv("GLYPHKIT_PORT") == null
    private val homebrew = System.getenv("GLYPHKIT_INSTALL") != null && usual

    private fun start() {
        running()?.let { return println("The desktop agent is already running, since ${time(it.startedAt)}.") }
        val log = File(home.directory, "daemon.log")
        var atLogin = homebrew
        if (homebrew) {
            Setup.output(listOf("brew", "services", "restart", "glyphkit")) ?: throw Stop("Homebrew couldn't start it. Run brew services restart glyphkit to see why, or glyphkit daemon to run it in this window.")
        } else if (Windows.here) {
            val agent = Windows.agent(Setup.installedAt)
            if (usual && agent.size == 1) atLogin = Setup.output(Windows.startAtLogin(agent.single())) != null
            ProcessBuilder(agent).redirectInput(File("NUL")).redirectOutput(log).redirectErrorStream(true).start()
        } else {
            ProcessBuilder("sh", "-c", "trap '' INT HUP; exec \"\$0\" daemon", "${Setup.installedAt}/bin/glyphkit").redirectInput(File("/dev/null")).redirectOutput(log).redirectErrorStream(true).start()
        }
        repeat(75) {
            Thread.sleep(200)
            if (running() != null) return println("The desktop agent is running${if (atLogin) ", and starts by itself when you log in" else ""}. Stop it with glyphkit quit.")
        }
        throw Stop("The desktop agent didn't start. Run glyphkit daemon to see why.")
    }

    private fun quit() {
        if (running() == null) return println("The desktop agent isn't running.")
        post<JsonObject>("/quit")
        repeat(50) { if (running() == null) return println("The desktop agent has stopped."); Thread.sleep(100) }
        throw Stop("The desktop agent is still stopping. Check with glyphkit status.")
    }

    private val terminal: Boolean by lazy {
        val console = System.console() ?: return@lazy false
        runCatching { console.javaClass.getMethod("isTerminal").apply { isAccessible = true }.invoke(console) as Boolean }.getOrDefault(true)
    }
    private fun bold(text: String) = if (terminal && System.getenv("NO_COLOR") == null && (!Windows.here || System.getenv("WT_SESSION") != null)) "\u001b[1m$text\u001b[0m" else text

    private fun agree(question: String): Boolean {
        print("$question [Y/n] ")
        System.out.flush()
        return (readlnOrNull() ?: throw Stop("")).trim().lowercase() in setOf("", "y", "yes")
    }

    private fun setup(rest: List<String>) {
        val options = rest.filter { it.startsWith("-") }.toSet()
        (options - setOf("--yes", "-y", "--print", "--remove")).firstOrNull()?.let { throw Stop("Unknown option $it. Run glyphkit help setup.") }
        val name = rest.firstOrNull { !it.startsWith("-") }
        if (name == null) {
            if (options.isNotEmpty()) throw Stop("Name a tool: ${Tool.entries.joinToString { it.id }}")
            return guide()
        }
        val tool = Tool.entries.firstOrNull { it.id == name } ?: throw Stop("Name one of: ${Tool.entries.joinToString { it.id }}")
        val remove = "--remove" in options
        val setup = Setup.here()
        val steps = if (remove) setup.disconnect(tool) else setup.connect(tool)
        if (steps.isEmpty()) return println("${tool.label} is ${if (remove) "not connected" else "already connected"}.")
        show(setup, steps, details = "--print" in options)
        if ("--print" in options) return
        if (options.none { it == "--yes" || it == "-y" }) {
            if (!terminal) throw Stop("Nothing was changed. Add --yes to do this, or --print to see every detail.")
            if (!agree("Do this?")) return println("Nothing was changed.")
        }
        carryOut(setup, tool, steps, remove)
    }

    private fun show(setup: Setup, steps: List<Step>, details: Boolean) {
        for (step in steps) {
            println("  - ${step.what}")
            when (step) {
                is Step.Edit -> { println("    ${step.file}${if (setup.keepsCopy(step)) ", keeping a copy as ${setup.copyOf(step.file).name}" else ""}"); if (details) println((step.after ?: "(deleted)").trimEnd().prependIndent("      ")) }
                is Step.Run -> println("    ${Setup.shown(step.command)}")
                is Step.ByHand -> println(step.text.prependIndent("      "))
            }
        }
    }

    private fun carryOut(setup: Setup, tool: Tool, steps: List<Step>, remove: Boolean = false) {
        for (step in steps) try { setup.apply(step) } catch (error: IllegalStateException) { throw Stop(error.message.orEmpty()) } catch (error: IOException) { throw Stop("Couldn't change a file: ${error.message}") }
        if (steps.any { it is Step.ByHand }) println("${tool.label}: done, except for what is marked to do by hand.")
        else println(if (remove) "${tool.label} is disconnected." else "${tool.label} is connected. ${setup.afterwards(tool)}")
    }

    private fun guide() {
        if (!terminal) throw Stop("glyphkit setup asks questions, so run it in a terminal. To connect one tool without questions: glyphkit setup <${Tool.entries.joinToString(" | ") { it.id }}> --yes")
        println(bold("1. The desktop agent"))
        start()

        println("\n${bold("2. Your phone")}")
        if (status0().phone != null) println("It's connected.")
        else if (status0().pairedPhones > 0) println("It's paired, but not connected now. Open GlyphKit on it.")
        else if (!Adb.available) println("The first connection goes through USB and needs adb${if (homebrew) ": brew install --cask android-platform-tools" else if (Windows.here) ": winget install Google.PlatformTools" else ""}. Install it, then run glyphkit setup again.")
        else {
            while (Adb.phones().isEmpty()) if (!agree("Turn on USB debugging, plug the phone in and accept the question on its screen. Ready?")) break
            when {
                Adb.phones().isEmpty() -> println("Skipped. Run glyphkit setup again when you have the phone.")
                Adb.phones().none(Adb::hasApp) -> println("GlyphKit isn't on the phone yet. Install the app, then run glyphkit setup again: $APP_HELP")
                else -> try { pair() } catch (stop: Stop) { println(stop.message) }
            }
        }
        if (status0().phone != null && get<NetworkStatus>("/network").paths.isEmpty() && agree("Let the phone connect over Wi-Fi too, so you can unplug it? The connection is encrypted.")) {
            try { network("wifi") } catch (stop: Stop) { println(stop.message) }
        }

        println("\n${bold("3. Your tools")}")
        val setup = Setup.here()
        val found = Tool.entries.filter(setup::installed)
        if (found.isEmpty()) println("None of these are on this computer: ${Tool.entries.joinToString { it.label }}.")
        for (tool in found) {
            val steps = setup.connect(tool)
            if (steps.isEmpty()) { println("${tool.label} is connected."); continue }
            println("${tool.label}:")
            show(setup, steps, details = false)
            if (agree("Do this?")) try { carryOut(setup, tool, steps) } catch (stop: Stop) { println(stop.message) }
        }

        println("\n${bold("4. Try it")}")
        if (waitForPhone() == null) return println("Once the phone is connected: glyphkit play midnight-comet")
        if (agree("Play a pattern on the phone now?")) try {
            play("midnight-comet")
            println("Look at the back of the phone. If it stays dark, open \"Test the lights\" in the app. glyphkit stop ends it.")
        } catch (stop: Stop) { println(stop.message) }
    }

    private fun waitForPhone(): PhoneStatus? {
        repeat(10) { status0().let { status -> status.phone?.let { return it }; if (status.pairedPhones == 0) return null }; Thread.sleep(500) }
        return null
    }

    private fun doctor() {
        var problems = 0
        fun good(text: String) = println("  ok   $text")
        fun note(text: String) = println("  --   $text")
        fun bad(text: String, fix: String) { problems++; println("  !!   $text\n       $fix") }
        val status = running()
        if (status == null) bad("The desktop agent isn't running", "Run glyphkit start") else {
            if (status.version == VERSION) good("The desktop agent is running") else bad("The desktop agent is version ${status.version}, this is $VERSION", "Run glyphkit quit, then glyphkit start")
            val phone = status.phone
            when {
                phone != null -> good("${phone.model} is connected${phone.path?.let { " over $it" }.orEmpty()}")
                status.pairedPhones == 0 -> bad("No phone is paired", "Run glyphkit setup")
                else -> bad("The phone isn't connected", "Open GlyphKit on it. Plug it in if you never ran glyphkit network wifi")
            }
            status.hardware?.lastError?.let { bad("The lights reported $it", "Open \"Test the lights\" in the app") }
            if (status.scheduler?.quietNow == true) note("Quiet hours are on, so nothing plays by itself")
            get<NetworkStatus>("/network").problem?.let { bad(it, "Run glyphkit network to see the addresses") }
        }
        if (Adb.available) good("adb is there for connecting over USB") else note("adb isn't installed. Only a USB connection needs it")
        val setup = Setup.here()
        for (tool in Tool.entries) when {
            !setup.installed(tool) -> note("${tool.label} isn't on this computer")
            setup.connect(tool).isEmpty() -> good("${tool.label} is connected")
            setup.disconnect(tool).isEmpty() -> note("${tool.label} isn't connected. To connect it: glyphkit setup ${tool.id}")
            else -> bad("${tool.label} is connected to another copy of GlyphKit, or not completely", "Run glyphkit setup ${tool.id}")
        }
        if (problems > 0) throw Stop("\n$problems ${if (problems == 1) "thing needs" else "things need"} attention.")
        println("\nEverything is in order.")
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
        if (sessions.isEmpty()) println("No agent has reported anything since the desktop agent started. Connect one with glyphkit setup.")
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
        if (spans.map { it.node }.distinct().size > 1) println("Times are per step, each on its own device's clock.")
    }

    private fun mcp(rest: List<String>) {
        if (rest.isEmpty()) return runBlocking {
            val observability = LocalObservability(ObservedApp("desktop", "mcp", VERSION, PROTOCOL_VERSION), null)
            val library = Library(home, observability)
            val phones = Phones(home, library, observability)
            val tools = DesignTools(library, Player(phones), { emptyList() }, observability).tools + DiagnosticTools(observability, phones, Player(phones), library, { 0 }, { emptyList() }, Instant.now()).tools
            McpServer(Toolbox(tools, observability) { emptySet() }.infos, { call -> runCatching { post<ToolAnswer>("/mcp/call", GlyphJson.encodeToString(call)) }.getOrNull() }) { change ->
                val _ = runCatching { post<JsonObject>("/mcp/client", GlyphJson.encodeToString(change)) }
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
            throw NotRunning()
        }
        if (response.statusCode() == 200) return response.body()
        val failure = runCatching { GlyphJson.decodeFromString<Failure>(response.body()) }.getOrNull() ?: throw Stop("The desktop agent answered with ${response.statusCode()}.")
        throw Stop((listOf("${failure.errorCode}: ${failure.message}") + failure.problems.map { "  ${it.path}: ${it.message}" }).joinToString("\n"))
    }

    private fun time(at: Instant): String = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault()).format(at)
}
