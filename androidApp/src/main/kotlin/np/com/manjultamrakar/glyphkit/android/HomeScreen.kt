package np.com.manjultamrakar.glyphkit.android

import android.Manifest
import android.app.TimePickerDialog
import android.os.Build
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import np.com.manjultamrakar.glyphkit.device.ConnectionState
import np.com.manjultamrakar.glyphkit.engine.playback.PlaybackSettings
import np.com.manjultamrakar.glyphkit.engine.protocol.PairingCodes
import np.com.manjultamrakar.glyphkit.engine.protocol.linkName
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.ui.Group
import np.com.manjultamrakar.glyphkit.ui.Heading
import np.com.manjultamrakar.glyphkit.ui.Ink
import np.com.manjultamrakar.glyphkit.ui.LocalRowShape
import np.com.manjultamrakar.glyphkit.ui.Measure
import np.com.manjultamrakar.glyphkit.ui.NothingSlider
import np.com.manjultamrakar.glyphkit.ui.NothingSwitch
import np.com.manjultamrakar.glyphkit.ui.OpenRow
import np.com.manjultamrakar.glyphkit.ui.PhonePreview
import np.com.manjultamrakar.glyphkit.ui.Quiet

@Composable
fun HomeScreen(app: GlyphApplication, insets: PaddingValues, open: (String) -> Unit) {
    val frame = app.engine.frame.collectAsState()
    val hardware by app.engine.hardware.collectAsState()
    var settings by remember { mutableStateOf(app.engine.settings) }
    fun change(change: (PlaybackSettings) -> PlaybackSettings) {
        settings = change(settings)
        app.changeSettings(settings)
    }
    LazyColumn(contentPadding = insets, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Heading("GlyphKit") }
        item { Box(Modifier.fillMaxWidth(), Alignment.Center) { PhonePreview(app.engine.device, { frame.value }, Modifier.height(400.dp).padding(vertical = 12.dp)) } }
        item {
            Button({ app.engine.stopAll() }, Modifier.fillMaxWidth().height(52.dp), colors = ButtonDefaults.buttonColors(Ink.red, Color.White)) { Text("Stop lights") }
        }
        item {
            val library by app.client.library.collectAsState()
            Group {
                ConnectionCard(app)
                OpenRow("Rules", if (library.rules.isEmpty()) "What plays when. Connect your computer to see it." else "What plays when. ${library.rules.count { it.enabled }} of ${library.rules.size} are on.") { open("rules") }
            }
        }
        item {
            Group {
                Section { Toggle("Use the lights", settings.enabled, "Off holds every pattern back") { on -> change { it.copy(enabled = on) } } }
                Section {
                    var brightness by remember { mutableFloatStateOf(settings.safety.maxBrightness.toFloat()) }
                    Measure("Highest brightness", "${(brightness * 100).roundToInt()}%")
                    NothingSlider(brightness, { brightness = it }, 0.1f..1f, { change { it.copy(safety = it.safety.copy(maxBrightness = brightness.toDouble())) } })
                }
                Section { Toggle("Less flashing", settings.safety.reducedFlashing) { on -> change { it.copy(safety = it.safety.copy(reducedFlashing = on)) } } }
                Section {
                    Toggle("Quiet hours", settings.quietHours.enabled, "From ${settings.quietHours.from} to ${settings.quietHours.to}") { on -> change { it.copy(quietHours = it.quietHours.copy(enabled = on)) } }
                    if (settings.quietHours.enabled) Row {
                        TimeButton("Starts", settings.quietHours.from) { time -> change { it.copy(quietHours = it.quietHours.copy(from = time)) } }
                        TimeButton("Ends", settings.quietHours.to) { time -> change { it.copy(quietHours = it.quietHours.copy(to = time)) } }
                    }
                }
            }
        }
        hardware.lastError?.let { item { Text(it.hint, Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.error) } }
        item {
            Group {
                OpenRow("Test the lights", app.profile?.label ?: "${Build.MODEL} has no lights GlyphKit knows. Patterns only show in the picture above.") { open("test") }
                OpenRow("Inspector", "Events, rules and logs as they happen") { open("inspector") }
                OpenRow("Diagnostics", "For a bug report") { open("diagnostics") }
                OpenRow("Licences", "GlyphKit ${BuildConfig.VERSION_NAME} and what it is made of") { open("licences") }
            }
        }
    }
}

@Composable
private fun TimeButton(label: String, time: String, change: (String) -> Unit) {
    val context = LocalContext.current
    TextButton({
        val now = LocalTime.parse(time)
        TimePickerDialog(context, { _, hour, minute -> change("%02d:%02d".format(Locale.ROOT, hour, minute)) }, now.hour, now.minute, DateFormat.is24HourFormat(context)).show()
    }) { Text("$label $time") }
}

@Composable
private fun ConnectionCard(app: GlyphApplication) {
    val state by app.client.state.collectAsState()
    Section("Computer") {
        when (val now = state) {
            is ConnectionState.Connected -> {
                Text("Connected to ${now.desktopName} over ${linkName(now.path)}")
                WifiPermission(app, state)
                TextButton({ app.client.unpair() }, Modifier.offset(x = (-12).dp)) { Text("Forget this computer") }
            }
            is ConnectionState.Connecting -> {
                Text("Not connected")
                Text(
                    if (now.lastError == ErrorCode.TRANSPORT_AUTH_FAILED) "The computer doesn't know this phone any more. Forget it here and pair again."
                    else if (now.lastError == ErrorCode.PROTOCOL_VERSION_MISMATCH) ErrorCode.PROTOCOL_VERSION_MISMATCH.hint
                    else if (app.client.network != null) "Make sure glyphkit daemon is running and that both are on the same Wi-Fi or on Tailscale. The USB cable works too."
                    else "Connect the USB cable and run glyphkit daemon, then glyphkit connect, on the computer. To do without the cable later, run glyphkit network both.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                WifiPermission(app, state)
                TextButton({ app.client.unpair() }, Modifier.offset(x = (-12).dp)) { Text("Forget this computer") }
            }
            ConnectionState.NotPaired -> PairingForm(app)
        }
    }
}

@Composable
private fun WifiPermission(app: GlyphApplication, state: ConnectionState) {
    var needed by remember(state) { mutableStateOf(app.needsLocalNetwork) }
    var refused by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        needed = !granted
        refused = !granted
        if (granted) app.client.start()
    }
    if (!needed) return
    Text(
        if (refused) "Android didn't allow it. You can still allow nearby devices for GlyphKit in the phone's settings." else "To connect over Wi-Fi, Android needs your permission to reach devices on your network.",
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Button({ ask.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) }) { Text("Allow Wi-Fi connection") }
}

@Composable
private fun PairingForm(app: GlyphApplication) {
    val scope = rememberCoroutineScope()
    var code by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val ready = code.length == PairingCodes.LENGTH && !busy
    fun pair() {
        busy = true
        scope.launch {
            problem = when (app.client.pair(code)) {
                null -> null
                ErrorCode.TRANSPORT_AUTH_FAILED -> "That code is wrong or too old. Run glyphkit pair again."
                ErrorCode.DAEMON_UNREACHABLE -> "The computer can't be reached. Pairing needs the USB cable once: check it and run glyphkit connect."
                else -> "Pairing didn't work. Update GlyphKit on the phone and the computer."
            }
            busy = false
        }
    }
    Text("Run glyphkit pair on your computer and type the code it shows.")
    OutlinedTextField(
        code, { text -> code = PairingCodes.clean(text); problem = null }, Modifier.fillMaxWidth(),
        label = { Text("Pairing code") }, singleLine = true, isError = problem != null,
        supportingText = problem?.let { { Text(it) } },
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Characters, autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions { if (ready) pair() },
    )
    Button(
        ::pair,
        enabled = ready,
    ) { Text(if (busy) "Pairing…" else "Pair") }
}

@Composable
fun Section(title: String? = null, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = LocalRowShape.current, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(8.dp)) {
            if (title != null) Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
fun Toggle(label: String, on: Boolean, detail: String? = null, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch, onValueChange = change), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            if (detail != null) Quiet(detail)
        }
        NothingSwitch(on)
    }
}
