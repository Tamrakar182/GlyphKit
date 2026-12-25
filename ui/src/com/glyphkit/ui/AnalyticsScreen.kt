package com.glyphkit.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.glyphkit.engine.insights.Dashboard
import com.glyphkit.engine.insights.Incident
import com.glyphkit.engine.insights.InsightSource
import com.glyphkit.engine.insights.NamedCount
import com.glyphkit.engine.insights.Ratio
import com.glyphkit.engine.insights.SessionState
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.observability.api.TimeRange
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

enum class AnalyticsSection(val label: String) { OVERVIEW("Overview"), ACTIVITY("Development"), LIGHTS("Lights"), HEALTH("Health"), MCP("Agent tools") }

private val ranges = listOf(TimeRange.LAST_HOUR to "Last hour", TimeRange.TODAY to "Today", TimeRange.LAST_7_DAYS to "7 days", TimeRange.LAST_30_DAYS to "30 days", TimeRange.LAST_90_DAYS to "90 days")

@Composable
fun AnalyticsScreen(source: InsightSource, insets: PaddingValues, openTrace: (String) -> Unit) {
    var range by rememberSaveable { mutableStateOf(TimeRange.TODAY) }
    var section by rememberSaveable { mutableStateOf(AnalyticsSection.OVERVIEW) }
    var project by rememberSaveable { mutableStateOf<String?>(null) }
    var data by remember { mutableStateOf<Dashboard?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(source, range) {
        while (true) { val next = source.dashboard(range); failed = next == null; if (next != null) data = next; delay(5_000) }
    }
    val now = data
    val side = LayoutDirection.Ltr
    Column(Modifier.padding(start = insets.calculateLeftPadding(side), end = insets.calculateRightPadding(side), top = insets.calculateTopPadding())) {
        Heading("Analytics")
        Chips(AnalyticsSection.entries, section, { it.label }) { section = it }
        Chips(ranges.map { it.first }, range, { chosen -> ranges.first { it.first == chosen }.second }) { range = it }
        val projects = now?.activity?.let { it.builds.mapNotNull { build -> build.project } + it.turns.mapNotNull { turn -> turn.project } }.orEmpty().distinct().sorted()
        if (section == AnalyticsSection.ACTIVITY && projects.size > 1) Chips(listOf<String?>(null) + projects, project.takeIf { it in projects }, { it ?: "Every project" }) { project = it }
        // A new grid for each section: a grid that is already laid out doesn't notice items added in its other columns.
        key(section, now == null) { LazyVerticalStaggeredGrid(StaggeredGridCells.Adaptive(340.dp), contentPadding = PaddingValues(top = 8.dp, bottom = insets.calculateBottomPadding()), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalItemSpacing = 12.dp) {
        if (now == null) item { Quiet(if (failed) "This can't be loaded. Is the desktop agent running?" else "Loading…") }
        else {
            if (failed) item(span = StaggeredGridItemSpan.FullLine) { Text("Not up to date: the computer doesn't answer.", color = MaterialTheme.colorScheme.error) }
            if (now.local) item(span = StaggeredGridItemSpan.FullLine) { Quiet("Only what this phone recorded. Connect the computer to see everything.") }
            when (section) {
                AnalyticsSection.OVERVIEW -> overview(now)
                AnalyticsSection.ACTIVITY -> activity(now, project, openTrace)
                AnalyticsSection.LIGHTS -> lights(now)
                AnalyticsSection.HEALTH -> health(now, openTrace)
                AnalyticsSection.MCP -> mcp(now, openTrace)
            }
        }
        } }
    }
}

@Composable
fun <T> Chips(options: List<T>, chosen: T, name: (T) -> String, choose: (T) -> Unit) = Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
    for (option in options) FilterChip(
        option == chosen, { choose(option) }, { Text(name(option)) },
        colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary),
    )
}

@Composable
private fun Tile(label: String, value: String, detail: String? = null) = Card(Modifier.fillMaxSize(), shape = LocalRowShape.current, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
    Column(Modifier.padding(16.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Dots are for numbers. A name in them would be hard to read.
        Text(value, style = if (value.length <= 9 && !value.first().isLetter()) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge)
        if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Two tiles next to each other, so a phone's narrow column isn't one long list. */
@Composable
private fun Tiles(vararg tiles: Triple<String, String, String?>) = Group {
    for (pair in tiles.toList().chunked(2)) Row(Modifier.height(IntrinsicSize.Max), Arrangement.spacedBy(rowGap)) {
        for ((label, value, detail) in pair) Column(Modifier.weight(1f)) { Tile(label, value, detail) }
    }
}

private fun share(ratio: Ratio?) = ratio?.let { "${number((it.percent * 10).roundToInt() / 10.0)}%" } ?: "–"
private fun of(ratio: Ratio?, what: String) = ratio?.let { "${"%,d".format(it.good)} of ${"%,d".format(it.total)} $what" } ?: "Nothing yet"

private fun LazyStaggeredGridScope.overview(it: Dashboard) {
    val o = it.overview
    item { Tiles(Triple("Development events", "%,d".format(o.events), null), Triple("Success rate", share(o.success), of(o.success, "builds and turns"))) }
    item { Tiles(Triple("Active sessions", "${o.activeSessions}", null), Triple("Connected phones", "${o.connectedDevices}", null)) }
    item { Tiles(Triple("Lights available", share(o.hardware), of(o.hardware, "times they were needed")), Triple("Messages delivered", share(o.delivery), o.delivery?.let { "${it.total - it.good} lost" } ?: "Nothing yet")) }
    item { Tiles(Triple("Most active tool", o.topIntegration ?: "–", null), Triple("Most played pattern", o.topPattern ?: "–", null)) }
    item { SessionsCard(it) }
}

@Composable
private fun SessionsCard(it: Dashboard) = Panel("Agents right now") {
    if (it.activity.sessions.isEmpty()) Quiet("No agent is reporting. Run glyphkit setup on the computer to connect one.")
    for (session in it.activity.sessions.take(10)) Line("${session.source}${session.project?.let { name -> ", $name" }.orEmpty()}",
        when (session.state) { SessionState.WORKING -> "Working"; SessionState.WAITING -> "Waiting for you"; SessionState.IDLE -> "Idle" } + " since ${clock(session.since)}" + if (session.subagents > 0) ", ${session.subagents} subagents" else "")
}

@Composable
fun Panel(title: String, content: @Composable () -> Unit) = Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) { Text(title, style = MaterialTheme.typography.titleMedium); content() }
}

private fun LazyStaggeredGridScope.activity(it: Dashboard, project: String?, openTrace: (String) -> Unit) {
    val a = it.activity
    val builds = a.builds.filter { project == null || it.project == project }
    val turns = a.turns.filter { project == null || it.project == project }
    item { SessionsCard(it) }
    item {
        ChartCard("When you develop", a.days.filter { it.counts.sum() > 0 }.reversed().map { it.day to "${it.counts.sum()} events" }, "Nothing has been reported yet.") { show -> ActivityHeatmap(a.days, show) }
    }
    item {
        ChartCard("Build times", builds.reversed().map { moment(it.at) to "${length(it.seconds)}, ${if (it.succeeded) "succeeded" else "failed"}" }, "No builds in this time. Run glyphkit setup gradle to connect Gradle.", openTrace,
            listOf(Hue.first to "Succeeded", Hue.critical to "Failed ✕")) { show -> BuildColumns(builds, show) }
    }
    item {
        Panel("Builds") {
            if (a.buildsSucceeded + a.buildsFailed + a.buildsCancelled == 0L) Quiet("None in this time.") else Parts(listOf(Triple("Succeeded", a.buildsSucceeded, Hue.first), Triple("Failed", a.buildsFailed, Hue.critical), Triple("Cancelled", a.buildsCancelled, Color.Gray)))
            for (type in a.failureTypes) Line("Failed: ${type.name.lowercase()}", "${type.count}")
        }
    }
    item {
        ChartCard("Agent turns", turns.map { "${it.source}, ${moment(it.start)}" to length((it.end.toEpochMilli() - it.start.toEpochMilli()) / 1000.0) }, "No finished turns in this time.", openTrace,
            turns.map { it.source }.distinct().map { Hue.source(it) to it }) { show -> TurnTimeline(turns, show) }
    }
    item {
        ChartCard("Working at once", a.concurrent.reversed().map { moment(it.at) to number(it.value) }, "No agent turns in this time.") { show -> Lines(listOf(Triple("Agents", Hue.first, a.concurrent)), "at once", show, steps = true) }
    }
    item {
        Tiles(
            Triple("Turns finished", "%,d".format(a.turnsCompleted), "${a.turnsInterrupted} interrupted, ${a.turnsFailed} failed"), Triple("Typical turn", a.typicalTurnSeconds?.let(::length) ?: "–", null),
            Triple("Waited for approval", length(a.waitingSeconds), if (a.approvals == 1L) "1 request" else "${a.approvals} requests"), Triple("Longest session", a.longestSessionSeconds?.let(::length) ?: "–", null),
        )
    }
}

private fun LazyStaggeredGridScope.lights(it: Dashboard) {
    val g = it.glyph
    item { Tiles(Triple("Time with light", length(g.activeSeconds), "Frames sent, not light seen"), Triple("Average brightness", g.averageBrightness?.let { "${(it * 100).roundToInt()}%" } ?: "–", "As commanded")) }
    item { ChartCard("Most played", g.patterns.map { it.name to "${it.count} times, ${it.detail}" }, "Nothing has played in this time.") { Bars(g.patterns) } }
    item {
        val most = g.channels.maxOfOrNull { it.count } ?: 0
        ChartCard("Which lights are used", if (most == 0L) emptyList() else g.channels.map { it.name to "${it.count} s" }, "Nothing has played in this time.") {
            Column {
                PhonePreview(DeviceProfile.PHONE_2A, { FloatArray(g.channels.size) { i -> g.channels[i].count.toFloat() / most } }, Modifier.fillMaxWidth(), lightsOnly = true)
                Quiet("Brighter means used longer. The most: $most s.")
            }
        }
    }
    item { ChartCard("Held back", g.suppressed.map { it.name to "${it.count}" }, "Nothing was held back.") { Bars(g.suppressed.map { it.copy(name = reasons[it.name] ?: it.name) }) } }
}

private val reasons = mapOf("QUIET_HOURS" to "Quiet hours", "SWITCHED_OFF" to "Lights switched off", "INVALID_PATTERN" to "Pattern not allowed", "EXPIRED_IN_QUEUE" to "Waited too long", "QUEUE_FULL" to "Too many at once")

private fun LazyStaggeredGridScope.health(it: Dashboard, openTrace: (String) -> Unit) {
    val h = it.health
    item {
        ChartCard("Answer time of the phone", h.latency.reversed().map { moment(it.at) to "${number(it.value)} ms, slow ones ${number(it.second ?: 0.0)} ms" }, "No messages in this time.", legend = listOf(Hue.first to "Typical", Hue.second to "Slowest 5%")) { show ->
            Lines(listOf(Triple("Typical", Hue.first, h.latency), Triple("Slowest 5%", Hue.second, h.latency.map { it.copy(value = it.second ?: it.value) })), "ms", show)
        }
    }
    item { Tiles(Triple("Light sessions opened", share(h.sessions), of(h.sessions, "attempts")), Triple("Frames on time", share(h.skippedFrames), h.skippedFrames?.let { "${"%,d".format(it.total - it.good)} skipped" } ?: "Nothing yet")) }
    item { Panel("Messages") { Line("Lost", "${h.dropped}"); Line("Arrived twice, ignored", "${h.duplicates}"); Line("Not understood", "${h.rejected}") } }
    item {
        val lines = h.memory.entries.map { (node, points) -> Triple(if (node == "phone") "Phone" else "Computer", if (node == "phone") Hue.second else Hue.first, points) }
        ChartCard("Memory", lines.flatMap { line -> line.third.reversed().take(20).map { "${line.first}, ${moment(it.at)}" to "${number(it.value)} MiB" } }, "Not measured yet.", legend = lines.map { it.second to it.first }) { show -> Lines(lines, "MiB", show) }
    }
    item { ChartCard("Trouble with the lights", h.hardwareErrors.map { it.name to "${it.count}" }, "None reported. Nothing's SDK hides most errors, though.") { Bars(h.hardwareErrors, Hue.critical) } }
    item { Incidents("Crashes", h.crashes, "None in this time.", openTrace) }
    item { Incidents("Latest failures", h.errors, "None in this time.", openTrace) }
    item { Incidents("Connection history", h.connections, "Nothing in this time.", openTrace) }
}

private fun LazyStaggeredGridScope.mcp(it: Dashboard, openTrace: (String) -> Unit) {
    val m = it.mcp
    item { Tiles(Triple("Calls that worked", share(m.success), of(m.success, "calls")), Triple("Animations made", "${m.patterns}", null)) }
    item { ChartCard("Tool calls", m.calls.reversed().map { moment(it.at) to number(it.value) }, "No agent has called a tool in this time.") { show -> Lines(listOf(Triple("Calls", Hue.first, m.calls)), "calls", show) } }
    item { ChartCard("Most used tools", m.tools.map { it.name to "${it.calls} calls, ${it.failures} failed, typically ${it.typicalMs?.let(::number) ?: "–"} ms" }, "None yet.") { Bars(m.tools.map { NamedCount(it.name.removePrefix("glyph_"), it.calls, if (it.failures > 0) "${it.failures} failed" else null) }) } }
    item { ChartCard("Agents", m.clients.map { it.name to "${it.count} calls" }, "None yet.") { Bars(m.clients) } }
    item { Panel("Rules made by agents") { if (m.rules.isEmpty()) Quiet("None.") else for (rule in m.rules) Text(rule, style = MaterialTheme.typography.bodyMedium) } }
    item { Incidents("Failed calls", m.failures, "None in this time.", openTrace) }
    item { Incidents("Previews", m.previews, "None in this time.", openTrace) }
}

@Composable
private fun Incidents(title: String, all: List<Incident>, none: String, openTrace: (String) -> Unit) = Panel(title) {
    if (all.isEmpty()) Quiet(none)
    var more by remember { mutableStateOf(false) }
    for (it in if (more) all else all.take(5)) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text(it.title.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase).replace("Mcp", "MCP"), style = MaterialTheme.typography.bodyMedium)
            Text(listOfNotNull(moment(it.at), it.detail).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        it.traceId?.let { id -> TextButton({ openTrace(id) }) { Text("Trace") } }
    }
    if (all.size > 5 && !more) TextButton({ more = true }) { Text("Show ${all.size - 5} more") }
}
