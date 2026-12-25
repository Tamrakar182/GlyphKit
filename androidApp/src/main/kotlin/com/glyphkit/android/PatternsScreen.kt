package com.glyphkit.android

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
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
import com.glyphkit.ui.Chips
import com.glyphkit.ui.Group
import com.glyphkit.ui.Heading
import com.glyphkit.ui.Measure
import com.glyphkit.ui.NothingSlider
import com.glyphkit.ui.PatternPreview
import com.glyphkit.ui.Quiet
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

fun authorName(author: String) = when (author) {
    "claude-code" -> "Claude Code"
    "codex", "codex-cli", "codex-mcp-client" -> "Codex"
    "opencode" -> "OpenCode"
    "user" -> "You"
    else -> if (author.startsWith("antigravity")) "Antigravity" else author
}

/** Events a person can choose for a pattern, in their words. */
val assignable = listOf(
    EventType.AGENT_TURN_STARTED to "An agent is working", EventType.AGENT_TURN_COMPLETED to "An agent finishes", EventType.AGENT_APPROVAL_REQUESTED to "An agent needs approval",
    EventType.BUILD_SUCCEEDED to "A build succeeds", EventType.BUILD_FAILED to "A build fails", EventType.TEST_FAILED to "Tests fail",
)

private enum class Shelf(val label: String) { BUILT_IN("Built in"), SAVED("Saved"), SUGGESTED("From agents") }

/** A pattern as the gallery shows it. */
private class Exhibit(val id: String, val script: GlyphScript, val note: String?)

/** One phone at a time, to swipe through. */
@Composable
fun PatternsScreen(app: GlyphApplication, insets: PaddingValues, open: (String) -> Unit) {
    val library by app.client.library.collectAsState()
    val suggested = library.items.filter { it.status == ItemStatus.SUGGESTED }
    // Something new to choose from comes first.
    var shelf by rememberSaveable { mutableStateOf(if (suggested.isNotEmpty()) Shelf.SUGGESTED else Shelf.BUILT_IN) }
    val shown = when (shelf) {
        Shelf.BUILT_IN -> BuiltInPatterns.all.map { Exhibit(it.id!!, it, used(it.id!!, library)) }
        Shelf.SAVED -> library.items.filter { it.status == ItemStatus.SAVED }.sortedByDescending { it.favourite }.map { Exhibit(it.id, it.script, note(it, library)) }
        Shelf.SUGGESTED -> suggested.groupBy { it.batch ?: it.id }.values.flatten().map { item ->
            Exhibit(item.id, item.script, listOfNotNull("By ${authorName(item.author)}", item.revisions.first().note.takeIf { it != "Suggested" && it.isNotEmpty() }, note(item, library)).joinToString(" · "))
        }
    }
    val side = LayoutDirection.Ltr
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Everything but the phones needs about this much. On a low screen the page scrolls instead.
        val phone = (maxHeight - insets.calculateTopPadding() - 330.dp).coerceIn(240.dp, 520.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = insets.calculateTopPadding(), bottom = insets.calculateBottomPadding()), Arrangement.spacedBy(8.dp)) {
            Column(Modifier.padding(start = insets.calculateLeftPadding(side), end = insets.calculateRightPadding(side))) {
                Heading("Patterns")
                Chips(Shelf.entries, shelf, { if (it == Shelf.SUGGESTED && suggested.isNotEmpty()) "${it.label} (${suggested.size})" else it.label }) { shelf = it }
            }
            if (shown.isEmpty()) Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) {
                Quiet(if (shelf == Shelf.SAVED) "Nothing saved yet. Keep an agent's pattern or change a built-in one, and it stays here." else "Ask an agent for an animation, for example: “Make three calm comets for my phone.” They appear here for you to choose from.")
            } else key(shelf) { Gallery(app, shown, phone, open) }
        }
    }
}

@Composable
private fun Gallery(app: GlyphApplication, shown: List<Exhibit>, height: Dp, open: (String) -> Unit) {
    val pager = rememberPagerState { shown.size }
    var problem by remember(pager.currentPage) { mutableStateOf<String?>(null) }
    val current = shown[pager.currentPage.coerceIn(shown.indices)]
    val device = app.engine.device
    val width = height * (device.width / device.height)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        HorizontalPager(pager, Modifier.padding(vertical = 12.dp), contentPadding = PaddingValues(horizontal = ((maxWidth - width) / 2).coerceAtLeast(0.dp)), pageSpacing = width * 0.32f, key = { shown[it].id }) { page ->
            PatternPreview(
                shown[page].script, device, Modifier.height(height).clip(RoundedCornerShape(32.dp)).clickable(onClickLabel = "Open ${shown[page].script.name}") { open(shown[page].id) },
                lightsOnly = false, playing = page == pager.currentPage,
            )
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        Text(current.script.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(problem ?: current.note ?: "%.1f s".format(current.script.durationMs / 1000.0), style = MaterialTheme.typography.bodyMedium, color = if (problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text("${pager.currentPage + 1}/${shown.size}", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
            Button({ problem = tryProblem(app, current.script) }, Modifier.weight(1f).height(48.dp)) { Text("Try on the lights") }
            OutlinedButton({ open(current.id) }, Modifier.height(48.dp)) { Text("Open") }
        }
    }
}

/** Plays [script] on the lights. Says why when it can't. */
private fun tryProblem(app: GlyphApplication, script: GlyphScript): String? = app.tryOut(script).let { answer -> answer.message ?: answer.suppressed?.let { "The lights are switched off on the Home tab." } }

private fun used(id: String, library: PhoneLibrary) = if (library.rules.any { it.patternId == id && it.enabled }) "In use" else null
private fun note(item: LibraryItem, library: PhoneLibrary) =
    listOfNotNull(if (item.favourite) "Favourite" else null, used(item.id, library), if (item.feedback.any { !it.answered }) "Change requested" else null, if (item.current > 1) "Version ${item.current}" else null).joinToString(" · ").ifEmpty { null }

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
        Column(Modifier.padding(insets)) { Heading("Pattern", back, "This pattern isn't here any more.") }
        return
    }
    fun act(action: LibraryAction, then: () -> Unit = {}) { scope.launch { problem = app.client.act(action)?.let(::problemText); if (problem == null) then() } }

    // Quick changes are tried here first and only kept when the person says so.
    var brightness by remember(saved) { mutableFloatStateOf(saved.brightness.toFloat()) }
    var pace by remember(saved) { mutableFloatStateOf(1f) }
    val script = remember(saved, brightness, pace) { Refiner.stretch(saved.copy(brightness = brightness.toDouble()), 1.0 / pace) }

    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Heading(saved.name, back, listOfNotNull(saved.description.trimEnd('.').ifEmpty { null }, item?.let { "By ${authorName(it.author)}" } ?: "Built in").joinToString(". "))
        }
        item { Row(Modifier.fillMaxWidth(), Arrangement.Center) { PatternPreview(script, app.engine.device, Modifier.height(340.dp), lightsOnly = false) } }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ problem = tryProblem(app, script) }, Modifier.weight(1f)) { Text("Try on the lights") }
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
        item { Group {
            Section("Adjust") {
                Measure("Brightness", "${(brightness * 100).roundToInt()}%")
                NothingSlider(brightness, { brightness = it }, 0.05f..1f)
                Measure("Speed", "%.1f×".format(pace))
                NothingSlider(pace, { pace = it }, 0.5f..2f)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ act(LibraryAction.Edit(id, script, "Brightness and speed")) }, enabled = script != saved) { Text(if (item == null) "Save as a copy" else "Save") }
                    TextButton(openStudio) { Text("Open in Studio") }
                }
            }
            Section("Play it when") {
                for (rule in library.rules.filter { it.patternId == id && it.enabled }) Text("Now: ${rule.name}", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((event, label) in assignable) AssistChip({ act(LibraryAction.Assign(id, event)) }, { Text(label) })
                }
            }
            if (item != null && item.author != "user") Section("Ask ${authorName(item.author)} for a change") {
                Text("It sees this the next time you talk to it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (change in Refinement.entries) AssistChip({ act(LibraryAction.Ask(id, change)) }, { Text(change.label) })
                    AssistChip({ asking = "ask" }, { Text("In your own words…") })
                }
                for (wish in item.feedback.filter { !it.answered }) Text("Asked: ${listOfNotNull(wish.change?.label, wish.text).joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
            }
            if (item != null && item.revisions.size > 1) Section("Versions") {
                for (revision in item.revisions.asReversed()) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("${revision.number}. ${revision.note} (${authorName(revision.author)})", Modifier.weight(1f))
                    if (revision.number != item.current) TextButton({ act(LibraryAction.Restore(id, revision.number)) }) { Text("Restore") }
                }
            }
        } }
        item {
            FlowRow {
                TextButton({ act(LibraryAction.Duplicate(id), back) }) { Text("Duplicate") }
                if (item != null) {
                    TextButton({ asking = "rename" }) { Text("Rename") }
                    TextButton({ act(LibraryAction.Favourite(id, !item.favourite)) }) { Text(if (item.favourite) "Remove from favourites" else "Favourite") }
                    TextButton({ asking = "delete" }) { Text("Delete") }
                }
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
