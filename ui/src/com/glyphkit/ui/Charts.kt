package com.glyphkit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.glyphkit.engine.insights.BuildPoint
import com.glyphkit.engine.insights.DayActivity
import com.glyphkit.engine.insights.NamedCount
import com.glyphkit.engine.insights.Point
import com.glyphkit.engine.insights.Stretch
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.SpanRecord
import com.glyphkit.observability.api.SpanStatus
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Greys that differ in lightness, so colour-blind readers can tell them apart, and red only for trouble. A colour always belongs to the same thing. */
object Hue {
    val first = Color(0xFFF2F2F2)
    val second = Color(0xFF8C8C8C)
    val third = Color(0xFFC9A227)
    val good = Color(0xFFF2F2F2)
    val warning = Color(0xFFFFC700)
    val critical = Color(0xFFE5333B)
    val grid = Color(0x26FFFFFF)
    /** From nearly nothing to a lot. */
    val amount = listOf(0xFF555555, 0xFF757575, 0xFF969696, 0xFFB7B7B7, 0xFFD8D8D8, 0xFFFFFFFF).map(::Color)
    fun source(name: String) = when (name) { "claude-code" -> first; "codex" -> second; else -> third }
}

fun clock(at: Instant, pattern: String = "HH:mm"): String = DateTimeFormatter.ofPattern(pattern).withZone(ZoneId.systemDefault()).format(at)
fun moment(at: Instant): String = clock(at, "d MMM HH:mm")
fun length(seconds: Double): String = when {
    seconds < 1 -> "${(seconds * 1000).roundToInt()} ms"
    seconds < 60 -> "%.1f s".format(seconds)
    seconds < 3600 -> "${(seconds / 60).toInt()} min ${(seconds % 60).toInt()} s"
    else -> "${(seconds / 3600).toInt()} h ${(seconds % 3600 / 60).toInt()} min"
}

/** What a chart says about the spot a person points at, and a trace to look closer. */
data class Readout(val text: String, val traceId: String? = null)

/** A titled card. Every chart can also be read as a table. */
@Composable
fun ChartCard(title: String, table: List<Pair<String, String>>, empty: String, openTrace: (String) -> Unit = {}, legend: List<Pair<Color, String>> = emptyList(), chart: @Composable (show: (Readout?) -> Unit) -> Unit) {
    var asTable by remember { mutableStateOf(false) }
    var readout by remember { mutableStateOf<Readout?>(null) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                if (table.isNotEmpty()) TextButton({ asTable = !asTable }) { Text(if (asTable) "Chart" else "Table") }
            }
            when {
                table.isEmpty() -> Quiet(empty)
                asTable -> for ((name, value) in table.take(60)) Line(name, value)
                else -> {
                    if (legend.size > 1) Legend(legend)
                    chart { readout = it }
                    readout?.let {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                            Text(it.text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                            it.traceId?.let { id -> TextButton({ openTrace(id) }) { Text("Open trace") } }
                        }
                    }
                }
            }
        }
    }
}

@Composable fun Quiet(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
fun Line(name: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
    Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Legend(entries: List<Pair<Color, String>>) = FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
    for ((color, name) in entries) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Follows a finger or the mouse without taking the gesture away from scrolling. */
@Composable
private fun Modifier.probe(at: (Offset, Size) -> Unit): Modifier {
    val latest by rememberUpdatedState(at)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type == PointerEventType.Move || event.type == PointerEventType.Press) event.changes.firstOrNull()?.let { latest(it.position, Size(size.width.toFloat(), size.height.toFloat())) }
            }
        }
    }
}

/** The labels under a chart: where it begins and ends. */
@Composable
private fun Ends(from: String, to: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
    Text(from, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(to, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Top(text: String) = Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

private fun DrawScope.baseline() = drawLine(Hue.grid, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())

/** Days from left to right, hours from top to bottom. */
@Composable
fun ActivityHeatmap(days: List<DayActivity>, show: (Readout?) -> Unit) {
    val most = days.maxOf { it.counts.max() }.coerceAtLeast(1)
    Column {
        Row {
            Column(Modifier.width(24.dp).height(144.dp), Arrangement.SpaceBetween) { for (hour in listOf("0h", "12h", "23h")) Top(hour) }
            Canvas(Modifier.fillMaxWidth().height(144.dp).probe { at, size ->
                val day = days[(at.x / size.width * days.size).toInt().coerceIn(days.indices)]
                val hour = (at.y / size.height * 24).toInt().coerceIn(0, 23)
                show(Readout("${day.day}, $hour:00: ${day.counts[hour]} events"))
            }) {
                val cell = Size(size.width / days.size, size.height / 24)
                val gap = minOf(2.dp.toPx(), cell.width * 0.25f, cell.height * 0.3f)
                for ((x, day) in days.withIndex()) for ((y, count) in day.counts.withIndex()) {
                    val color = if (count == 0L) Color(0x12FFFFFF) else Hue.amount[((count.toFloat() / most) * (Hue.amount.size - 1)).roundToInt()]
                    drawRoundRect(color, Offset(x * cell.width, y * cell.height), Size(cell.width - gap, cell.height - gap), CornerRadius(1.5f.dp.toPx()))
                }
            }
        }
        Row { Box(Modifier.width(24.dp)); Ends(days.first().day, "today") }
    }
}

/** One column per build. A failed one has another colour and a cross on top. */
@Composable
fun BuildColumns(builds: List<BuildPoint>, show: (Readout?) -> Unit) {
    val shown = builds.takeLast(40)
    val longest = shown.maxOf { it.seconds }.coerceAtLeast(0.1)
    Column {
        Top("Longest: ${length(longest)}")
        Canvas(Modifier.fillMaxWidth().height(120.dp).probe { at, size ->
            val it = shown[(at.x / size.width * shown.size).toInt().coerceIn(shown.indices)]
            show(Readout("${moment(it.at)}: ${if (it.succeeded) "succeeded" else "failed"} after ${length(it.seconds)}${it.project?.let { name -> ", $name" }.orEmpty()}${it.note?.let { note -> ". $note" }.orEmpty()}", it.traceId))
        }) {
            val slot = size.width / shown.size
            val width = minOf(24.dp.toPx(), (slot - 2.dp.toPx()).coerceAtLeast(1f))
            val top = 12.dp.toPx()
            for ((i, build) in shown.withIndex()) {
                val height = ((size.height - top) * (build.seconds / longest)).toFloat().coerceAtLeast(2.dp.toPx())
                val left = i * slot + (slot - width) / 2
                val color = if (build.succeeded) Hue.first else Hue.critical
                val round = CornerRadius(minOf(4.dp.toPx(), width / 2))
                drawPath(Path().apply { addRoundRect(RoundRect(Rect(left, size.height - height, left + width, size.height), topLeft = round, topRight = round)) }, color)
                if (!build.succeeded) {
                    val center = Offset(left + width / 2, size.height - height - 6.dp.toPx()); val arm = 3.dp.toPx()
                    drawLine(color, center - Offset(arm, arm), center + Offset(arm, arm), 1.5f.dp.toPx()); drawLine(color, center - Offset(arm, -arm), center + Offset(arm, -arm), 1.5f.dp.toPx())
                }
            }
            baseline()
        }
        Ends(moment(shown.first().at), moment(shown.last().at))
    }
}

/** One lane per tool and project, with each turn where and as long as it was. */
@Composable
fun TurnTimeline(turns: List<Stretch>, show: (Readout?) -> Unit) {
    val lanes = turns.groupBy { it.source to it.project }.entries.sortedByDescending { it.value.size }.take(6)
    val from = lanes.minOf { lane -> lane.value.minOf { it.start } }.toEpochMilli()
    val span = (lanes.maxOf { lane -> lane.value.maxOf { it.end } }.toEpochMilli() - from).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((lane, stretches) in lanes) Column {
            Top(listOfNotNull(lane.first, lane.second).joinToString(", "))
            Canvas(Modifier.fillMaxWidth().height(20.dp).probe { at, size ->
                val time = from + (at.x / size.width * span).toLong()
                val it = stretches.minBy { stretch -> maxOf(stretch.start.toEpochMilli() - time, time - stretch.end.toEpochMilli(), 0) }
                val how = when (it.outcome) { EventType.AGENT_TURN_FAILED -> "failed"; EventType.AGENT_TURN_INTERRUPTED -> "was interrupted"; else -> "finished" }
                show(Readout("${it.source} at ${moment(it.start)}: $how after ${length((it.end.toEpochMilli() - it.start.toEpochMilli()) / 1000.0)}", it.traceId))
            }) {
                drawRoundRect(Color(0x12FFFFFF), cornerRadius = CornerRadius(4.dp.toPx()))
                for (it in stretches) {
                    val left = (it.start.toEpochMilli() - from).toFloat() / span * size.width
                    val width = ((it.end.toEpochMilli() - it.start.toEpochMilli()).toFloat() / span * size.width).coerceAtLeast(3.dp.toPx())
                    drawRoundRect(Hue.source(it.source), Offset(minOf(left, size.width - width), 2.dp.toPx()), Size(width, size.height - 4.dp.toPx()), CornerRadius(3.dp.toPx()), alpha = if (it.outcome == EventType.AGENT_TURN_COMPLETED) 1f else 0.45f)
                }
            }
        }
        Ends(moment(Instant.ofEpochMilli(from)), moment(Instant.ofEpochMilli(from + span)))
    }
}

/** Lines over time that share one scale. With [steps], a value holds until the next one. */
@Composable
fun Lines(series: List<Triple<String, Color, List<Point>>>, unit: String, show: (Readout?) -> Unit, steps: Boolean = false) {
    val points = series.flatMap { it.third }
    val from = points.minOf { it.at }.toEpochMilli()
    val span = (points.maxOf { it.at }.toEpochMilli() - from).coerceAtLeast(1)
    val top = points.maxOf { it.value }.coerceAtLeast(1e-6)
    Column {
        Top("Highest: ${number(top)} $unit")
        Canvas(Modifier.fillMaxWidth().height(110.dp).probe { at, size ->
            val time = from + (at.x / size.width * span).toLong()
            val near = series.filter { it.third.isNotEmpty() }.map { line -> line.first to line.third.minBy { kotlin.math.abs(it.at.toEpochMilli() - time) } }
            if (near.isNotEmpty()) show(Readout("${moment(near.first().second.at)}: ${near.joinToString(", ") { (name, it) -> "$name ${number(it.value)} $unit" }}"))
        }) {
            for (i in 0..1) drawLine(Hue.grid, Offset(0f, size.height * i / 2), Offset(size.width, size.height * i / 2), 1.dp.toPx())
            baseline()
            for ((_, color, line) in series) {
                fun place(it: Point) = Offset((it.at.toEpochMilli() - from).toFloat() / span * size.width, (size.height * (1 - it.value / top)).toFloat())
                val path = Path()
                line.sortedBy { it.at }.forEachIndexed { i, it ->
                    val spot = place(it)
                    if (i == 0) path.moveTo(spot.x, spot.y) else { if (steps) path.lineTo(spot.x, place(line[i - 1]).y); path.lineTo(spot.x, spot.y) }
                }
                drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                line.maxByOrNull { it.at }?.let { drawCircle(color, 4.dp.toPx(), place(it)) }
            }
        }
        Ends(moment(Instant.ofEpochMilli(from)), moment(Instant.ofEpochMilli(from + span)))
    }
}

fun number(value: Double): String = if (value >= 100 || value == value.toLong().toDouble()) "%,.0f".format(value) else "%.1f".format(value)

/** Named amounts, largest first. */
@Composable
fun Bars(items: List<NamedCount>, color: Color = Hue.first, limit: Int = 8, choose: ((NamedCount) -> Unit)? = null) {
    val most = items.maxOf { it.count }.coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (it in items.take(limit)) Column {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                Text(it.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text("%,d".format(it.count), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val end = CornerRadius(4.dp.toPx())
                drawPath(Path().apply { addRoundRect(RoundRect(Rect(0f, 0f, (size.width * it.count / most).coerceAtLeast(2.dp.toPx()), size.height), topRight = end, bottomRight = end)) }, color)
            }
            it.detail?.let { text -> Top(text) }
        }
        if (items.size > limit) Top("and ${items.size - limit} more in the table")
    }
}

/** One whole in parts. */
@Composable
fun Parts(parts: List<Triple<String, Long, Color>>) {
    val present = parts.filter { it.second > 0 }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().height(12.dp), Arrangement.spacedBy(2.dp)) { for ((_, count, color) in present) Box(Modifier.weight(count.toFloat()).height(12.dp).background(color, MaterialTheme.shapes.extraSmall)) }
        Legend(present.map { it.third to "${it.first}: ${it.second}" })
    }
}

/**
 * The steps of a trace as bars. Computer and phone have clocks that aren't in step, so each gets
 * its own group that starts at its own zero.
 */
@Composable
fun Waterfall(spans: List<SpanRecord>, chosen: SpanRecord?, choose: (SpanRecord) -> Unit) {
    val parents = remember(spans) { spans.associate { it.spanId to it.parentSpanId } }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val groups = spans.groupBy { it.node }
        for ((node, steps) in groups) {
            val zero = steps.minOf { it.start }
            fun offset(span: SpanRecord) = (span.start.epochSecond - zero.epochSecond) * 1e3 + (span.start.nano - zero.nano) / 1e6
            val total = steps.maxOf { offset(it) + it.durationMs }.coerceAtLeast(0.001)
            Text("${if (node == "phone") "Phone" else "Computer"}, ${length(total / 1000)}${if (groups.size > 1) " on its own clock" else ""}", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleSmall)
            for (span in steps) {
                val depth = generateSequence(parents[span.spanId]) { parents[it] }.take(8).count { it in parents }
                val color = when (span.status) { SpanStatus.OK -> Hue.first; SpanStatus.ERROR -> Hue.critical; SpanStatus.SUPPRESSED -> Hue.warning; SpanStatus.CANCELLED -> Color.Gray }
                Card({ choose(span) }, Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(if (span === chosen) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent), shape = MaterialTheme.shapes.small) {
                    Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
                        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                            Text(span.name + if (span.status == SpanStatus.OK) "" else "  (${span.status.name.lowercase()})", Modifier.weight(1f).padding(start = (depth * 8).dp), style = MaterialTheme.typography.bodyMedium)
                            Text(length(span.durationMs / 1000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                            drawRect(Color(0x12FFFFFF))
                            val width = (size.width * span.durationMs / total).toFloat().coerceAtLeast(3.dp.toPx())
                            drawRoundRect(color, Offset((size.width * offset(span) / total).toFloat().coerceIn(0f, size.width - width), 0f), Size(width, size.height), CornerRadius(3.dp.toPx()))
                        }
                    }
                }
            }
        }
    }
}
