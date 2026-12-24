package com.glyphkit.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.glyphkit.device.PhoneLibrary
import com.glyphkit.engine.library.ItemStatus
import com.glyphkit.engine.library.LibraryAction
import com.glyphkit.engine.library.LibraryItem
import com.glyphkit.glyphscript.BuiltInPatterns
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.Refinement
import com.glyphkit.glyphscript.Refiner
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventType
import com.glyphkit.ui.PatternPreview
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

fun authorName(author: String) = when (author) {
    "claude-code" -> "Claude Code"
    "codex", "codex-cli", "codex-mcp-client" -> "Codex"
    "user" -> "You"
    else -> author
}

/** Events a person can choose for a pattern, in their words. */
val assignable = listOf(
    EventType.AGENT_TURN_STARTED to "An agent is working", EventType.AGENT_TURN_COMPLETED to "An agent finishes", EventType.AGENT_APPROVAL_REQUESTED to "An agent needs approval",
    EventType.BUILD_SUCCEEDED to "A build succeeds", EventType.BUILD_FAILED to "A build fails", EventType.TEST_FAILED to "Tests fail",
)

@Composable
fun PatternsScreen(app: GlyphApplication, insets: PaddingValues, open: (String) -> Unit) {
    val library by app.client.library.collectAsState()
    val suggested = library.items.filter { it.status == ItemStatus.SUGGESTED }.groupBy { it.batch ?: it.id }.values
    val saved = library.items.filter { it.status == ItemStatus.SAVED }.sortedByDescending { it.favourite }
    LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = insets, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        fun heading(text: String, detail: String? = null) = item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(top = 8.dp)) {
                Text(text, style = MaterialTheme.typography.titleLarge)
                if (detail != null) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Text("Patterns", style = MaterialTheme.typography.headlineMedium) }
        heading("Agent creations", if (suggested.isEmpty()) "Ask an agent for an animation, for example: “Make three calm comets for my phone.” They appear here for you to choose from." else null)
        for (batch in suggested) {
            val first = batch.first()
            item(span = { GridItemSpan(maxLineSpan) }) { Text("${authorName(first.author)} made ${batch.size} ${if (batch.size == 1) "animation" else "animations"}. ${first.revisions.first().note.takeIf { it != "Suggested" }.orEmpty()}") }
            items(batch, key = { it.id }) { PatternCard(app, it.script, note(it, library)) { open(it.id) } }
        }
        if (saved.isNotEmpty()) {
            heading("Saved")
            items(saved, key = { it.id }) { PatternCard(app, it.script, note(it, library)) { open(it.id) } }
        }
        heading("Built in")
        items(BuiltInPatterns.all, key = { "built-in-${it.id}" }) { PatternCard(app, it, used(it.id!!, library)) { open(it.id!!) } }
    }
}

private fun used(id: String, library: PhoneLibrary) = if (library.rules.any { it.patternId == id && it.enabled }) "In use" else null
private fun note(item: LibraryItem, library: PhoneLibrary) =
    listOfNotNull(if (item.favourite) "Favourite" else null, used(item.id, library), if (item.feedback.any { !it.answered }) "Change requested" else null, if (item.current > 1) "Version ${item.current}" else null).joinToString(" · ").ifEmpty { null }

@Composable
private fun PatternCard(app: GlyphApplication, script: GlyphScript, note: String?, open: () -> Unit) {
    Card(open, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(12.dp), Arrangement.spacedBy(4.dp)) {
            PatternPreview(script, app.engine.device, Modifier.fillMaxWidth())
            Text(script.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(note ?: "%.1f s".format(script.durationMs / 1000.0), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

fun problemText(error: ErrorCode) = when (error) {
    ErrorCode.TRANSPORT_LOST, ErrorCode.TRANSPORT_ACK_TIMEOUT -> "Your computer isn't connected, so this can't be saved now."
    ErrorCode.RULE_INVALID -> "That doesn't fit. A pattern in use can't be deleted, and one that repeats for ever needs an event with an end."
    ErrorCode.PATTERN_UNSAFE -> "This would flash too fast. Make it slower or dimmer."
    else -> error.hint
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PatternScreen(app: GlyphApplication, id: String, insets: PaddingValues, back: () -> Unit, openStudio: () -> Unit) {
    val library by app.client.library.collectAsState()
    val item = library.items.firstOrNull { it.id == id }
    val saved = item?.script ?: BuiltInPatterns.byId[id]
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<String?>(null) }
    if (saved == null) {
        Column(Modifier.padding(insets)) { Text("This pattern isn't here any more."); TextButton(back) { Text("Back") } }
        return
    }
    fun act(action: LibraryAction, then: () -> Unit = {}) { scope.launch { problem = app.client.act(action)?.let(::problemText); if (problem == null) then() } }

    // Quick changes are tried here first and only kept when the person says so.
    var brightness by remember(saved) { mutableFloatStateOf(saved.brightness.toFloat()) }
    var pace by remember(saved) { mutableFloatStateOf(1f) }
    val script = remember(saved, brightness, pace) { Refiner.stretch(saved.copy(brightness = brightness.toDouble()), 1.0 / pace) }

    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(saved.name, style = MaterialTheme.typography.headlineMedium)
            Text(listOfNotNull(saved.description.ifEmpty { null }, item?.let { "By ${authorName(it.author)}" } ?: "Built in").joinToString(". "), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item { Row(Modifier.fillMaxWidth(), Arrangement.Center) { PatternPreview(script, app.engine.device, Modifier.height(340.dp), lightsOnly = false) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ problem = app.tryOut(script).let { answer -> answer.message ?: answer.suppressed?.let { "The lights are switched off on the Home tab." } } }, Modifier.weight(1f)) { Text("Try on the lights") }
                OutlinedButton({ app.engine.stopAll() }) { Text("Stop") }
            }
        }
        problem?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (item?.status == ItemStatus.SUGGESTED) item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ act(LibraryAction.Save(id)) }, Modifier.weight(1f)) { Text("Keep it") }
                OutlinedButton({ act(LibraryAction.Reject(id), back) }) { Text("Reject") }
            }
        }
        item {
            Section("Adjust") {
                Text("Brightness: ${(brightness * 100).roundToInt()}%")
                Slider(brightness, { brightness = it }, valueRange = 0.05f..1f)
                Text("Speed: %.1f×".format(pace))
                Slider(pace, { pace = it }, valueRange = 0.5f..2f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ act(LibraryAction.Edit(id, script, "Brightness and speed")) }, enabled = script != saved) { Text(if (item == null) "Save as a copy" else "Save") }
                    TextButton(openStudio) { Text("Open in Studio") }
                }
            }
        }
        item {
            Section("Play it when") {
                for (rule in library.rules.filter { it.patternId == id && it.enabled }) Text("Now: ${rule.name}", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((event, label) in assignable) AssistChip({ act(LibraryAction.Assign(id, event)) }, { Text(label) })
                }
            }
        }
        if (item != null && item.author != "user") item {
            Section("Ask ${authorName(item.author)} for a change") {
                Text("It sees this the next time you talk to it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (change in Refinement.entries) AssistChip({ act(LibraryAction.Ask(id, change)) }, { Text(change.label) })
                    AssistChip({ asking = "ask" }, { Text("In your own words…") })
                }
                for (wish in item.feedback.filter { !it.answered }) Text("Asked: ${listOfNotNull(wish.change?.label, wish.text).joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
            }
        }
        if (item != null && item.revisions.size > 1) item {
            Section("Versions") {
                for (revision in item.revisions.asReversed()) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("${revision.number}. ${revision.note} (${authorName(revision.author)})", Modifier.weight(1f))
                    if (revision.number != item.current) TextButton({ act(LibraryAction.Restore(id, revision.number)) }) { Text("Restore") }
                }
            }
        }
        item {
            FlowRow {
                TextButton({ act(LibraryAction.Duplicate(id), back) }) { Text("Duplicate") }
                if (item != null) {
                    TextButton({ asking = "rename" }) { Text("Rename") }
                    TextButton({ act(LibraryAction.Favourite(id, !item.favourite)) }) { Text(if (item.favourite) "Remove from favourites" else "Favourite") }
                    TextButton({ asking = "delete" }) { Text("Delete") }
                }
                TextButton(back) { Text("Back") }
            }
        }
    }
    when (asking) {
        "rename" -> TextDialog("Rename", saved.name, 60, { asking = null }) { act(LibraryAction.Rename(id, it)) }
        "ask" -> TextDialog("What should change?", "", 200, { asking = null }) { act(LibraryAction.Ask(id, text = it)) }
        "delete" -> AlertDialog({ asking = null }, { TextButton({ asking = null; act(LibraryAction.Delete(id), back) }) { Text("Delete") } }, dismissButton = { TextButton({ asking = null }) { Text("Cancel") } },
            title = { Text("Delete ${saved.name}?") }, text = { Text("Its earlier versions go too.") })
    }
}

@Composable
private fun TextDialog(title: String, initial: String, longest: Int, close: () -> Unit, done: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(close, { TextButton({ close(); done(text) }, enabled = text.isNotBlank()) { Text("Done") } }, dismissButton = { TextButton(close) { Text("Cancel") } },
        title = { Text(title) }, text = { OutlinedTextField(text, { text = it.take(longest) }) })
}

@Composable
fun <T> Choice(label: String, options: List<T>, chosen: T, name: (T) -> String, choose: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(label)
        Column {
            OutlinedButton({ open = true }) { Text(name(chosen)) }
            DropdownMenu(open, { open = false }) { for (option in options) DropdownMenuItem({ Text(name(option)) }, { open = false; choose(option) }) }
        }
    }
}
