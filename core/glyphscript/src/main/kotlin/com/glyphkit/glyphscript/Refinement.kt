package com.glyphkit.glyphscript

import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

/** The changes a person can ask for with one tap, and an agent with one call. */
@Serializable
enum class Refinement(val label: String) {
    SLOWER("Slower"), FASTER("Faster"), SOFTER("Softer"), BRIGHTER("Brighter"), MORE_SUBTLE("More subtle"),
    LONGER_TRAIL("Longer trail"), SHORTER_TRAIL("Shorter trail"), REVERSED("Reverse direction"),
    MORE_SYMMETRICAL("More symmetrical"), LONGER("Longer"), SHORTER("Shorter"),
}

object Refiner {
    fun refine(script: GlyphScript, change: Refinement): GlyphScript = when (change) {
        Refinement.SLOWER -> stretch(script, 1.35)
        Refinement.FASTER -> stretch(script, 1 / 1.35)
        Refinement.SOFTER -> script.copy(brightness = script.brightness * 0.8, tracks = script.tracks.eachLeaf {
            it.copy(
                width = (it.width * 1.4).coerceAtMost(26.0),
                minimumBrightness = minOf(it.maximumBrightness, it.minimumBrightness + 0.04),
                easing = if (it.easing == Easing.LINEAR && it.effect?.spatial == false) Easing(EasingType.EASE_IN_OUT) else it.easing,
            )
        })
        Refinement.BRIGHTER -> script.copy(brightness = (script.brightness * 1.3).coerceAtMost(1.0))
        Refinement.MORE_SUBTLE -> script.copy(brightness = script.brightness * 0.6)
        Refinement.LONGER_TRAIL -> script.copy(tracks = script.tracks.eachLeaf { it.copy(tailLength = (it.tailLength * 1.5 + 1).coerceAtMost(26.0)) })
        Refinement.SHORTER_TRAIL -> script.copy(tracks = script.tracks.eachLeaf { it.copy(tailLength = it.tailLength / 1.5) })
        Refinement.REVERSED -> script.copy(tracks = script.tracks.eachLeaf { it.copy(direction = opposite(it.direction)) })
        Refinement.MORE_SYMMETRICAL -> script.copy(tracks = script.tracks + script.tracks.eachLeaf { it.copy(direction = opposite(it.direction), blend = Blend.MAXIMUM) }.filter(::moves))
        Refinement.LONGER -> script.copy(repeatCount = if (script.repeatCount == 0) 0 else (script.repeatCount * 2).coerceAtMost(Limits.MAX_REPEATS))
        Refinement.SHORTER -> script.copy(repeatCount = if (script.repeatCount == 0) 3 else maxOf(1, script.repeatCount / 2))
    }

    /** Above 1 is slower. */
    fun stretch(script: GlyphScript, factor: Double): GlyphScript {
        fun scale(ms: Int) = (ms * factor).roundToInt()
        fun track(track: Track): Track = track.copy(
            startMs = scale(track.startMs), delayMs = scale(track.delayMs),
            durationMs = track.durationMs?.let { scale(it).coerceIn(Limits.MIN_DURATION_MS, Limits.MAX_DURATION_MS) },
            children = track.children.map(::track),
        )
        return script.copy(durationMs = scale(script.durationMs).coerceIn(Limits.MIN_DURATION_MS, Limits.MAX_DURATION_MS), tracks = script.tracks.map(::track))
    }

    private fun moves(track: Track): Boolean = track.effect?.spatial == true || track.children.any(::moves)
    private fun opposite(direction: Direction) = if (direction == Direction.FORWARD) Direction.REVERSE else Direction.FORWARD
    private fun List<Track>.eachLeaf(change: (Track) -> Track): List<Track> =
        map { if (it.children.isEmpty()) change(it) else it.copy(children = it.children.eachLeaf(change)) }
}

object Variations {
    private val recipes = listOf(
        "Slow" to listOf(Refinement.SLOWER, Refinement.LONGER_TRAIL),
        "Quick" to listOf(Refinement.FASTER, Refinement.SHORTER_TRAIL),
        "Soft" to listOf(Refinement.SOFTER, Refinement.SLOWER),
        "Mirrored" to listOf(Refinement.MORE_SYMMETRICAL),
        "Reversed" to listOf(Refinement.REVERSED),
        "Subtle" to listOf(Refinement.MORE_SUBTLE, Refinement.LONGER_TRAIL),
        "Calm" to listOf(Refinement.SLOWER, Refinement.SLOWER, Refinement.MORE_SUBTLE),
        "Bright" to listOf(Refinement.BRIGHTER, Refinement.SHORTER_TRAIL),
    )

    /** Different, always repeatable versions of [base]. Ones that look the same or aren't safe are left out. */
    fun generate(base: GlyphScript, count: Int, seed: Long = 1, device: DeviceProfile = DeviceProfile.PHONE_2A): List<GlyphScript> {
        val order = recipes.indices.sortedBy { noise(seed, it, 7) }.let { if (seed == 1L) recipes.indices.toList() else it }
        val seen = mutableSetOf(base.copy(name = "", seed = 0))
        return order.asSequence().map { recipes[it] }
            .map { (name, changes) ->
                changes.fold(base, Refiner::refine).copy(id = null, name = "${base.name} · $name".take(60), seed = base.seed + seed)
            }
            .filter { seen.add(it.copy(name = "", seed = 0)) && GlyphScripts.compile(it, device).ok }
            .take(count.coerceIn(1, recipes.size)).toList()
    }
}
