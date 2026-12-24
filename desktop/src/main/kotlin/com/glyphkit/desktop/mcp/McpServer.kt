package com.glyphkit.desktop.mcp

import com.glyphkit.desktop.VERSION
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.GlyphJson
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.server.StdioServerTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.asSink
import kotlinx.io.asSource
import kotlinx.io.buffered
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

private const val INSTRUCTIONS = """GlyphKit shows what development tools are doing on the lights at the back of a Nothing Phone.

To make an animation: read glyph_get_animation_schema and glyph_get_effect_catalog, write scripts, check them with glyph_validate_pattern, look at glyph_render_contact_sheet and improve them. Then show them on the phone with glyph_preview_variations and tell the person to choose there. When they have, read glyph_get_preview_feedback, then save and assign.

To find out why the lights did or didn't react: call glyph_diagnose_event. Report what it shows, and name what is missing instead of guessing."""

/** Speaks MCP on standard input and output, and passes each call to the desktop agent. */
class McpServer(private val tools: List<ToolInfo>, private val call: (ToolCall) -> ToolAnswer?, private val changed: (ClientChange) -> Unit) {
    @Volatile private var client: String? = null

    suspend fun run(input: InputStream = System.`in`, output: OutputStream = System.out) {
        // Anything else printed there would break the protocol.
        System.setOut(System.err)
        val server = Server(Implementation("glyphkit", VERSION), ServerOptions(ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false))), INSTRUCTIONS)
        val closed = CompletableDeferred<Unit>()
        for (tool in tools) {
            server.addTool(tool.name, tool.description, ToolSchema(properties = tool.properties, required = tool.required, defs = tool.defs), toolAnnotations = ToolAnnotations(readOnlyHint = !tool.changes, destructiveHint = false, openWorldHint = false)) { request ->
                // Since protocol 2026-07-28 there is no greeting. Every request carries the client's name instead.
                val sender = (request.params.meta?.json?.get("io.modelcontextprotocol/clientInfo") as? JsonObject)?.get("name") as? JsonPrimitive
                result(withContext(Dispatchers.IO) { met(sender?.contentOrNull); call(ToolCall(client ?: "unnamed", tool.name, request.params.arguments ?: JsonObject(emptyMap()))) })
            }
        }
        val session = server.createSession(StdioServerTransport(input.asSource().buffered(), output.asSink().buffered()))
        session.onInitialized { met(session.clientVersion?.name) }
        session.onClose { closed.complete(Unit) }
        closed.await()
        client?.let { changed(ClientChange(it, false)) }
    }

    @Synchronized private fun met(name: String?) {
        if (name == null || name == client) return
        val first = client == null
        client = name
        if (first) changed(ClientChange(name, true))
    }

    private fun result(answer: ToolAnswer?): CallToolResult {
        val failure = if (answer == null) ToolFailure(ErrorCode.DAEMON_UNREACHABLE, "The desktop agent isn't running", ErrorCode.DAEMON_UNREACHABLE.hint) else answer.failure
        if (failure != null) return CallToolResult(listOf(TextContent(GlyphJson.encodeToString(failure))), isError = true)
        return CallToolResult(listOf(TextContent(answer!!.result.toString())) + answer.images.map { ImageContent(it, "image/png") })
    }
}
