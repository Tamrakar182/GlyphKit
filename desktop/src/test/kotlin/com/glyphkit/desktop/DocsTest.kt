package com.glyphkit.desktop

import com.glyphkit.glyphscript.Effect
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** The reference lists are written from the code. Update them with `./gradlew :desktop:test -PupdateDocs`. */
class DocsTest {
    private fun check(name: String, text: String) {
        val file = File(System.getProperty("glyphkit.docs"), name)
        if (System.getProperty("glyphkit.updateDocs") == "true") file.writeText(text)
        assertEquals(text, file.takeIf { it.exists() }?.readText(), "$name is out of date. Run ./gradlew :desktop:test -PupdateDocs")
    }

    private fun page(title: String, intro: String, head: String, rows: List<String>) =
        "# $title\n\n$intro\n\nThis page is generated from the code.\n\n$head\n${head.split('|').drop(1).dropLast(1).joinToString("|", "|", "|") { "---" }}\n${rows.joinToString("\n")}\n"

    @Test fun events() = check("EVENT_REGISTRY.md", page(
        "Event registry", "Every analytics event GlyphKit can record. A property that isn't listed is dropped before anything is stored.",
        "| Event | Group | Failure | Version | Properties |",
        EventType.entries.map { "| `$it` | ${it.category} | ${if (it.failure) "yes" else ""} | ${it.schemaVersion} | ${it.properties.joinToString { name -> "`$name`" }} |" },
    ))

    @Test fun errors() = check("ERROR_CODES.md", page(
        "Error codes", "Every failure GlyphKit reports, and what to try.", "| Code | Area | What to do |",
        ErrorCode.entries.map { "| `$it` | ${it.area} | ${it.hint} |" },
    ))

    @Test fun tools() = Rig().use { rig ->
        check("MCP_TOOLS.md", page(
            "MCP tools", "What an agent can ask GlyphKit. How to use them is in [AGENT_ANIMATIONS.md](AGENT_ANIMATIONS.md) and [MCP_DIAGNOSTICS.md](MCP_DIAGNOSTICS.md).",
            "| Tool | What it does | Changes something | Arguments (required in bold) |",
            rig.daemon.toolbox.infos.map { tool -> "| `${tool.name}` | ${tool.description} | ${if (tool.changes) "yes" else ""} | ${tool.properties.keys.joinToString { if (it in tool.required) "**`$it`**" else "`$it`" }} |" },
        ))
    }

    @Test fun effects() = check("ANIMATION_EFFECTS.md", page(
        "Animation effects", "The effects a GlyphScript track can use. How to use them is in [GLYPHSCRIPT.md](GLYPHSCRIPT.md).",
        "| Effect | What it looks like | Moves along the channels | Extra settings |",
        Effect.entries.map { "| `$it` | ${it.summary} | ${if (it.spatial) "yes" else ""} | ${it.uses.joinToString { name -> "`$name`" }} |" },
    ))
}
