package np.com.manjultamrakar.glyphkit.android

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import np.com.manjultamrakar.glyphkit.engine.library.LibraryAction
import np.com.manjultamrakar.glyphkit.glyphscript.Blend
import np.com.manjultamrakar.glyphkit.glyphscript.BuiltInPatterns
import np.com.manjultamrakar.glyphkit.glyphscript.Direction
import np.com.manjultamrakar.glyphkit.glyphscript.Easing
import np.com.manjultamrakar.glyphkit.glyphscript.EasingType
import np.com.manjultamrakar.glyphkit.glyphscript.Effect
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScript
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScripts
import np.com.manjultamrakar.glyphkit.glyphscript.Track
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.ui.Group
import np.com.manjultamrakar.glyphkit.ui.Heading
import np.com.manjultamrakar.glyphkit.ui.Measure
import np.com.manjultamrakar.glyphkit.ui.NothingSlider
import np.com.manjultamrakar.glyphkit.ui.PatternPreview

private fun words(name: String) = name.lowercase().replace('_', ' ').replaceFirstChar(Char::uppercase)

@Composable
fun StudioScreen(app: GlyphApplication, id: String, insets: PaddingValues, back: () -> Unit) {
    val original = remember { app.client.library.value.items.firstOrNull { it.id == id }?.script ?: BuiltInPatterns.byId[id] }
    if (original == null) return Column(Modifier.padding(insets)) { Heading("Studio", back, "This pattern isn't here any more.") }
    var text by rememberSaveable { mutableStateOf(GlyphJson.encodeToString(original)) }
    var earlier by remember { mutableStateOf(listOf<String>()) }
    val script = remember(text) { GlyphJson.decodeFromString<GlyphScript>(text) }
    val problems = remember(script) { GlyphScripts.compile(script, app.engine.device, app.engine.settings.safety).errors }
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf<String?>(null) }
    fun change(next: GlyphScript) { if (next != script) { earlier = (earlier + text).takeLast(30); text = GlyphJson.encodeToString(next) } }
    fun change(index: Int, track: Track) = change(script.copy(tracks = script.tracks.toMutableList().also { it[index] = track }))

    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = insets.calculateTopPadding())) {
        Heading("Studio", back)
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            PatternPreview(script, app.engine.device, Modifier.height(150.dp))
            Column {
                Button({ failure = app.tryOut(script).message }, enabled = problems.isEmpty()) { Text("Try") }
                OutlinedButton({ earlier.lastOrNull()?.let { text = it; earlier = earlier.dropLast(1) } }, enabled = earlier.isNotEmpty()) { Text("Undo") }
            }
        }
        LazyColumn(contentPadding = PaddingValues(top = 12.dp, bottom = insets.calculateBottomPadding()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (problem in problems.take(3)) item { Text(problem.message, color = MaterialTheme.colorScheme.error) }
            failure?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            item { Group {
                Section("Pattern") {
                    OutlinedTextField(script.name, { change(script.copy(name = it.take(60))) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                    Amount("Length", script.durationMs / 1000f, 0.5f..10f, "%.1f s") { change(script.copy(durationMs = (it * 10).roundToInt() * 100)) }
                    Amount("Brightness", script.brightness.toFloat() * 100, 5f..100f, "%.0f%%") { change(script.copy(brightness = it.roundToInt() / 100.0)) }
                    Toggle("Repeat until stopped", script.repeatCount == 0) { change(script.copy(repeatCount = if (it) 0 else 1)) }
                    if (script.repeatCount > 0) Amount("Plays", script.repeatCount.toFloat(), 1f..10f, "%.0f") { change(script.copy(repeatCount = it.roundToInt())) }
                }
                for ((index, track) in script.tracks.withIndex()) key(index) {
                Section(if (track.children.isEmpty()) "Track ${index + 1}" else "Group of ${track.children.size} tracks") {
                    if (track.children.isEmpty()) TrackEditor(track, script) { change(index, it) }
                    else Text("Groups are played as they are. Ask an agent to change what is inside.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (script.tracks.size > 1) TextButton({ change(script.copy(tracks = script.tracks.filterIndexed { i, _ -> i != index })) }) { Text("Remove") }
                }
            }
            } }
            item {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ change(script.copy(tracks = script.tracks + Track("ARC", Effect.WAVE))) }) { Text("Add a track") }
                    Button(
                        { scope.launch { failure = app.client.act(LibraryAction.Edit(id, script, "Edited in Studio"))?.let(::problemText); if (failure == null) back() } },
                        enabled = problems.isEmpty() && script != original,
                    ) { Text(if (id in BuiltInPatterns.byId) "Save as a copy" else "Save") }
                }
            }
        }
    }
}

@Composable
private fun TrackEditor(track: Track, script: GlyphScript, change: (Track) -> Unit) {
    val targets = (listOf("ALL", "ARC", "A", "B", "A,B", "C1-C12", "C13-C24") + script.groups.keys + track.target).distinct()
    val effect = track.effect ?: return
    val effects = Effect.entries.filter { (it == Effect.KEYFRAMES) == (effect == Effect.KEYFRAMES) }
    Choice("Lights", targets, track.target, { when (it) { "ALL" -> "All"; "ARC" -> "Arc"; else -> it } }) { change(track.copy(target = it)) }
    Choice("Effect", effects, effect, { words(it.name) }) { change(track.copy(effect = it)) }
    Text(effect.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Amount("Brightest", track.maximumBrightness.toFloat() * 100, 0f..100f, "%.0f%%") { change(track.copy(maximumBrightness = maxOf(it.roundToInt() / 100.0, track.minimumBrightness))) }
    Amount("Darkest", track.minimumBrightness.toFloat() * 100, 0f..100f, "%.0f%%") { change(track.copy(minimumBrightness = minOf(it.roundToInt() / 100.0, track.maximumBrightness))) }
    if (track.speedBinding == null) Amount("Speed", track.speed.toFloat(), 0.2f..4f, "%.1f×") { change(track.copy(speed = (it * 10).roundToInt() / 10.0)) }
    else Text("Its speed follows ${track.speedBinding!!.parameter}.", style = MaterialTheme.typography.bodySmall)
    if ("tailLength" in effect.uses) Amount("Tail", track.tailLength.toFloat(), 0f..24f, "%.0f lights") { change(track.copy(tailLength = it.roundToInt().toDouble())) }
    if ("width" in effect.uses) Amount("Width", track.width.toFloat(), 1f..24f, "%.0f lights") { change(track.copy(width = it.roundToInt().toDouble())) }
    if ("count" in effect.uses) Amount("How many", track.count.toFloat(), 1f..12f, "%.0f") { change(track.copy(count = it.roundToInt())) }
    if ("density" in effect.uses) Amount("How dense", track.density.toFloat() * 100, 5f..100f, "%.0f%%") { change(track.copy(density = it.roundToInt() / 100.0)) }
    if (effect.spatial) Toggle("Reverse direction", track.direction == Direction.REVERSE) { change(track.copy(direction = if (it) Direction.REVERSE else Direction.FORWARD)) }
    if (track.easing.type != EasingType.CUBIC_BEZIER) Choice("Movement", EasingType.entries - EasingType.CUBIC_BEZIER, track.easing.type, { words(it.name) }) { change(track.copy(easing = Easing(it))) }
    Choice("Mix with tracks above", Blend.entries, track.blend, { words(it.name) }) { change(track.copy(blend = it)) }
}

@Composable
private fun Amount(label: String, value: Float, range: ClosedFloatingPointRange<Float>, format: String, done: (Float) -> Unit) {
    var now by remember(value) { mutableStateOf(value) }
    Measure(label, format.format(now))
    NothingSlider(now.coerceIn(range), { now = it }, range) { done(now) }
}
