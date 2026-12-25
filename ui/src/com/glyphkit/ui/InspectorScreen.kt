package com.glyphkit.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.glyphkit.engine.insights.Fact
import com.glyphkit.engine.insights.InsightSource
import com.glyphkit.engine.insights.InspectorPage
import com.glyphkit.engine.insights.InspectorQuery
import com.glyphkit.engine.insights.InspectorRow
import com.glyphkit.engine.insights.InspectorTab
import com.glyphkit.engine.insights.Tone
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.observability.api.Severity
import com.glyphkit.observability.api.SpanRecord
import kotlinx.coroutines.delay

/** A sign next to the words, so a state is never told by colour alone. */
private fun sign(tone: Tone) = when (tone) { Tone.GOOD -> "✓ "; Tone.BAD -> "✕ "; Tone.WARNING -> "! "; else -> "" }

@Composable
private fun inkOf(tone: Tone) = when (tone) { Tone.BAD -> MaterialTheme.colorScheme.error; Tone.MUTED -> MaterialTheme.colorScheme.onSurfaceVariant; else -> MaterialTheme.colorScheme.onSurface }

@Composable
fun InspectorScreen(source: InsightSource, insets: PaddingValues, copy: (String) -> Unit, openTrace: (String) -> Unit, back: (() -> Unit)? = null) {
    var tab by rememberSaveable { mutableStateOf(InspectorTab.EVENTS) }
    var text by rememberSaveable { mutableStateOf("") }
    var from by rememberSaveable { mutableStateOf<String?>(null) }
    var project by rememberSaveable { mutableStateOf<String?>(null) }
    var session by rememberSaveable { mutableStateOf<String?>(null) }
    var level by rememberSaveable { mutableStateOf(Severity.TRACE) }
    var paused by rememberSaveable { mutableStateOf(false) }
    var page by remember { mutableStateOf<InspectorPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(source, tab, text, from, project, session, level, paused) {
        val events = tab == InspectorTab.EVENTS || tab == InspectorTab.ANIMATIONS || tab == InspectorTab.HARDWARE
        val query = InspectorQuery(tab, text.ifBlank { null }, from.takeIf { events }, project.takeIf { events }, session, minimumLevel = level)
        do { val next = source.page(query); failed = next == null; if (next != null) page = next; delay(if (tab == InspectorTab.HARDWARE || tab == InspectorTab.SCHEDULER) 1_000 else 2_000) } while (!paused)
    }
    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(rowGap)) {
        item {
            Column(Modifier.padding(bottom = 10.dp)) {
            Heading("Inspector", back) { TextButton({ paused = !paused }) { Text(if (paused) "Resume" else "Pause") } }
            Chips(InspectorTab.entries, tab, { it.label }) { tab = it; page = null; open = null }
            if (tab != InspectorTab.PERFORMANCE && tab != InspectorTab.CRASHES) OutlinedTextField(text, { text = it.take(80) }, Modifier.widthIn(max = 480.dp).fillMaxWidth(), label = { Text("Search") }, singleLine = true)
            if (tab == InspectorTab.LOGS) Chips(listOf(Severity.TRACE, Severity.INFO, Severity.WARN, Severity.ERROR), level, { when (it) { Severity.TRACE -> "Everything"; Severity.INFO -> "Info and up"; Severity.WARN -> "Warnings and up"; else -> "Errors" } }) { level = it }
            if (tab == InspectorTab.EVENTS) {
                Chips(listOf(Severity.TRACE, Severity.ERROR), level.takeIf { it == Severity.ERROR } ?: Severity.TRACE, { if (it == Severity.ERROR) "Failures" else "All events" }) { level = it }
                page?.sources?.takeIf { it.size > 1 }?.let { sources -> Chips(listOf<String?>(null) + sources, from, { it ?: "Every tool" }) { from = it } }
                page?.projects?.takeIf { it.size > 1 }?.let { projects -> Chips(listOf<String?>(null) + projects, project, { it ?: "Every project" }) { project = it } }
            }
            session?.let { TextButton({ session = null }) { Text("Only session ${it.take(12)} – show all") } }
            }
        }
        val now = page
        if (now == null || now.tab != tab) item { Quiet(if (failed) "This can't be loaded. Is the desktop agent running?" else "Loading…") }
        else {
            if (failed) item { Text("Not up to date: the computer doesn't answer.", color = MaterialTheme.colorScheme.error) }
            now.levels?.let { levels -> item { PhonePreview(DeviceProfile.PHONE_2A, { levels.toFloatArray() }, Modifier.height(190.dp).padding(bottom = 10.dp), lightsOnly = true) } }
            if (now.state.isNotEmpty()) item { Column(Modifier.padding(bottom = 10.dp)) { Panel(if (tab == InspectorTab.RULES) "Rules" else "Now") { Facts(now.state) } } }
            if (now.rows.isEmpty()) item { Quiet("Nothing here${if (text.isNotBlank()) " that matches" else " yet"}.") }
            itemsIndexed(now.rows, key = { _, row -> row.id }) { i, row ->
                Entry(row, rowShape(i, now.rows.size), open == row.id, { open = if (open == row.id) null else row.id }, copy, openTrace.takeIf { row.traceId != null }) { session = it }
            }
        }
    }
}

@Composable
private fun Facts(facts: List<Fact>) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    for (fact in facts) if (fact.value.length > 40 || '\n' in fact.value) Column {
        Text(fact.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(sign(fact.tone) + fact.value, style = MaterialTheme.typography.bodyMedium, color = inkOf(fact.tone))
    } else Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Text(fact.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(sign(fact.tone) + fact.value, style = MaterialTheme.typography.bodyMedium, color = inkOf(fact.tone))
    }
}

@Composable
private fun Entry(row: InspectorRow, shape: Shape, open: Boolean, toggle: () -> Unit, copy: (String) -> Unit, openTrace: ((String) -> Unit)?, onlySession: (String) -> Unit) =
    Card(toggle, Modifier.fillMaxWidth(), shape = shape, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Text(sign(row.tone) + row.title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = inkOf(row.tone))
                row.at?.let { Text(clock(it, "HH:mm:ss"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            row.subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (open) {
                Facts(row.facts)
                Row {
                    if (openTrace != null) TextButton({ openTrace(row.traceId!!) }) { Text("Open trace") }
                    row.facts.firstOrNull { it.label == "Session" }?.let { TextButton({ onlySession(it.value) }) { Text("Only this session") } }
                    row.json?.let { TextButton({ copy(it) }) { Text("Copy JSON") } }
                }
            }
        }
    }

@Composable
fun TraceScreen(source: InsightSource, id: String, insets: PaddingValues, back: () -> Unit) {
    var spans by remember { mutableStateOf<List<SpanRecord>?>(null) }
    var chosen by remember { mutableStateOf<SpanRecord?>(null) }
    var failed by remember { mutableStateOf(false) }
    // The phone's steps come a moment later, so a fresh trace is read a few times.
    LaunchedEffect(id) { repeat(5) { val next = source.trace(id); failed = next == null && spans == null; if (next != null) spans = next; delay(1_500) } }
    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Heading("Trace", back, id)
        }
        val now = spans
        item {
            when {
                now == null -> Quiet(if (failed) "This can't be loaded. Is the desktop agent running?" else "Loading…")
                now.isEmpty() -> Quiet("This trace is gone. Traces are kept for seven days.")
                else -> Waterfall(now, chosen) { chosen = if (chosen === it) null else it }
            }
        }
        chosen?.let { span ->
            item {
                Panel(span.name) {
                    Facts(listOfNotNull(Fact("Result", span.status.name), span.errorCode?.let { Fact("Error", it.name, Tone.BAD) }, span.errorCode?.let { Fact("What to try", it.hint) }, Fact("Took", length(span.durationMs / 1000)), Fact("Started", clock(span.start, "HH:mm:ss.SSS"))) + span.attributes.map { Fact(it.key, it.value) })
                }
            }
        }
    }
}

/** Every file of a diagnostic bundle, to read before it is saved. Nothing here sends it anywhere. */
@Composable
fun DiagnosticsScreen(load: suspend () -> Map<String, String>?, insets: PaddingValues, save: (Map<String, String>) -> Unit, back: (() -> Unit)? = null) {
    var files by remember { mutableStateOf<Map<String, String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { files = load(); failed = files == null }
    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(rowGap)) {
        item {
            Column(Modifier.padding(bottom = 10.dp)) {
            Heading("Diagnostics", back)
            Quiet("For a bug report. Keys, prompts, commands and personal paths are already removed. GlyphKit never sends this anywhere; read it, save it and decide yourself.")
            files?.let { TextButton({ save(it) }) { Text("Save as a ZIP file") } }
            }
        }
        val now = files
        if (now == null) item { Quiet(if (failed) "This can't be loaded. Is the desktop agent running?" else "Collecting…") }
        else itemsIndexed(now.entries.toList(), key = { _, file -> file.key }) { i, (name, text) ->
            Card({ open = if (open == name) null else name }, Modifier.fillMaxWidth(), shape = rowShape(i, now.size), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp)) {
                    Line(name, "%,d characters".format(text.length))
                    if (open == name) SelectionContainer { Text(if (text.length > 20_000) text.take(20_000) + "\n…the rest is in the ZIP file" else text, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
}
