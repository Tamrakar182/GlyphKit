package com.glyphkit.glyphscript

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

internal fun Easing.apply(x: Double): Double {
    val u = x.coerceIn(0.0, 1.0)
    return when (type) {
        EasingType.LINEAR -> u
        EasingType.EASE_IN -> u * u
        EasingType.EASE_OUT -> 1 - (1 - u) * (1 - u)
        EasingType.EASE_IN_OUT -> u * u * (3 - 2 * u)
        EasingType.CUBIC_BEZIER -> if (points.size == 4) bezier(points[0], points[1], points[2], points[3], u) else u
        EasingType.SPRING -> 1 - exp(-6 * u) * cos(12 * u) * (1 - u)
        EasingType.BOUNCE -> bounce(u)
        EasingType.OVERSHOOT -> 1 + 2.7 * (u - 1).pow(3) + 1.7 * (u - 1).pow(2)
    }
}

private fun bounce(u: Double): Double = when {
    u < 1 / 2.75 -> 7.5625 * u * u
    u < 2 / 2.75 -> 7.5625 * (u - 1.5 / 2.75).pow(2) + 0.75
    u < 2.5 / 2.75 -> 7.5625 * (u - 2.25 / 2.75).pow(2) + 0.9375
    else -> 7.5625 * (u - 2.625 / 2.75).pow(2) + 0.984375
}

private fun bezier(x1: Double, y1: Double, x2: Double, y2: Double, x: Double): Double {
    fun at(a: Double, b: Double, t: Double) = 3 * a * (1 - t) * (1 - t) * t + 3 * b * (1 - t) * t * t + t * t * t
    var low = 0.0
    var high = 1.0
    repeat(24) {
        val middle = (low + high) / 2
        if (at(x1, x2, middle) < x) low = middle else high = middle
    }
    return at(y1, y2, (low + high) / 2)
}

/** The same seed always gives the same number, on every machine. */
internal fun noise(seed: Long, a: Int, b: Int): Double {
    var z = seed * -0x61c8864680b583ebL + a * 0x4cf5ad432745937fL + b * 0x2545f4914f6cdd1dL
    z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
    z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
    z = z xor (z ushr 31)
    return (z ushr 11) / (1L shl 53).toDouble()
}

internal class EffectInput(
    /** Position in the cycle, eased. May pass 1 a little with SPRING and OVERSHOOT. */
    val u: Double,
    val index: Int,
    val size: Int,
    val tail: Double,
    val width: Double,
    val count: Int,
    val density: Double,
    val progress: Double?,
    val seed: Long,
    val cycleMs: Double,
    val keyframes: List<Keyframe>,
)

private fun glow(distance: Double, width: Double): Double {
    val half = maxOf(width, 0.5) / 2 + 0.5
    val d = abs(distance) / half
    return if (d >= 1) 0.0 else (1 + cos(PI * d)) / 2
}

/** Brightness behind a moving head: 1 at the head, falling to 0 at the end of the tail. */
private fun tail(behind: Double, length: Double): Double = when {
    behind <= -1 -> 0.0
    behind < 0 -> 1 + behind
    behind >= length + 1 -> 0.0
    else -> (1 - behind / (length + 1)).pow(2)
}

private fun pulse(u: Double) = if (u !in 0.0..1.0) 0.0 else if (u < 0.18) sin(u / 0.18 * PI / 2) else (1 - (u - 0.18) / 0.82).pow(2)
private fun fill(position: Double, index: Int) = (position - index).coerceIn(0.0, 1.0)
private fun wrap(value: Double, size: Double) = ((value % size) + size) % size

/** Light of one channel, from 0 to 1. */
internal fun Effect.intensity(e: EffectInput): Double {
    val u = e.u
    val i = e.index
    val n = e.size
    val last = (n - 1).toDouble()
    return when (this) {
        Effect.PULSE -> pulse(u)
        Effect.DOUBLE_PULSE -> pulse(u / 0.4) + pulse((u - 0.4) / 0.4)
        Effect.BREATHE -> (exp(-cos(2 * PI * u)) - exp(-1.0)) / (exp(1.0) - exp(-1.0))
        Effect.HEARTBEAT -> exp(-((u - 0.14) / 0.05).pow(2)) + 0.6 * exp(-((u - 0.36) / 0.06).pow(2))
        Effect.WAVE -> {
            val distance = wrap(u * n - i + n / 2.0, n.toDouble()) - n / 2.0
            glow(distance, maxOf(e.width * 2, 1.0))
        }
        Effect.SINE_WAVE -> 0.5 + 0.5 * sin(2 * PI * (i.toDouble() / n * e.count - u))
        Effect.SWEEP -> glow(u * (last + 2 * e.width) - e.width - i, e.width * 2)
        Effect.REVERSE_SWEEP -> glow((1 - u) * (last + 2 * e.width) - e.width - i, e.width * 2)
        Effect.COMET -> tail(u * (n + e.tail + 1) - 1 - i, e.tail)
        Effect.METEOR -> {
            val behind = u * u * (n + e.tail + 1) - 1 - i
            val spark = if (behind > 0) 0.45 + 0.55 * noise(e.seed, i, (u * e.cycleMs / 180).toInt()) else 1.0
            tail(behind, e.tail) * spark
        }
        Effect.CHASE -> {
            val gap = n.toDouble() / e.count.coerceAtLeast(1)
            val behind = wrap(u * n - i, gap)
            maxOf(tail(behind, minOf(e.tail, gap - 1)), tail(behind - gap, 0.0))
        }
        Effect.SPARKLE -> {
            // Each twinkle lasts at least 400 ms, so a fast cycle can't turn into a strobe.
            val slots = maxOf(1.0, floor(e.cycleMs / 500))
            val position = u * slots + noise(e.seed, i, -1)
            val slot = floor(position).toInt()
            if (noise(e.seed, i, slot % slots.toInt()) < e.density) sin(PI * (position - slot)).pow(2) else 0.0
        }
        Effect.RAIN -> (0 until e.count).maxOfOrNull { drop ->
            val place = noise(e.seed, drop, 1) * last
            val age = wrap(u - (drop + 0.6 * noise(e.seed, drop, 2)) / e.count, 1.0) * maxOf(1.5, e.count * 0.6)
            if (age > 1) 0.0 else pulse(age) * exp(-((i - place) / (0.7 + 1.8 * age)).pow(2))
        } ?: 0.0
        Effect.BOUNCE -> glow(bounce(u) * last - i, e.width)
        Effect.RIPPLE -> glow(u * (last / 2 + e.width) - abs(i - last / 2), e.width) * (1 - u.coerceIn(0.0, 1.0)).pow(0.5)
        Effect.CASCADE -> if (u < 0.5) fill(u * 2 * n, i) else 1 - fill((u - 0.5) * 2 * n, i)
        Effect.PROGRESS -> fill((e.progress ?: u) * n, i)
        Effect.PENDULUM -> glow((0.5 - 0.5 * cos(2 * PI * u)) * last - i, e.width)
        Effect.ALTERNATING -> 0.5 + 0.5 * sin(2 * PI * u) * if (i % 2 == 0) 1 else -1
        Effect.FADE -> 1 - u
        Effect.HOLD -> 1.0
        Effect.COUNTDOWN -> fill((1 - u) * n, i)
        Effect.SCANNER -> {
            // The tail is where the head has just been, so it folds correctly at the turns.
            val travelled = u * 2 * maxOf(last, 1.0)
            val lap = 2 * maxOf(last, 1.0)
            maxOf(tail(wrap(travelled - i + 1, lap) - 1, e.tail), tail(wrap(travelled - (lap - i) + 1, lap) - 1, e.tail))
        }
        Effect.KEYFRAMES -> keyframe(e.keyframes, u)
    }.coerceIn(0.0, 1.0)
}

private fun keyframe(frames: List<Keyframe>, u: Double): Double {
    if (frames.isEmpty()) return 0.0
    val next = frames.indexOfFirst { it.at > u }
    if (next == 0) return frames.first().brightness
    if (next < 0) return frames.last().brightness
    val from = frames[next - 1]
    val to = frames[next]
    return from.brightness + (to.brightness - from.brightness) * from.easing.apply((u - from.at) / (to.at - from.at))
}
