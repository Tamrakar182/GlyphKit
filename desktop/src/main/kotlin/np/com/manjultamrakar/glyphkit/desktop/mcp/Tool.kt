package np.com.manjultamrakar.glyphkit.desktop.mcp

import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer
import np.com.manjultamrakar.glyphkit.desktop.Refusal
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.TraceContext

@Serializable
enum class Permission(val summary: String) {
    DESIGN("read about the lights, make, check, draw and suggest patterns"),
    PREVIEW("play patterns on the phone, within its limits"),
    DIAGNOSTICS("read redacted logs, traces and measurements"),
    ASSIGN("choose which pattern answers an event"),
    ;

    companion object {
        val DEFAULT = setOf(DESIGN, PREVIEW, DIAGNOSTICS)
    }
}

class Reply(val json: JsonElement, val images: List<ByteArray> = emptyList())

inline fun <reified T> reply(value: T, vararg images: ByteArray) = Reply(GlyphJson.encodeToJsonElement(serializer<T>(), value), images.toList())

class Caller(val client: String, val trace: TraceContext)

class Tool<A>(val name: String, val description: String, val permission: Permission, val changes: Boolean, private val arguments: KSerializer<A>, private val run: suspend Caller.(A) -> Reply) {
    val schema: ToolSchema by lazy {
        val schema = Schema()
        val (properties, required) = schema.properties(arguments.descriptor)
        ToolSchema(properties = properties, required = required, defs = schema.definitions().takeIf { it.isNotEmpty() })
    }

    suspend fun call(caller: Caller, given: JsonObject): Reply {
        val parsed = try {
            strict.decodeFromJsonElement(arguments, given)
        } catch (error: SerializationException) {
            throw Refusal(ErrorCode.MCP_INVALID_ARGUMENTS, error.message.orEmpty().lineSequence().first().take(300))
        } catch (error: IllegalArgumentException) {
            throw Refusal(ErrorCode.MCP_INVALID_ARGUMENTS, error.message.orEmpty().lineSequence().first().take(300))
        }
        return caller.run(parsed)
    }

    private companion object {
        val strict = Json { ignoreUnknownKeys = false; explicitNulls = false }
    }
}

inline fun <reified A> tool(name: String, permission: Permission, description: String, changes: Boolean = false, noinline run: suspend Caller.(A) -> Reply) =
    Tool(name, description, permission, changes, serializer<A>(), run)

@Serializable class NoArguments
