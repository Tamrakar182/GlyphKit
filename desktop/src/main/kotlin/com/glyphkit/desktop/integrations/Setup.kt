package com.glyphkit.desktop.integrations

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFileAttributeView
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class Tool(val id: String, val label: String, val command: String?) {
    CLAUDE_CODE("claude-code", "Claude Code", "claude"),
    CODEX("codex", "Codex", "codex"),
    OPENCODE("opencode", "OpenCode", "opencode"),
    ANTIGRAVITY("antigravity", "Antigravity", "agy"),
    GRADLE("gradle", "Gradle", null),
}

/** One thing to do to connect a tool, or to disconnect it. */
sealed interface Step {
    val what: String

    /** [after] is null to delete the file. */
    class Edit(override val what: String, val file: File, val before: String?, val after: String?) : Step
    class Run(override val what: String, val command: List<String>, val mayFail: Boolean = false) : Step

    /** Something GlyphKit can't do safely, with the text to add by hand. */
    class ByHand(override val what: String, val text: String) : Step
}

/**
 * Works out what has to change in another tool's settings. Nothing is written until [apply], which
 * the command only calls after the person has seen the steps and agreed.
 *
 * @param home where GlyphKit is installed, by a path that survives an update
 */
class Setup(private val home: File, private val user: File, private val environment: Map<String, String>, private val ask: (List<String>) -> String? = ::output) {
    private val glyphkit = "$home/bin/glyphkit"
    private val hook = "$home/bin/glyphkit-hook"
    private val claude = folder("CLAUDE_CONFIG_DIR", ".claude")
    private val codex = folder("CODEX_HOME", ".codex")
    private val gemini = File(user, ".gemini/config")
    private val openCode = File(environment["XDG_CONFIG_HOME"]?.ifEmpty { null }?.let(::File) ?: File(user, ".config"), "opencode")
    private val gradle = folder("GRADLE_USER_HOME", ".gradle")

    private fun folder(variable: String, usual: String) = environment[variable]?.ifEmpty { null }?.let(::File) ?: File(user, usual)

    fun installed(tool: Tool): Boolean = when (tool) {
        Tool.CLAUDE_CODE -> claude.isDirectory
        Tool.CODEX -> codex.isDirectory
        Tool.OPENCODE -> openCode.isDirectory
        Tool.ANTIGRAVITY -> listOf("antigravity", "antigravity-cli", "antigravity-ide").any { File(user, ".gemini/$it").isDirectory }
        Tool.GRADLE -> gradle.isDirectory
    } || onPath(tool)

    private fun onPath(tool: Tool) = tool.command != null && environment["PATH"].orEmpty().split(File.pathSeparator).any { File(it, tool.command).canExecute() }

    /** Empty when there is nothing left to do. */
    fun connect(tool: Tool): List<Step> = when (tool) {
        Tool.CLAUDE_CODE -> hooks(File(claude, "settings.json"), tool, EVENTS + CLAUDE_EVENTS) + server(tool)
        Tool.CODEX -> {
            val file = File(codex, "hooks.json")
            val inConfig = File(codex, "config.toml").takeIf { it.isFile }?.readLines().orEmpty().any { it.matches(Regex("""\s*\[\[?\s*hooks\s*(]|\.\s*(?!state)).*""")) }
            val steps = if (inConfig) listOf(Step.ByHand("Your config.toml already has hooks, so add these there", pretty(hookSettings(tool, EVENTS)))) else hooks(file, tool, EVENTS)
            steps + server(tool)
        }
        Tool.OPENCODE -> listOfNotNull(
            write(File(openCode, "plugins/glyphkit.js"), File(home, "integrations/glyphkit-opencode.js").readText().replace("\"__GLYPHKIT_HOOK__\"", JsonPrimitive(hook).toString()), "Add a small plugin that reports what OpenCode is doing"),
            openCodeServer(),
        )
        Tool.ANTIGRAVITY -> listOfNotNull(
            edit(File(gemini, "hooks.json"), "Add hooks that report what Antigravity is doing", { pretty(JsonObject(mapOf("glyphkit" to antigravityHooks()))) }) { JsonObject(it + ("glyphkit" to antigravityHooks())) },
            edit(File(gemini, "mcp_config.json"), SERVER, { pretty(JsonObject(mapOf("mcpServers" to JsonObject(mapOf("glyphkit" to stdioServer()))))) }) { it.with("mcpServers", "glyphkit", stdioServer()) },
        )
        Tool.GRADLE -> listOfNotNull(write(File(gradle, "init.d/glyphkit.init.gradle"), initScript(), "Add a script that makes every build report, also those Android Studio runs"))
    }

    fun disconnect(tool: Tool): List<Step> = when (tool) {
        Tool.CLAUDE_CODE -> hooks(File(claude, "settings.json"), tool, emptyList()) + noServer(tool)
        Tool.CODEX -> hooks(File(codex, "hooks.json"), tool, emptyList()) + noServer(tool)
        Tool.OPENCODE -> listOfNotNull(
            delete(File(openCode, "plugins/glyphkit.js")),
            openCodeConfig()?.let { file ->
                edit(file, NO_SERVER, { "Remove glyphkit from mcp" }) { all ->
                    val mcp = all["mcp"] as? JsonObject ?: return@edit all
                    val servers = mcp["servers"] as? JsonObject
                    JsonObject(all + ("mcp" to JsonObject((if (servers == null) mcp else mcp + ("servers" to JsonObject(servers - "glyphkit"))) - "glyphkit")))
                }
            },
        )
        Tool.ANTIGRAVITY -> listOfNotNull(
            File(gemini, "hooks.json").takeIf { it.isFile }?.let { file -> edit(file, "Remove GlyphKit's hooks", { "Remove glyphkit" }) { JsonObject(it - "glyphkit") } },
            File(gemini, "mcp_config.json").takeIf { it.isFile }?.let { file ->
                edit(file, NO_SERVER, { "Remove glyphkit from mcpServers" }) { all -> (all["mcpServers"] as? JsonObject)?.let { JsonObject(all + ("mcpServers" to JsonObject(it - "glyphkit"))) } ?: all }
            },
        )
        Tool.GRADLE -> listOfNotNull(delete(File(gradle, "init.d/glyphkit.init.gradle")))
    }

    /** What to do once the steps are done, if the tool wants something from the person. */
    fun afterwards(tool: Tool): String = when (tool) {
        Tool.CLAUDE_CODE -> "New Claude Code sessions report from now on."
        Tool.CODEX -> "Start codex and type /hooks: Codex skips new hooks until you have reviewed them there."
        Tool.OPENCODE -> "Restart OpenCode, and it reports from then on."
        Tool.ANTIGRAVITY -> "New Antigravity conversations report from now on. It doesn't tell anyone when it waits for an approval, so that can't show."
        Tool.GRADLE -> "The next build reports."
    }

    /** Throws [IllegalStateException] with a reason a person can act on. */
    fun apply(step: Step) = when (step) {
        is Step.ByHand -> Unit
        is Step.Run -> check(ask(step.command) != null || step.mayFail) { "This didn't work: ${shown(step.command)}" }
        is Step.Edit -> {
            // Settings are often links into a folder of dotfiles, which have to stay links.
            val file = if (step.file.exists()) step.file.toPath().toRealPath().toFile() else step.file
            check((if (file.exists()) file.readText() else null) == step.before) { "${step.file} changed in the meantime. Try again." }
            if (step.before != null && !ours(step.file)) Files.copy(file.toPath(), copyOf(file).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
            if (step.after == null) check(file.delete()) { "Couldn't delete $file" } else {
                file.parentFile.mkdirs()
                val temporary = File(file.parentFile, ".${file.name}.glyphkit")
                temporary.writeText(step.after)
                if (file.exists()) Files.getFileAttributeView(file.toPath(), PosixFileAttributeView::class.java)?.let { Files.setPosixFilePermissions(temporary.toPath(), it.readAttributes().permissions()) }
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            Unit
        }
    }

    /** Where the file as it was before is kept. */
    fun copyOf(file: File) = File(file.parentFile, "${file.name}.before-glyphkit")
    fun keepsCopy(step: Step) = step is Step.Edit && step.before != null && !ours(step.file)
    private fun ours(file: File) = file.name.startsWith("glyphkit.")

    private fun write(file: File, text: String, what: String): Step.Edit? {
        val before = file.takeIf { it.isFile }?.readText()
        return if (before == text) null else Step.Edit(what, file, before, text)
    }

    private fun delete(file: File) = file.takeIf { it.isFile }?.let { Step.Edit("Delete GlyphKit's file", it, it.readText(), null) }

    /** Leaves everything [change] doesn't touch as it was. A file with comments can't be rewritten without losing them. */
    private fun edit(file: File, what: String, byHand: () -> String, change: (JsonObject) -> JsonObject): Step? {
        val before = file.takeIf { it.isFile }?.readText()
        val now = if (before.isNullOrBlank()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(before) as JsonObject }.getOrNull()
            ?: return Step.ByHand("$file has comments or isn't plain JSON, so change it by hand", byHand())
        val after = change(now)
        return if (after == now) null else Step.Edit(what, file, before, pretty(after) + "\n")
    }

    // Hooks of Claude Code and Codex

    private fun hooks(file: File, tool: Tool, events: List<String>): List<Step> {
        if (events.isEmpty() && !file.isFile) return emptyList()
        val what = if (events.isEmpty()) "Remove GlyphKit's hooks" else "Add hooks that report what ${tool.label} is doing"
        return listOfNotNull(edit(file, what, { if (events.isEmpty()) "Remove every hook that runs glyphkit-hook" else pretty(hookSettings(tool, events)) }) { all ->
            val before = all["hooks"] as? JsonObject ?: JsonObject(emptyMap())
            val after = LinkedHashMap<String, JsonElement>()
            for (event in before.keys + events) merge(before[event], if (event in events) hook(tool, event) else null)?.let { after[event] = it }
            when {
                after == before -> all
                after.isEmpty() -> JsonObject(all - "hooks")
                else -> JsonObject(all + ("hooks" to JsonObject(after)))
            }
        })
    }

    /** Ours takes the place of an older one of ours, because Codex remembers reviewed hooks by position. */
    private fun merge(groups: JsonElement?, ours: JsonObject?): JsonElement? {
        if (groups != null && groups !is JsonArray) return groups
        var left = ours
        val kept = (groups as? JsonArray).orEmpty().mapNotNull { group ->
            val hooks = (group as? JsonObject)?.get("hooks") as? JsonArray ?: return@mapNotNull group
            if (hooks.none(::isOurs)) return@mapNotNull group
            val now = hooks.mapNotNull { if (isOurs(it)) left.also { left = null } else it }
            if (now.isEmpty()) null else JsonObject(group + ("hooks" to JsonArray(now)))
        }
        val all = kept + listOfNotNull(left?.let { JsonObject(mapOf("hooks" to JsonArray(listOf(it)))) })
        return if (all.isEmpty() && ours == null) null else JsonArray(all)
    }

    private fun isOurs(hook: JsonElement) = ((hook as? JsonObject)?.get("command") as? JsonPrimitive)?.contentOrNull.orEmpty().contains("glyphkit-hook")

    private fun hookSettings(tool: Tool, events: List<String>) = JsonObject(mapOf("hooks" to JsonObject(events.associateWith { merge(null, hook(tool, it))!! })))

    private fun hook(tool: Tool, event: String) = buildJsonObject {
        put("type", "command")
        put("command", "\"$hook\" ${tool.id}")
        // The agent may exit right after these, which would cut off a hook in the background.
        if (event !in setOf("Stop", "StopFailure", "SessionEnd", "Interrupt")) put("async", true)
        put("timeout", 5)
    }

    private fun antigravityHooks(): JsonObject {
        val run = buildJsonObject { put("type", "command"); put("command", "\"$hook\" ${Tool.ANTIGRAVITY.id}"); put("timeout", 5) }
        val questions = buildJsonArray { add(buildJsonObject { put("matcher", "ask_question"); putJsonArray("hooks") { add(run) } }) }
        return JsonObject(listOf("SessionStart", "PreInvocation", "Stop").associateWith { JsonArray(listOf(run)) } + mapOf("PreToolUse" to questions, "PostToolUse" to questions))
    }

    // MCP servers. Claude Code and Codex have a command for them, which knows their files best.

    private fun server(tool: Tool): List<Step> {
        val add = if (tool == Tool.CLAUDE_CODE) listOf("claude", "mcp", "add", "--scope", "user", "glyphkit", "--", glyphkit, "mcp") else listOf("codex", "mcp", "add", "glyphkit", "--", glyphkit, "mcp")
        val now = current(tool)
        if (now == glyphkit) return emptyList()
        if (!onPath(tool)) return listOf(Step.ByHand("The ${tool.command} command isn't on your PATH. Run this where it is", shown(add)))
        return (if (now != null) noServer(tool) else emptyList()) + Step.Run(SERVER, add)
    }

    private fun noServer(tool: Tool): List<Step> = when {
        current(tool) == null -> emptyList()
        tool == Tool.CLAUDE_CODE -> listOf(Step.Run(NO_SERVER, listOf("claude", "mcp", "remove", "glyphkit", "--scope", "user"), mayFail = true))
        else -> listOf(Step.Run(NO_SERVER, listOf("codex", "mcp", "remove", "glyphkit"), mayFail = true))
    }

    /** The command the tool starts for our server now. */
    private fun current(tool: Tool): String? = runCatching {
        if (tool == Tool.CLAUDE_CODE) {
            val file = environment["CLAUDE_CONFIG_DIR"]?.ifEmpty { null }?.let { File(it, ".claude.json") } ?: File(user, ".claude.json")
            (Json.parseToJsonElement(file.readText()) as JsonObject).at("mcpServers", "glyphkit", "command")
        } else if (onPath(tool)) ask(listOf("codex", "mcp", "get", "glyphkit", "--json"))?.let { (Json.parseToJsonElement(it) as JsonObject).at("transport", "command") } else null
    }.getOrNull()

    private fun stdioServer() = buildJsonObject { put("command", glyphkit); putJsonArray("args") { add("mcp") } }

    private fun openCodeConfig() = listOf("opencode.jsonc", "opencode.json").map { File(openCode, it) }.firstOrNull { it.isFile }

    /** Version 2 still reads the form of version 1, so that one is used unless the file already has the new one. */
    private fun openCodeServer(): Step? {
        val server = buildJsonObject { put("type", "local"); putJsonArray("command") { add(glyphkit); add("mcp") } }
        return edit(openCodeConfig() ?: File(openCode, "opencode.json"), SERVER, { pretty(JsonObject(mapOf("mcp" to JsonObject(mapOf("glyphkit" to server))))) }) { all ->
            val mcp = all["mcp"] as? JsonObject
            if (mcp?.get("servers") is JsonObject) JsonObject(all + ("mcp" to mcp.with("servers", "glyphkit", server))) else all.with("mcp", "glyphkit", server)
        }
    }

    private fun initScript() = """
        |initscript {
        |    dependencies { classpath files("$home/integrations/glyphkit-gradle.jar") }
        |}
        |beforeSettings { it.pluginManager.apply(com.glyphkit.gradle.GlyphKitPlugin) }
        |
    """.trimMargin()

    companion object {
        private const val SERVER = "Let it use GlyphKit's tools, to make animations and explain the lights"
        private const val NO_SERVER = "Remove GlyphKit's tools"
        private val EVENTS = listOf("SessionStart", "SessionEnd", "UserPromptSubmit", "Stop", "PermissionRequest", "PostToolUse", "SubagentStart", "SubagentStop", "Interrupt")
        private val CLAUDE_EVENTS = listOf("StopFailure", "PostToolUseFailure", "Notification")
        private val format = Json { prettyPrint = true; prettyPrintIndent = "  " }

        /** Where this copy is installed. A package manager passes a path that stays the same when it updates. */
        val installedAt: File = System.getenv("GLYPHKIT_INSTALL")?.ifEmpty { null }?.let(::File)
            ?: File(Setup::class.java.protectionDomain.codeSource.location.toURI()).parentFile.parentFile

        fun here() = Setup(installedAt, File(System.getProperty("user.home")), System.getenv())

        fun shown(command: List<String>) = command.joinToString(" ") { if (it.matches(Regex("[\\w./:=@-]+"))) it else "'$it'" }

        private fun pretty(json: JsonObject) = format.encodeToString(JsonObject.serializer(), json)
        private fun JsonObject.with(outer: String, name: String, value: JsonElement) = JsonObject(this + (outer to JsonObject((this[outer] as? JsonObject).orEmpty() + (name to value))))
        private fun JsonObject.at(vararg path: String): String? = (path.fold(this as JsonElement?) { now, key -> (now as? JsonObject)?.get(key) } as? JsonPrimitive)?.contentOrNull

        /** What a command prints, or null if it failed. */
        fun output(command: List<String>): String? = runCatching {
            val process = ProcessBuilder(command).redirectInput(ProcessBuilder.Redirect.from(File(if (File.separatorChar == '\\') "NUL" else "/dev/null"))).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            // A command that hangs is stopped, which also ends the reading below.
            val watch = Thread { if (!process.waitFor(30, TimeUnit.SECONDS)) process.destroyForcibly() }.apply { isDaemon = true; start() }
            val text = process.inputStream.bufferedReader().readText()
            watch.join()
            text.takeIf { process.exitValue() == 0 }
        }.getOrNull()
    }
}
