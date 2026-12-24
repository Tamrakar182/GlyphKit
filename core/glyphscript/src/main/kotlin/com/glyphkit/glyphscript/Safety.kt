package com.glyphkit.glyphscript

import kotlin.math.abs
import kotlinx.serialization.Serializable

/** The person's own hardware limits. Agents can read them but have no way to change them. */
@Serializable
data class SafetySettings(
    val maxBrightness: Double = 1.0,
    /** Allows only one flash a second instead of three. */
    val reducedFlashing: Boolean = false,
    val maxContinuousMinutes: Int = 15,
) {
    val maxFlashesPerSecond: Double get() = if (reducedFlashing) 1.0 else 3.0
}

object Limits {
    const val MAX_SCRIPT_BYTES = 64 * 1024
    const val MAX_LEAVES = 64
    const val MAX_DEPTH = 4
    const val MAX_KEYFRAMES = 64
    const val MAX_PARAMETERS = 8
    const val MIN_DURATION_MS = 100
    const val MAX_DURATION_MS = 60_000
    const val MAX_REPEATS = 1_000
    const val MAX_INHERITANCE = 4
    /** One light on its own may blink a little faster than a whole zone. */
    const val MAX_CHANNEL_FLASHES = 5.0
}

@Serializable
data class PatternAnalysis(
    val durationMs: Int,
    val totalMs: Long?,
    val activeChannels: Int,
    val peakBrightness: Double,
    val averageBrightness: Double,
    /** Most flashes in any one second for a whole zone; a flash is a clear rise and fall. */
    val flashesPerSecond: Double,
    val channelFlashesPerSecond: Double,
    /** Clear rises and falls per second and channel, on average. */
    val transitionsPerSecond: Double,
    /** Share of frames that differ from the one before and so need sending. */
    val changingFrames: Double,
    val updatesPerSecond: Double,
    /** A guess at how striking it looks, 0 to 1. Not a measurement of power. */
    val estimatedVisualIntensity: Double,
)

object Analyzer {
    private const val STEP_MS = 1000.0 / 60

    fun analyze(pattern: CompiledPattern): PatternAnalysis {
        val results = parameterSets(pattern).map { analyze(pattern, it) }
        val typical = results.first()
        return typical.copy(
            peakBrightness = results.maxOf { it.peakBrightness },
            flashesPerSecond = results.maxOf { it.flashesPerSecond },
            channelFlashesPerSecond = results.maxOf { it.channelFlashesPerSecond },
            updatesPerSecond = results.maxOf { it.updatesPerSecond },
        )
    }

    /** Defaults first, then every extreme, because a pattern must be safe for all of them. */
    private fun parameterSets(pattern: CompiledPattern): List<Map<String, Double>> {
        val specs = pattern.script.parameters
        val defaults = pattern.defaults()
        if (specs.isEmpty()) return listOf(defaults)
        return buildList {
            add(defaults)
            add(specs.mapValues { it.value.minimum })
            add(specs.mapValues { it.value.maximum })
            if (specs.size > 1) for ((name, spec) in specs) {
                add(defaults + (name to spec.minimum))
                add(defaults + (name to spec.maximum))
            }
        }.distinct()
    }

    private fun analyze(pattern: CompiledPattern, parameters: Map<String, Double>): PatternAnalysis {
        // Two plays when it repeats, so a flash at the seam is seen as well.
        val plays = if (pattern.script.repeatCount == 1) 1 else 2
        val span = maxOf(pattern.playMs * plays, minOf(2000.0, pattern.totalMs ?: 2000.0))
        val count = (span / STEP_MS).toInt().coerceAtLeast(2)
        val frames = ArrayList<FloatArray>(count + 1)
        for (i in 0..count) frames += pattern.sample(i * STEP_MS, parameters)
        val channels = pattern.touchedChannels
        val seconds = span / 1000
        var sum = 0.0
        var changes = 0
        for (i in frames.indices) {
            for (channel in channels) sum += frames[i][channel]
            if (i > 0 && channels.any { abs(frames[i][it] - frames[i - 1][it]) > 0.002f }) changes++
        }
        val average = if (channels.isEmpty()) 0.0 else sum / (frames.size * channels.size)
        val peak = frames.maxOf { frame -> channels.maxOfOrNull { frame[it].toDouble() } ?: 0.0 }
        val zones = pattern.device.zones.values.map { zone -> frames.map { frame -> zone.sumOf { frame[it].toDouble() } / zone.size } }
        val single = channels.map { channel -> frames.map { it[channel].toDouble() } }
        val turnsPerChannel = single.map { turns(it) }
        val flashes = zones.maxOf { flashes(turns(it)) }
        return PatternAnalysis(
            durationMs = pattern.script.durationMs,
            totalMs = pattern.totalMs?.toLong(),
            activeChannels = channels.count { channel -> frames.any { it[channel] > 0.01f } },
            peakBrightness = peak,
            averageBrightness = average,
            flashesPerSecond = flashes,
            channelFlashesPerSecond = turnsPerChannel.maxOfOrNull { flashes(it) } ?: 0.0,
            transitionsPerSecond = if (channels.isEmpty()) 0.0 else turnsPerChannel.sumOf { it.size } / seconds / channels.size,
            changingFrames = changes.toDouble() / count,
            updatesPerSecond = changes / seconds,
            estimatedVisualIntensity = (0.5 * average * channels.size / pattern.device.channelCount + 0.3 * peak + 0.2 * flashes / 3).coerceIn(0.0, 1.0),
        )
    }

    /** Frame numbers where the light turned round after changing by at least a tenth. */
    private fun turns(values: List<Double>, threshold: Double = 0.1): List<Int> {
        val result = mutableListOf<Int>()
        var extreme = values.first()
        var extremeAt = 0
        var rising: Boolean? = null
        for ((i, value) in values.withIndex()) {
            when {
                rising != false && value > extreme || rising != true && value < extreme && rising != null -> { extreme = value; extremeAt = i }
                abs(value - extreme) >= threshold -> {
                    if (rising != null) result += extremeAt
                    rising = value > extreme
                    extreme = value
                    extremeAt = i
                }
            }
        }
        if (rising != null) result += extremeAt
        return result
    }

    /** A flash is a pair of opposite changes. */
    private fun flashes(turns: List<Int>): Double {
        val window = (1000 / STEP_MS).toInt()
        var most = 0
        var from = 0
        for (to in turns.indices) {
            while (turns[to] - turns[from] >= window) from++
            most = maxOf(most, to - from + 1)
        }
        return most / 2.0
    }
}
