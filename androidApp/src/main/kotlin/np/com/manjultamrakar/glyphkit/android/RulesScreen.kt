package np.com.manjultamrakar.glyphkit.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import np.com.manjultamrakar.glyphkit.engine.library.ItemStatus
import np.com.manjultamrakar.glyphkit.engine.library.RuleAction
import np.com.manjultamrakar.glyphkit.engine.rules.DefaultRules
import np.com.manjultamrakar.glyphkit.engine.rules.Rule
import np.com.manjultamrakar.glyphkit.engine.rules.RuleSettings
import np.com.manjultamrakar.glyphkit.engine.rules.reportsDuration
import np.com.manjultamrakar.glyphkit.glyphscript.BuiltInPatterns
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.ui.Group
import np.com.manjultamrakar.glyphkit.ui.Heading

fun eventLabel(type: EventType): String = when (type) {
    EventType.AGENT_INPUT_REQUIRED -> "An agent asks something"
    EventType.AGENT_TURN_FAILED -> "An agent stops with an error"
    EventType.BUILD_STARTED -> "A build starts"
    else -> assignable.firstOrNull { it.first == type }?.second ?: type.name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)
}

private fun sourceName(source: String?) = when (source) { null -> "Any tool"; "gradle" -> "Gradle"; else -> authorName(source) }
private fun span(ms: Long?) = when { ms == null || ms == 0L -> "None"; ms % 60_000 == 0L -> "${ms / 60_000} min"; else -> "${ms / 1000} s" }

@Composable
fun RulesScreen(app: GlyphApplication, insets: PaddingValues, back: () -> Unit) {
    val library by app.client.library.collectAsState()
    val scope = rememberCoroutineScope()
    var problem by remember { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf("") }
    var asking by remember { mutableStateOf<RuleAction?>(null) }
    fun act(action: RuleAction) {
        scope.launch {
            problem = app.client.act(action)?.let { if (it == ErrorCode.RULE_INVALID) "That doesn't fit. A pattern that repeats for ever needs an event with an end." else problemText(it) }
        }
    }
    val patterns = BuiltInPatterns.all.map { it.id!! to it.name } + library.items.filter { it.status == ItemStatus.SAVED }.map { it.id to it.script.name }
    fun patternName(id: String) = patterns.firstOrNull { it.first == id }?.second ?: "$id (missing)"

    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Heading("Rules", back, "What plays when. If several fit, the most important one wins, then the most specific.")
        }
        problem?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (library.rules.isEmpty()) item { Text("There are no rules here. Connect your computer to see them, or bring back the built-in ones.") }
        if (library.rules.isNotEmpty()) item { Group { for (rule in library.rules) key(rule.id) {
            fun change(change: (RuleSettings) -> RuleSettings) = act(RuleAction.Change(rule.id, change(rule.settings)))
            Section {
                val whenever = rule.events.map(::eventLabel).reduceOrNull { all, next -> "$all, or ${next.replaceFirstChar(Char::lowercase)}" }.orEmpty()
                Toggle(rule.name, rule.enabled, "$whenever. ${summary(rule, patternName(rule.patternId))}") { on -> change { it.copy(enabled = on) } }
                if (editing != rule.id) TextButton({ editing = rule.id }, Modifier.offset(x = (-12).dp)) { Text("Change") } else {
                    Choice("Plays", patterns.map { it.first }, rule.patternId, ::patternName) { id -> change { it.copy(patternId = id) } }
                    Choice("From", (listOf(null, "claude-code", "codex", "opencode", "antigravity", "gradle") + rule.source).distinct(), rule.source, ::sourceName) { source -> change { it.copy(source = source) } }
                    if (rule.events.any(::reportsDuration) || rule.minDurationMs != null) {
                        Choice("Only if it took at least", (listOf(null, 5_000L, 10_000L, 30_000L, 60_000L, 300_000L) + rule.minDurationMs).distinct(), rule.minDurationMs, ::span) { ms -> change { it.copy(minDurationMs = ms) } }
                    }
                    Choice("Pause before it plays again", (listOf(0L, 5_000L, 30_000L, 60_000L, 300_000L) + rule.cooldownMs).distinct(), rule.cooldownMs, ::span) { ms -> change { it.copy(cooldownMs = ms) } }
                    if (rule.project != null) TextButton({ change { it.copy(project = null) } }) { Text("Use for every project") }
                    Row(Modifier.offset(x = (-12).dp)) {
                        TextButton({ asking = RuleAction.Delete(rule.id) }) { Text("Delete") }
                        TextButton({ editing = "" }) { Text("Done") }
                    }
                }
            }
        } } }
        item {
            TextButton({ asking = RuleAction.Restore() }) { Text("Bring back built-in rules") }
        }
    }
    asking?.let { action ->
        val delete = action is RuleAction.Delete
        AlertDialog(
            { asking = null }, { TextButton({ asking = null; act(action) }) { Text(if (delete) "Delete" else "Bring back") } }, dismissButton = { TextButton({ asking = null }) { Text("Cancel") } },
            title = { Text(if (delete) "Delete this rule?" else "Bring back the built-in rules?") },
            text = { Text(if (delete) "To silence it for a while, switch it off instead." else "The ${DefaultRules.all.size} rules GlyphKit starts with return to how they were. Rules with other names stay.") },
        )
    }
}

private fun summary(rule: Rule, pattern: String) = listOfNotNull(
    "Plays $pattern", rule.source?.let { "only from ${sourceName(it)}" }, rule.project?.let { "only for $it" },
    rule.minDurationMs?.let { "after at least ${span(it)}" }, rule.maxDurationMs?.let { "after at most ${span(it)}" },
    rule.cooldownMs.takeIf { it > 0 }?.let { "with a pause of ${span(it)}" },
).joinToString(", ")
