package com.glyphkit.glyphscript

import kotlin.math.roundToInt
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

@Serializable enum class ProblemLevel { ERROR, WARNING }

@Serializable
data class Problem(val level: ProblemLevel, val path: String, val message: String)

/** The outcome of checking a script. [pattern] is only there when it is safe to play. */
class Compilation(val script: GlyphScript?, val problems: List<Problem>, val pattern: CompiledPattern?, val analysis: PatternAnalysis?) {
    val ok: Boolean get() = pattern != null
    val errors: List<Problem> get() = problems.filter { it.level == ProblemLevel.ERROR }
}

/** Reads, checks and compiles GlyphScript. This is the only way to get a [CompiledPattern]. */
object GlyphScripts {
    // Unknown fields are errors here: a mistyped name must not be silently ignored.
    private val strict = Json { ignoreUnknownKeys = false }

    @OptIn(ExperimentalSerializationApi::class)
    private val pretty = Json { prettyPrint = true; prettyPrintIndent = "  "; encodeDefaults = false }

    fun encode(script: GlyphScript): String {
        val body = pretty.encodeToJsonElement(GlyphScript.serializer(), script) as JsonObject
        return pretty.encodeToString(JsonObject.serializer(), JsonObject(mapOf("schemaVersion" to JsonPrimitive(script.schemaVersion)) + body))
    }

    /** [parents] finds the pattern named in `extends`. */
    fun compile(
        text: String,
        device: DeviceProfile = DeviceProfile.PHONE_2A,
        safety: SafetySettings = SafetySettings(),
        parents: (String) -> GlyphScript? = { null },
    ): Compilation {
        if (text.toByteArray().size > Limits.MAX_SCRIPT_BYTES) return failure("", "The script is larger than 64 KB")
        val script = try {
            strict.decodeFromJsonElement<GlyphScript>(inherit(strict.parseToJsonElement(text) as? JsonObject ?: return failure("", "A script must be a JSON object"), parents, 0))
        } catch (error: SerializationException) {
            return failure("", readable(error))
        } catch (error: IllegalArgumentException) {
            return failure("", readable(error))
        }
        return compile(script, device, safety)
    }

    fun compile(script: GlyphScript, device: DeviceProfile = DeviceProfile.PHONE_2A, safety: SafetySettings = SafetySettings()): Compilation {
        val problems = Validator(script, device).check().toMutableList()
        if (problems.any { it.level == ProblemLevel.ERROR }) return Compilation(script, problems, null, null)
        val limited = script.copy(brightness = minOf(script.brightness, safety.maxBrightness))
        if (limited.brightness < script.brightness) problems += warning("brightness", "Lowered to your limit of ${percent(safety.maxBrightness)}")
        val pattern = Compiler.compile(limited, device)
        if (pattern.leaves.size > Limits.MAX_LEAVES) {
            return Compilation(script, problems + error("tracks", "Expands to ${pattern.leaves.size} tracks; the limit is ${Limits.MAX_LEAVES}. Use fewer tracks or repeats"), null, null)
        }
        val analysis = Analyzer.analyze(pattern)
        if (analysis.flashesPerSecond > safety.maxFlashesPerSecond) {
            problems += error("tracks", "Flashes up to ${"%.1f".format(analysis.flashesPerSecond)} times a second; the limit is ${"%.0f".format(safety.maxFlashesPerSecond)}. Use a longer durationMs, a lower speed or a higher minimumBrightness")
        }
        if (analysis.channelFlashesPerSecond > Limits.MAX_CHANNEL_FLASHES) {
            problems += error("tracks", "Single lights blink up to ${"%.1f".format(analysis.channelFlashesPerSecond)} times a second; the limit is 5. Slow the effect down")
        }
        if (analysis.peakBrightness < 0.02) problems += warning("tracks", "Nothing is bright enough to see")
        if (script.repeatCount == 0) problems += warning("repeatCount", "Repeats until stopped, for at most ${safety.maxContinuousMinutes} minutes")
        val safe = problems.none { it.level == ProblemLevel.ERROR }
        return Compilation(script, problems, pattern.takeIf { safe }, analysis)
    }

    private fun inherit(child: JsonObject, parents: (String) -> GlyphScript?, depth: Int): JsonObject {
        val parentId = (child["extends"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return child
        require(depth < Limits.MAX_INHERITANCE) { "Patterns extend each other in a circle or more than ${Limits.MAX_INHERITANCE} deep" }
        val parent = parents(parentId) ?: throw IllegalArgumentException("Pattern \"$parentId\" in extends doesn't exist")
        val base = inherit(strict.encodeToJsonElement(GlyphScript.serializer(), parent) as JsonObject, parents, depth + 1)
        val parameters = JsonObject((base["parameters"] as? JsonObject).orEmpty() + (child["parameters"] as? JsonObject).orEmpty())
        return JsonObject(base - "id" + child + if (parameters.isEmpty()) emptyMap() else mapOf("parameters" to parameters))
    }

    private fun readable(error: Exception) = error.message.orEmpty().lineSequence().first()
        .replace("com.glyphkit.glyphscript.", "").take(300).ifEmpty { "The script isn't valid JSON" }

    private fun failure(path: String, message: String) = Compilation(null, listOf(error(path, message)), null, null)
}

internal fun error(path: String, message: String) = Problem(ProblemLevel.ERROR, path, message)
internal fun warning(path: String, message: String) = Problem(ProblemLevel.WARNING, path, message)
internal fun percent(value: Double) = "${(value * 100).roundToInt()}%"

internal class Validator(private val script: GlyphScript, private val device: DeviceProfile) {
    private val problems = mutableListOf<Problem>()

    private fun need(condition: Boolean, path: String, message: () -> String) {
        if (!condition) problems += error(path, message())
    }

    private fun unit(value: Double, path: String) = need(value in 0.0..1.0, path) { "Must be between 0 and 1, but is $value" }

    fun check(): List<Problem> {
        need(script.schemaVersion == GLYPHSCRIPT_VERSION, "schemaVersion") { "This version of GlyphKit reads schemaVersion $GLYPHSCRIPT_VERSION, not ${script.schemaVersion}" }
        need(script.name.isNotBlank() && script.name.length <= 60, "name") { "Give the pattern a name of up to 60 characters" }
        need(script.description.length <= 500, "description") { "Keep the description under 500 characters" }
        need(script.id == null || ID.matches(script.id), "id") { "Use lowercase letters, digits and dashes" }
        need(script.devices.any { it.equals(device.id, true) } || device == DeviceProfile.PHONE_2A_PLUS && DeviceProfile.PHONE_2A.id in script.devices, "devices") {
            "Made for ${script.devices.joinToString()}, not ${device.id}"
        }
        need(script.durationMs in Limits.MIN_DURATION_MS..Limits.MAX_DURATION_MS, "durationMs") { "Must be between ${Limits.MIN_DURATION_MS} and ${Limits.MAX_DURATION_MS} ms" }
        need(script.repeatCount in 0..Limits.MAX_REPEATS, "repeatCount") { "Must be between 0 (until stopped) and ${Limits.MAX_REPEATS}" }
        unit(script.brightness, "brightness")
        need(script.tracks.isNotEmpty(), "tracks") { "Add at least one track" }
        need(script.parameters.size <= Limits.MAX_PARAMETERS, "parameters") { "At most ${Limits.MAX_PARAMETERS} parameters are allowed" }
        for ((name, spec) in script.parameters) {
            val path = "parameters.$name"
            need(NAME.matches(name) && name != "t", path) { "Use letters and digits, starting with a letter; \"t\" is taken" }
            need(listOf(spec.minimum, spec.maximum, spec.default).all { it.isFinite() } && spec.minimum < spec.maximum, path) { "minimum must be below maximum" }
            need(spec.default in spec.minimum..maxOf(spec.minimum, spec.maximum), path) { "default must lie between minimum and maximum" }
        }
        for ((name, target) in script.groups) need(device.resolve(target, script.groups) != null, "groups.$name") { "Unknown channels \"$target\"" }
        val total = script.tracks.sumOf(::count)
        need(total <= Limits.MAX_LEAVES, "tracks") { "$total tracks; the limit is ${Limits.MAX_LEAVES}" }
        if (total <= Limits.MAX_LEAVES) script.tracks.forEachIndexed { i, track -> check(track, "tracks[$i]", 1) }
        return problems
    }

    private fun count(track: Track): Int = if (track.children.isEmpty()) 1 else track.children.sumOf(::count)

    private fun check(track: Track, path: String, depth: Int) {
        need(depth <= Limits.MAX_DEPTH, path) { "Groups are nested more than ${Limits.MAX_DEPTH} deep" }
        if (depth > Limits.MAX_DEPTH) return
        need(track.startMs >= 0 && track.delayMs >= 0, path) { "startMs and delayMs can't be negative" }
        need(track.startMs < script.durationMs, "$path.startMs") { "Starts after the pattern ends at ${script.durationMs} ms" }
        need(track.durationMs == null || track.durationMs in Limits.MIN_DURATION_MS..Limits.MAX_DURATION_MS, "$path.durationMs") { "Must be between ${Limits.MIN_DURATION_MS} and ${Limits.MAX_DURATION_MS} ms" }
        need(track.repeatCount in 0..Limits.MAX_REPEATS, "$path.repeatCount") { "Must be between 0 and ${Limits.MAX_REPEATS}" }
        unit(track.opacity, "$path.opacity")
        if (track.children.isNotEmpty()) {
            need(track.effect == null, path) { "A track has either an effect or children, not both" }
            need(track.repeatCount <= Compiler.MAX_REPEATS, "$path.repeatCount") { "A group can repeat at most ${Compiler.MAX_REPEATS} times" }
            track.children.forEachIndexed { i, child -> check(child, "$path.children[$i]", depth + 1) }
            return
        }
        need(track.effect != null, "$path.effect") { "Choose an effect, or add children to make a group" }
        need(device.resolve(track.target, script.groups) != null, "$path.target") { "Unknown channels \"${track.target}\". Use ${device.groups.keys.joinToString()}, a channel such as C5, or a range such as C1-C8" }
        unit(track.minimumBrightness, "$path.minimumBrightness")
        unit(track.maximumBrightness, "$path.maximumBrightness")
        need(track.minimumBrightness <= track.maximumBrightness, path) { "minimumBrightness is above maximumBrightness" }
        unit(track.phase, "$path.phase")
        unit(track.spread, "$path.spread")
        unit(track.density, "$path.density")
        track.progress?.let { unit(it, "$path.progress") }
        need(track.speed in Property.speed.range, "$path.speed") { "Must be between 0.05 and 8" }
        need(track.tailLength in Property.tailLength.range, "$path.tailLength") { "Must be between 0 and 26 channels" }
        need(track.width in Property.width.range, "$path.width") { "Must be between 0.5 and 26 channels" }
        need(track.count in 1..12, "$path.count") { "Must be between 1 and 12" }
        easing(track.easing, "$path.easing")
        need((track.effect == Effect.KEYFRAMES) == track.keyframes.isNotEmpty(), "$path.keyframes") { "Use keyframes together with the effect KEYFRAMES" }
        need(track.keyframes.size <= Limits.MAX_KEYFRAMES, "$path.keyframes") { "At most ${Limits.MAX_KEYFRAMES} keyframes are allowed" }
        need(track.keyframes.zipWithNext().all { (a, b) -> a.at < b.at }, "$path.keyframes") { "Put keyframes in order, each at a different time" }
        track.keyframes.forEachIndexed { i, frame ->
            unit(frame.at, "$path.keyframes[$i].at")
            unit(frame.brightness, "$path.keyframes[$i].brightness")
            easing(frame.easing, "$path.keyframes[$i].easing")
        }
        val bindings = track.bindings.mapKeys { "bindings.${it.key}" } + listOfNotNull(track.speedBinding?.let { "speedBinding" to it })
        for ((name, binding) in bindings) {
            need(binding.parameter in script.parameters, "$path.$name") { "Parameter \"${binding.parameter}\" isn't declared in parameters" }
            need(binding.inputRange.size == 2 && binding.outputRange.size == 2 && (binding.inputRange + binding.outputRange).all { it.isFinite() }, "$path.$name") { "inputRange and outputRange need two numbers each" }
        }
        for ((property, formula) in track.expressions) try {
            val unknown = Expression.parse(formula).variables - script.parameters.keys - "t"
            need(unknown.isEmpty(), "$path.expressions.$property") { "Unknown name ${unknown.joinToString()}. Declare it in parameters" }
        } catch (error: ExpressionException) {
            problems += error("$path.expressions.$property", error.message.orEmpty())
        }
    }

    private fun easing(easing: Easing, path: String) {
        val bezier = easing.type == EasingType.CUBIC_BEZIER
        need(if (bezier) easing.points.size == 4 else easing.points.isEmpty(), path) { "CUBIC_BEZIER needs points [x1, y1, x2, y2]; other easings take none" }
        if (bezier && easing.points.size == 4) {
            need(easing.points[0] in 0.0..1.0 && easing.points[2] in 0.0..1.0 && easing.points.all { it in -2.0..3.0 }, path) { "x1 and x2 must be between 0 and 1, y1 and y2 between -2 and 3" }
        }
    }

    private companion object {
        val ID = Regex("[a-z0-9][a-z0-9-]{0,59}")
        val NAME = Regex("[A-Za-z][A-Za-z0-9_]{0,31}")
    }
}
