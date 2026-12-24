package com.glyphkit.desktop.integrations

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Says what to add to another tool's settings. GlyphKit never edits those itself. */
object Setup {
    val names = listOf("claude-code", "codex", "gradle")

    /** Where this copy of GlyphKit is installed. The start script passes it on. */
    private val home: File = System.getProperty("app.home")?.let(::File)
        ?: File(Setup::class.java.protectionDomain.codeSource.location.toURI()).parentFile.parentFile

    private val events = listOf("SessionStart", "SessionEnd", "UserPromptSubmit", "Stop", "PermissionRequest", "PostToolUse", "SubagentStart", "SubagentStop", "Interrupt")
    private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  " }

    fun text(name: String, home: File = this.home): String? = when (name) {
        "claude-code" -> """
            |1. Let Claude Code use the tools:
            |
            |   claude mcp add --scope user glyphkit -- "$home/bin/glyphkit" mcp
            |
            |2. Merge this into ~/.claude/settings.json, next to any hooks you already have:
            |
            |${hooks(home, name, events + listOf("StopFailure", "PostToolUseFailure", "Notification"))}
            |
            |New sessions report from then on. Check with: glyphkit sessions
            |
        """.trimMargin()
        "codex" -> """
            |1. Let Codex use the tools:
            |
            |   codex mcp add glyphkit -- "$home/bin/glyphkit" mcp
            |
            |2. Merge this into ~/.codex/hooks.json. If your config.toml already has [hooks], add them there instead:
            |
            |${hooks(home, name, events)}
            |
            |3. Start codex and type /hooks. Codex skips new hooks until you have reviewed them there.
            |
            |Check with: glyphkit sessions
            |
        """.trimMargin()
        "gradle" -> """
            |Save this as ~/.gradle/init.d/glyphkit.init.gradle. Every build then reports, also those Android Studio runs:
            |
            |initscript {
            |    dependencies { classpath files("$home/integrations/glyphkit-gradle.jar") }
            |}
            |beforeSettings { it.pluginManager.apply(com.glyphkit.gradle.GlyphKitPlugin) }
            |
            |Only for one project? Pass it to the build instead: ./gradlew -I <that file> build
            |
        """.trimMargin()
        else -> null
    }

    fun hooks(home: File, source: String, events: List<String>): String = pretty.encodeToString(
        JsonObject.serializer(),
        buildJsonObject {
            put("hooks", JsonObject(events.associateWith { event -> buildJsonArray { addJsonObject { putJsonArray("hooks") { add(hook(home, source, event)) } } } }))
        },
    )

    private fun hook(home: File, source: String, event: String) = buildJsonObject {
        put("type", "command")
        put("command", "\"$home/bin/glyphkit-hook\" $source")
        // The agent may exit right after these, which would cut off a hook in the background.
        if (event !in setOf("Stop", "StopFailure", "SessionEnd", "Interrupt")) put("async", true)
        put("timeout", 5)
    }
}
