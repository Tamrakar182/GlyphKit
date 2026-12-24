package com.glyphkit.glyphscript

import kotlin.math.floor

/** One effect with its place in time and its channels worked out. */
internal class Leaf(
    val track: Track,
    val channels: List<Int>,
    val startMs: Double,
    val cycleMs: Double,
    val windowMs: Double,
    /** Runs for the whole pattern, so its cycle carries on across repeats without a jump. */
    val continuous: Boolean,
    val seed: Long,
    val opacity: Double,
    private val expressions: Map<Property, Expression>,
) {
    private val bindings = track.bindings + listOfNotNull(track.speedBinding?.let { Property.speed to it })

    fun property(property: Property, fallback: Double, values: (String) -> Double): Double {
        val raw = expressions[property]?.evaluate(values) ?: bindings[property]?.let { interpolate(it, values(it.parameter)) } ?: fallback
        return raw.coerceIn(property.range)
    }

    val usesProgress = track.progress != null || Property.progress in expressions || Property.progress in bindings

    private fun interpolate(binding: Binding, value: Double): Double {
        val (from, to) = binding.inputRange
        val share = if (to == from) 0.0 else ((value - from) / (to - from)).coerceIn(0.0, 1.0)
        return binding.outputRange[0] + (binding.outputRange[1] - binding.outputRange[0]) * share
    }
}

/**
 * A pattern ready to play on one phone. [sample] is a pure function of its arguments: the phone,
 * the previews and the pictures agents see all call it, so they always agree.
 */
class CompiledPattern internal constructor(val script: GlyphScript, val device: DeviceProfile, internal val leaves: List<Leaf>) {
    /** Length of one play. */
    val playMs: Double = script.durationMs.toDouble()
    /** Null when it repeats until stopped. */
    val totalMs: Double? = if (script.repeatCount == 0) null else playMs * script.repeatCount
    val touchedChannels: Set<Int> = leaves.flatMapTo(mutableSetOf()) { it.channels }

    fun defaults(): Map<String, Double> = script.parameters.mapValues { it.value.default }

    fun sample(timeMs: Double, parameters: Map<String, Double> = emptyMap()): FloatArray = render(timeMs, parameters) { leaf, values ->
        timeMs * leaf.property(Property.speed, leaf.track.speed, values)
    }

    /** Starts a playback whose parameters may change on the way without the light jumping. */
    fun start() = Run()

    inner class Run {
        private val clocks = DoubleArray(leaves.size)
        private var last = 0.0

        fun frame(timeMs: Double, parameters: Map<String, Double> = emptyMap()): FloatArray {
            val step = timeMs - last
            last = timeMs
            var index = 0
            return render(timeMs, parameters) { leaf, values ->
                clocks[index] += step * leaf.property(Property.speed, leaf.track.speed, values)
                clocks[index++]
            }
        }
    }

    private inline fun render(timeMs: Double, given: Map<String, Double>, clock: (Leaf, (String) -> Double) -> Double): FloatArray {
        val out = FloatArray(device.channelCount)
        val finished = totalMs != null && timeMs >= totalMs
        val play = floor(timeMs / playMs)
        var inPlay = timeMs - play * playMs
        val backwards = script.playback == Playback.REVERSE || (script.playback == Playback.ALTERNATE && play.toLong() % 2 == 1L)
        if (backwards) inPlay = playMs - inPlay
        val values: (String) -> Double = { name ->
            val spec = script.parameters[name]
            when {
                name == "t" -> inPlay / playMs
                spec == null -> 0.0
                else -> (given[name]?.takeIf { it.isFinite() } ?: spec.default).coerceIn(spec.minimum, spec.maximum)
            }
        }
        for (leaf in leaves) {
            // Always advance the clock, also for tracks that are not visible right now.
            val running = clock(leaf, values)
            if (finished) continue
            val sinceStart = inPlay - leaf.startMs
            if (sinceStart < 0 || sinceStart >= leaf.windowMs && !leaf.continuous) continue
            val elapsed = when {
                !leaf.continuous -> sinceStart * leaf.property(Property.speed, leaf.track.speed, values)
                backwards -> -running
                else -> running
            }
            draw(leaf, elapsed, values, out)
        }
        for (i in out.indices) out[i] = (out[i] * script.brightness).toFloat().coerceIn(0f, 1f)
        return out
    }

    private fun draw(leaf: Leaf, elapsedMs: Double, values: (String) -> Double, out: FloatArray) {
        val track = leaf.track
        val effect = track.effect ?: return
        val low = leaf.property(Property.minimumBrightness, track.minimumBrightness, values)
        val high = leaf.property(Property.maximumBrightness, track.maximumBrightness, values)
        val opacity = leaf.property(Property.opacity, track.opacity, values) * leaf.opacity
        val tail = leaf.property(Property.tailLength, track.tailLength, values)
        val width = leaf.property(Property.width, track.width, values)
        val phase = leaf.property(Property.phase, track.phase, values)
        val progress = if (leaf.usesProgress) leaf.property(Property.progress, track.progress ?: 0.0, values) else null
        val size = leaf.channels.size
        for (place in 0 until size) {
            val position = elapsedMs / leaf.cycleMs + phase - track.spread * place / size
            val cycle = floor(position)
            var u = position - cycle
            if (track.playback == Playback.REVERSE || (track.playback == Playback.ALTERNATE && Math.floorMod(cycle.toLong(), 2L) == 1L)) u = 1 - u
            val fadeIn = effect == Effect.FADE && track.direction == Direction.REVERSE
            if (fadeIn) u = 1 - u
            val input = EffectInput(
                u = track.easing.apply(u),
                index = if (track.direction == Direction.REVERSE) size - 1 - place else place,
                size = size, tail = tail, width = width, count = track.count, density = track.density,
                progress = progress, seed = leaf.seed, cycleMs = leaf.cycleMs, keyframes = track.keyframes,
            )
            val light = low + (high - low) * effect.intensity(input)
            val channel = leaf.channels[place]
            val below = out[channel].toDouble()
            val mixed = when (track.blend) {
                Blend.REPLACE -> light
                Blend.MAXIMUM -> maxOf(below, light)
                Blend.ADD -> minOf(1.0, below + light)
                Blend.MULTIPLY -> below * light
                Blend.AVERAGE -> (below + light) / 2
            }
            out[channel] = (below + (mixed - below) * opacity).toFloat()
        }
    }
}

/** Flattens nested groups. Only call with scripts [Validator] accepted. */
internal object Compiler {
    fun compile(script: GlyphScript, device: DeviceProfile): CompiledPattern {
        val leaves = mutableListOf<Leaf>()

        fun length(track: Track, available: Double): Double {
            val own = track.durationMs?.toDouble()
            val one = own ?: if (track.children.isEmpty() || track.arrangement == Arrangement.PARALLEL) {
                track.children.maxOfOrNull { it.startMs + it.delayMs + (it.durationMs?.toDouble() ?: Double.NaN) * maxOf(1, it.repeatCount) }
                    ?.takeIf { it.isFinite() } ?: available
            } else {
                track.children.sumOf { it.delayMs + length(it, available / track.children.size) }
            }
            return if (track.repeatCount == 0) available else one * track.repeatCount
        }

        fun add(track: Track, from: Double, end: Double, opacity: Double) {
            val start = from + track.startMs + track.delayMs
            if (start >= end) return
            val available = end - start
            if (track.children.isEmpty()) {
                val cycle = track.durationMs?.toDouble() ?: available
                val window = if (track.repeatCount == 0) available else minOf(cycle * track.repeatCount, available)
                leaves += Leaf(
                    track, device.resolve(track.target, script.groups).orEmpty(), start, cycle, window,
                    continuous = start == 0.0 && window >= script.durationMs - 0.5,
                    seed = track.seed ?: (script.seed + leaves.size), opacity = opacity,
                    expressions = track.expressions.mapValues { Expression.parse(it.value) },
                )
                return
            }
            val total = minOf(length(track, available), available)
            val once = if (track.repeatCount <= 1) total else total / track.repeatCount
            val repeats = if (track.repeatCount == 0 && track.durationMs != null) floor(available / track.durationMs).toInt().coerceIn(1, MAX_REPEATS) else maxOf(1, track.repeatCount)
            val span = if (track.repeatCount == 0 && track.durationMs != null) track.durationMs.toDouble() else once
            for (repeat in 0 until repeats) {
                var cursor = start + repeat * span
                val limit = minOf(cursor + span, end)
                for (child in track.children) {
                    add(child, cursor, limit, opacity * track.opacity)
                    if (track.arrangement == Arrangement.SEQUENCE) {
                        cursor += child.startMs + child.delayMs + length(child, (limit - cursor) / track.children.size)
                    }
                }
            }
        }
        for (track in script.tracks) add(track, 0.0, script.durationMs.toDouble(), 1.0)
        return CompiledPattern(script, device, leaves)
    }

    const val MAX_REPEATS = 32
}
