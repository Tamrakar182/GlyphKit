package com.glyphkit.glyphscript

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonTransformingSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val GLYPHSCRIPT_VERSION = 1

/**
 * A light animation described as data. Nothing in it is executed: effects are named, and the only
 * formulas allowed are the bounded numeric ones in [Expression].
 */
@Serializable
data class GlyphScript(
    val schemaVersion: Int = GLYPHSCRIPT_VERSION,
    val id: String? = null,
    val name: String,
    val description: String = "",
    /** Id of a saved pattern to start from. Fields given here replace the inherited ones. */
    val extends: String? = null,
    val devices: List<String> = listOf(DeviceProfile.PHONE_2A.id),
    /** Length of one play. */
    val durationMs: Int = 2000,
    /** How often to play. 0 repeats until something stops it. */
    val repeatCount: Int = 1,
    val playback: Playback = Playback.FORWARD,
    /** Scales the whole pattern, from 0 to 1. */
    val brightness: Double = 1.0,
    val seed: Long = 1,
    /** Named sets of channels, such as `"tips": "C1,C24"`. */
    val groups: Map<String, String> = emptyMap(),
    val parameters: Map<String, Parameter> = emptyMap(),
    val tracks: List<Track>,
)

@Serializable enum class Playback { FORWARD, REVERSE, ALTERNATE }
@Serializable enum class Direction { FORWARD, REVERSE }
@Serializable enum class Arrangement { PARALLEL, SEQUENCE }
@Serializable enum class Blend { REPLACE, MAXIMUM, ADD, MULTIPLY, AVERAGE }
@Serializable enum class ParameterType { NUMBER }

/** Values GlyphKit can feed into a pattern while it plays. */
@Serializable
enum class RuntimeInput {
    TASK_PROGRESS, TASK_DURATION_SECONDS, ACTIVE_TASKS, ACTIVE_SUBAGENTS, BUILD_DURATION_SECONDS,
    CONNECTION_LATENCY_MS, BATTERY_PERCENT, CURRENT_HOUR,
}

@Serializable
data class Parameter(
    val type: ParameterType = ParameterType.NUMBER,
    val minimum: Double,
    val maximum: Double,
    val default: Double,
    /** Where the value comes from. Without it, the caller supplies the value by name. */
    val source: RuntimeInput? = null,
)

/** Maps a parameter onto a property, in a straight line between the two ranges. */
@Serializable
data class Binding(val parameter: String, val inputRange: List<Double>, val outputRange: List<Double>)

/**
 * Either one effect on some channels, or, when [children] is set, a group of tracks.
 * [durationMs] is one run of the effect and defaults to the time left in the pattern or group.
 */
@Serializable
data class Track(
    val target: String = "ALL",
    val effect: Effect? = null,
    val children: List<Track> = emptyList(),
    val arrangement: Arrangement = Arrangement.PARALLEL,
    val startMs: Int = 0,
    val delayMs: Int = 0,
    val durationMs: Int? = null,
    val repeatCount: Int = 1,
    val playback: Playback = Playback.FORWARD,
    val direction: Direction = Direction.FORWARD,
    /** Shifts the start of the cycle, from 0 to 1. */
    val phase: Double = 0.0,
    /** Spreads the cycle across the channels, from 0 (together) to 1 (one full cycle apart). */
    val spread: Double = 0.0,
    val speed: Double = 1.0,
    val easing: Easing = Easing.LINEAR,
    val minimumBrightness: Double = 0.0,
    val maximumBrightness: Double = 1.0,
    val opacity: Double = 1.0,
    val blend: Blend = Blend.MAXIMUM,
    /** Channels in the fading tail of moving effects. */
    val tailLength: Double = 6.0,
    /** Channels in the bright part of moving effects. */
    val width: Double = 3.0,
    /** Heads in CHASE, drops in RAIN, waves in SINE_WAVE. */
    val count: Int = 3,
    /** Share of channels lit at a time in SPARKLE. */
    val density: Double = 0.25,
    /** Fixed fill for PROGRESS. Without it the effect fills over its own duration. */
    val progress: Double? = null,
    val seed: Long? = null,
    val keyframes: List<Keyframe> = emptyList(),
    val speedBinding: Binding? = null,
    val bindings: Map<Property, Binding> = emptyMap(),
    /** Formulas over parameters and `t`, the position in the play from 0 to 1. */
    val expressions: Map<Property, String> = emptyMap(),
)

/** What a binding or an expression can drive, with the range its result is held to. */
@Serializable
enum class Property(val range: ClosedFloatingPointRange<Double>) {
    speed(0.05..8.0), minimumBrightness(0.0..1.0), maximumBrightness(0.0..1.0), opacity(0.0..1.0),
    tailLength(0.0..26.0), width(0.5..26.0), progress(0.0..1.0), phase(0.0..1.0),
}

@Serializable
data class Keyframe(
    /** Position in the track from 0 to 1. */
    val at: Double,
    val brightness: Double,
    /** How to move from this keyframe to the next. */
    val easing: Easing = Easing.LINEAR,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
enum class Effect(val summary: String, val uses: Set<String> = emptySet(), val spatial: Boolean = false) {
    PULSE("A quick rise and a slow fall."),
    DOUBLE_PULSE("Two quick pulses, then a rest."),
    @JsonNames("BREATHING") BREATHE("A smooth swell and fade, like breathing."),
    HEARTBEAT("A strong beat, a softer one, then a rest."),
    WAVE("One soft crest travelling along the channels and wrapping round.", setOf("width"), true),
    SINE_WAVE("A repeating wave across all the channels, moving along them.", setOf("count"), true),
    SWEEP("A soft-edged band passing from one end to the other.", setOf("width"), true),
    REVERSE_SWEEP("SWEEP from the far end.", setOf("width"), true),
    COMET("A bright head with a fading tail that leaves at the end.", setOf("tailLength"), true),
    METEOR("A comet that speeds up and sheds sparks.", setOf("tailLength", "seed"), true),
    CHASE("Evenly spaced heads running round and round.", setOf("count", "tailLength"), true),
    SPARKLE("Random twinkles, the same ones every time for the same seed.", setOf("density", "seed"), true),
    RAIN("Drops that land at random places and spread a little.", setOf("count", "seed"), true),
    BOUNCE("A dot that drops to the far end and bounces to rest.", setOf("width"), true),
    RIPPLE("A ring moving out from the middle.", setOf("width"), true),
    CASCADE("Channels switch on one after another, then off the same way.", emptySet(), true),
    PROGRESS("Fills the channels up to `progress`, or over time.", setOf("progress"), true),
    PENDULUM("A glow swinging from end to end, slowing at the turns.", setOf("width"), true),
    ALTERNATING("Odd and even channels taking turns.", emptySet(), true),
    FADE("Fades out. With direction REVERSE it fades in."),
    HOLD("Steady light."),
    COUNTDOWN("Starts full and empties.", emptySet(), true),
    @JsonNames("KNIGHT_RIDER") SCANNER("A light running back and forth with a tail behind it.", setOf("tailLength"), true),
    KEYFRAMES("Follows the brightness in `keyframes`.", setOf("keyframes")),
}

@Serializable
enum class EasingType { LINEAR, EASE_IN, EASE_OUT, EASE_IN_OUT, CUBIC_BEZIER, SPRING, BOUNCE, OVERSHOOT }

/** Written as a name such as `"EASE_IN"`, or as `{"type":"CUBIC_BEZIER","points":[x1,y1,x2,y2]}`. */
@Serializable(with = EasingSerializer::class)
data class Easing(val type: EasingType, val points: List<Double> = emptyList()) {
    companion object {
        val LINEAR = Easing(EasingType.LINEAR)
    }
}

@Serializable
private data class EasingFields(val type: EasingType, val points: List<Double> = emptyList())

private object EasingFieldsSerializer : JsonTransformingSerializer<EasingFields>(EasingFields.serializer()) {
    override fun transformDeserialize(element: JsonElement) =
        if (element is JsonPrimitive) buildJsonObject { put("type", element.content) } else element

    override fun transformSerialize(element: JsonElement): JsonElement {
        val fields = element as JsonObject
        return if (fields["type"] == JsonPrimitive(EasingType.CUBIC_BEZIER.name)) fields else fields.getValue("type")
    }
}

object EasingSerializer : KSerializer<Easing> {
    override val descriptor = EasingFieldsSerializer.descriptor
    override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: Easing) =
        EasingFieldsSerializer.serialize(encoder, EasingFields(value.type, value.points))

    override fun deserialize(decoder: kotlinx.serialization.encoding.Decoder): Easing =
        EasingFieldsSerializer.deserialize(decoder).let { Easing(it.type, it.points) }
}
