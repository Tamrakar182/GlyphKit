package com.glyphkit.desktop.mcp

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialInfo
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What an agent reads about an argument. */
@OptIn(ExperimentalSerializationApi::class)
@SerialInfo
@Target(AnnotationTarget.PROPERTY)
annotation class About(val text: String)

/** JSON Schema written from the classes that read the JSON, so the two can't disagree. */
@OptIn(ExperimentalSerializationApi::class)
class Schema {
    private val definitions = LinkedHashMap<String, JsonObject?>()

    fun definitions() = JsonObject(definitions.mapValues { it.value!! })

    /** Properties and required names of [descriptor], for a tool's arguments. */
    fun properties(descriptor: SerialDescriptor): Pair<JsonObject, List<String>> {
        val names = descriptor.elementNames.toList()
        val properties = names.withIndex().associate { (i, name) ->
            val about = descriptor.getElementAnnotations(i).filterIsInstance<About>().firstOrNull()?.text
            val type = of(descriptor.getElementDescriptor(i))
            name to if (about == null) type else JsonObject(type + ("description" to JsonPrimitive(about)))
        }
        return JsonObject(properties) to names.filterIndexed { i, _ -> !descriptor.isElementOptional(i) }
    }

    fun of(descriptor: SerialDescriptor): JsonObject {
        val name = descriptor.serialName.removeSuffix("?")
        val kind = descriptor.kind
        return when {
            name.startsWith("kotlinx.serialization.json.Json") -> type("object")
            name.endsWith("EasingFields") -> buildJsonObject {
                put("description", "An easing name, or {\"type\":\"CUBIC_BEZIER\",\"points\":[x1,y1,x2,y2]}")
                putJsonArray("anyOf") { add(of(descriptor.getElementDescriptor(0))); add(type("object")) }
            }
            kind == PrimitiveKind.STRING -> type("string")
            kind == PrimitiveKind.BOOLEAN -> type("boolean")
            kind == PrimitiveKind.DOUBLE || kind == PrimitiveKind.FLOAT -> type("number")
            kind is PrimitiveKind -> type("integer")
            kind == SerialKind.ENUM -> buildJsonObject {
                put("type", "string")
                putJsonArray("enum") { descriptor.elementNames.forEach { add(it) } }
            }
            kind == StructureKind.LIST -> buildJsonObject { put("type", "array"); put("items", of(descriptor.elementDescriptors.first())) }
            kind == StructureKind.MAP -> buildJsonObject {
                put("type", "object")
                val key = descriptor.getElementDescriptor(0)
                if (key.kind == SerialKind.ENUM) put("propertyNames", of(key))
                put("additionalProperties", of(descriptor.getElementDescriptor(1)))
            }
            kind == StructureKind.CLASS -> {
                val short = name.substringAfterLast('.')
                if (short !in definitions) {
                    // Set first, because a track can hold tracks.
                    definitions[short] = null
                    val (properties, required) = properties(descriptor)
                    definitions[short] = buildJsonObject {
                        put("type", "object")
                        put("properties", properties)
                        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(it) } }
                        put("additionalProperties", false)
                    }
                }
                buildJsonObject { put("\$ref", "#/\$defs/$short") }
            }
            else -> error("No schema for $kind")
        }
    }

    private fun type(name: String) = buildJsonObject { put("type", name) }
}
