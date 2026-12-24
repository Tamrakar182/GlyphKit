package com.glyphkit.glyphscript

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.serialization.Serializable

@Serializable data class Point(val x: Float, val y: Float)

/** One light, drawn as a line through [path] with round ends. */
@Serializable data class ChannelShape(val index: Int, val name: String, val zone: String, val path: List<Point>)

/**
 * The lights of one phone. Coordinates are in [width] by [height] units seen from the back,
 * measured from the picture in Nothing's developer kit.
 */
@Serializable
data class DeviceProfile(
    val id: String,
    val label: String,
    /** `Build.MODEL` values. */
    val models: List<String>,
    val width: Float,
    val height: Float,
    val strokeWidth: Float,
    val channels: List<ChannelShape>,
    /** Channel indices in the order effects travel along them. */
    val groups: Map<String, List<Int>>,
    /** The level the SDK itself uses for "on". Nothing states no maximum. */
    val fullLevel: Int = 4000,
    val maxUpdatesPerSecond: Int = 60,
) {
    val channelCount: Int get() = channels.size
    val zones: Map<String, List<Int>> get() = channels.groupBy({ it.zone }, { it.index })

    /** Reads targets such as `ARC`, `C5`, `C1-C8`, `A,B` or a name from [custom]. Null when unknown. */
    fun resolve(target: String, custom: Map<String, String> = emptyMap(), depth: Int = 0): List<Int>? {
        if (depth > 4) return null
        val result = LinkedHashSet<Int>()
        for (part in target.split(',').map { it.trim() }) {
            val range = RANGE.matchEntire(part.uppercase())
            result += when {
                part.isEmpty() -> return null
                part in custom -> resolve(custom.getValue(part), custom, depth + 1) ?: return null
                part.uppercase() in groups -> groups.getValue(part.uppercase())
                range != null -> {
                    val from = indexOf(range.groupValues[1]) ?: return null
                    val to = indexOf(range.groupValues[2]) ?: return null
                    if (from <= to) (from..to).toList() else (from downTo to).toList()
                }
                else -> listOf(indexOf(part.uppercase()) ?: return null)
            }
        }
        return result.toList()
    }

    private fun indexOf(name: String) = channels.firstOrNull { it.name == name }?.index

    companion object {
        private val RANGE = Regex("([A-Z]+[0-9]*)-([A-Z]+[0-9]*)")

        private fun arc(fromDegrees: Double, toDegrees: Double, steps: Int) = (0..steps).map { step ->
            val angle = (fromDegrees + (toDegrees - fromDegrees) * step / steps) * PI / 180
            Point((255 + 208 * cos(angle)).toFloat(), (239 + 208 * sin(angle)).toFloat())
        }

        private fun phone2a(id: String, label: String, model: String): DeviceProfile {
            val segment = (243.1 - 196.9) / 24
            val arc = (0..23).map { ChannelShape(it, "C${it + 1}", "ARC", arc(196.9 + it * segment, 196.9 + (it + 1) * segment, 2)) }
            val b = ChannelShape(24, "B", "B", listOf(Point(463f, 166f), Point(463f, 312f)))
            val a = ChannelShape(25, "A", "A", arc(134.0, 155.3, 8))
            val all = (0..23).toList()
            return DeviceProfile(
                id, label, listOf(model), 510f, 1085f, 18f, arc + b + a,
                groups = mapOf("ARC" to all, "C" to all, "A" to listOf(25), "B" to listOf(24), "ALL" to listOf(25) + all + 24),
            )
        }

        val PHONE_2A = phone2a("PHONE_2A", "Nothing Phone (2a)", "A142")
        val PHONE_2A_PLUS = phone2a("PHONE_2A_PLUS", "Nothing Phone (2a) Plus", "A142P")
        val all = listOf(PHONE_2A, PHONE_2A_PLUS)
        fun byId(id: String) = all.firstOrNull { it.id.equals(id, ignoreCase = true) }
        fun byModel(model: String) = all.firstOrNull { model in it.models }
    }
}
