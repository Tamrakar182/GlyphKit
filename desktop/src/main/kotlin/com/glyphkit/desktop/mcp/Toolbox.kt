package com.glyphkit.desktop.mcp

import com.glyphkit.desktop.Refusal
import com.glyphkit.glyphscript.Problem
import com.glyphkit.observability.Observability
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventContext
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.SpanStatus
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable data class ToolCall(val client: String, val tool: String, val arguments: JsonObject = JsonObject(emptyMap()))
@Serializable data class ToolFailure(val errorCode: ErrorCode, val message: String, val hint: String, val problems: List<Problem> = emptyList())
/** [images] are PNGs in Base64. */
@Serializable data class ToolAnswer(val result: JsonElement? = null, val images: List<String> = emptyList(), val failure: ToolFailure? = null)
@Serializable data class ToolInfo(val name: String, val description: String, val changes: Boolean, val properties: JsonObject, val required: List<String>, val defs: JsonObject? = null)
@Serializable data class ClientChange(val client: String, val connected: Boolean)

/** Every tool call passes through here: permission, measurement and trace in one place. */
class Toolbox(tools: List<Tool<*>>, private val observability: Observability, private val permissions: (String) -> Set<Permission>) {
    private val tools = tools.associateBy { it.name }
    private val clients = ConcurrentHashMap<String, Int>()
    private val log = observability.logger("mcp")

    val infos: List<ToolInfo> = tools.map { ToolInfo(it.name, it.description, it.changes, it.schema.properties ?: JsonObject(emptyMap()), it.schema.required.orEmpty(), it.schema.defs) }

    fun changed(change: ClientChange) {
        val name = clean(change.client)
        clients.merge(name, if (change.connected) 1 else -1, Int::plus)
        clients.values.removeIf { it <= 0 }
        observability.metrics.gauge(Metric.MCP_CLIENTS, clients.values.sum().toDouble())
        observability.analytics.track(if (change.connected) EventType.MCP_CLIENT_CONNECTED else EventType.MCP_CLIENT_DISCONNECTED, properties = mapOf("client" to name))
    }

    suspend fun call(call: ToolCall): ToolAnswer {
        val client = clean(call.client)
        val tool = tools[call.tool]
        val label = tool?.name ?: "unknown"
        // Names of the arguments only: their values may hold anything.
        val span = observability.tracer.start("MCP tool called", attributes = mapOf("tool" to label, "client" to client, "arguments" to call.arguments.keys.joinToString().take(200)))
        val context = EventContext(span.context, integration = client)
        val about = mapOf("client" to client, "tool" to label)
        val before = System.nanoTime()
        observability.metrics.count(Metric.MCP_CALLS, label = label)
        observability.analytics.track(EventType.MCP_TOOL_CALLED, context, properties = about)
        val failure = try {
            if (tool == null) throw Refusal(ErrorCode.MCP_UNKNOWN_TOOL, "There is no tool called that")
            if (tool.permission !in permissions(client)) {
                observability.analytics.track(EventType.MCP_PERMISSION_REJECTED, context, errorCode = ErrorCode.MCP_PERMISSION_DENIED, properties = about + ("permission" to tool.permission))
                throw Refusal(ErrorCode.MCP_PERMISSION_DENIED, "$client may not ${tool.permission.summary}. The person can allow it with: glyphkit mcp allow $client ${tool.permission}")
            }
            val reply = withContext(Dispatchers.Default) { tool.call(Caller(client, span.context), call.arguments) }
            val took = System.nanoTime() - before
            observability.metrics.record(Metric.MCP_LATENCY, took / 1e6, label)
            observability.analytics.track(EventType.MCP_TOOL_COMPLETED, context, took / 1_000_000, properties = about)
            // Its shape only, for the inspector.
            span.attribute("answer", "${reply.json.toString().length} characters, ${reply.images.size} pictures").attribute("patternId", (call.arguments["patternId"] as? JsonPrimitive)?.content?.take(60)).end()
            return ToolAnswer(reply.json, reply.images.map(Base64.getEncoder()::encodeToString))
        } catch (error: CancellationException) {
            span.end(SpanStatus.CANCELLED)
            throw error
        } catch (error: Refusal) {
            if (error.errorCode == ErrorCode.MCP_INVALID_ARGUMENTS) observability.analytics.track(EventType.MCP_SCHEMA_VALIDATION_FAILED, context, errorCode = error.errorCode, properties = about)
            ToolFailure(error.errorCode, error.message.orEmpty(), error.errorCode.hint, error.problems)
        } catch (error: Exception) {
            observability.crashes.reportNonFatal(error, "mcp $label", context)
            ToolFailure(ErrorCode.INTERNAL, "The tool failed inside GlyphKit", ErrorCode.INTERNAL.hint)
        }
        observability.metrics.count(Metric.MCP_FAILURES, label = label)
        observability.metrics.record(Metric.MCP_LATENCY, (System.nanoTime() - before) / 1e6, label)
        observability.analytics.track(EventType.MCP_TOOL_FAILED, context, errorCode = failure.errorCode, properties = about)
        log.info("MCP_TOOL_FAILED", "$label: ${failure.errorCode}", context, about)
        span.end(SpanStatus.ERROR, failure.errorCode)
        return ToolAnswer(failure = failure)
    }

    companion object {
        /** Clients name themselves, so the name is trimmed to something harmless. */
        fun clean(name: String) = name.lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-').take(40).ifEmpty { "unnamed" }
    }
}
