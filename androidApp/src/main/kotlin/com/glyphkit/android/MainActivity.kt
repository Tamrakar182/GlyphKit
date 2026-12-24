package com.glyphkit.android

import android.Manifest
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.glyphkit.device.ConnectionState
import com.glyphkit.ui.PhonePreview

class MainActivity : ComponentActivity() {
    private val askToNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        if (savedInstanceState == null) askToNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
        val app = application as GlyphApplication
        app.observability.performance.startupFinished()
        window.addOnFrameMetricsAvailableListener({ _, metrics, _ -> app.observability.performance.frameRendered(metrics.getMetric(FrameMetrics.TOTAL_DURATION)) }, Handler(Looper.getMainLooper()))
        setContent {
            GlyphTheme {
                Surface(Modifier.fillMaxSize()) {
                    val safe = WindowInsets.safeDrawing.asPaddingValues()
                    val insets = PaddingValues(16.dp, safe.calculateTopPadding() + 16.dp, 16.dp, safe.calculateBottomPadding() + 16.dp)
                    // Android only lets an app start this while it is on screen, so it starts as soon as there is a computer.
                    val connection by app.client.state.collectAsState()
                    LaunchedEffect(connection is ConnectionState.NotPaired) {
                        if (connection is ConnectionState.NotPaired) GlyphService.stop(this@MainActivity) else GlyphService.start(this@MainActivity)
                    }
                    AppScreens(app, insets) { HardwareTestScreen(app, it, ::start) }
                }
            }
        }
    }

    private fun start(check: HardwareCheck) {
        if (check.needsBackground) GlyphService.start(this)
        (application as GlyphApplication).hardwareTest.start(check)
    }
}

@Composable
private fun HardwareTestScreen(app: GlyphApplication, insets: PaddingValues, start: (HardwareCheck) -> Unit) {
    val state by app.hardwareTest.state.collectAsState()
    val frame = app.engine.frame.collectAsState()
    val hardware by app.engine.hardware.collectAsState()
    LazyColumn(
        contentPadding = insets,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("Hardware test", style = MaterialTheme.typography.headlineMedium)
            Text(
                if (app.profile != null) app.profile.label else "${Build.MODEL} has no lights GlyphKit knows, so this only shows the picture.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item {
            Box(Modifier.fillMaxWidth(), Alignment.Center) { PhonePreview(app.engine.device, { frame.value }, Modifier.height(300.dp)) }
        }
        items(HardwareCheck.entries) { check ->
            CheckCard(check, state, { start(check) }, { app.hardwareTest.stop() }) { app.hardwareTest.answer(check, it) }
        }
        item {
            val submit = remember(state.running) { app.hardwareTest.averageSubmitMs() }
            Text(
                listOfNotNull(
                    "Output: ${hardware.output}",
                    submit?.let { "Typical time for one frame: %.2f ms".format(it) },
                    "Failed frames: ${hardware.failedFrames}",
                    hardware.lastError?.let { "Last error: $it. ${it.hint}" },
                ).joinToString("\n"),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CheckCard(check: HardwareCheck, state: HardwareTestState, start: () -> Unit, stop: () -> Unit, answer: (Verdict) -> Unit) {
    val result = state.results[check]
    val running = state.running == check
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text(check.title, style = MaterialTheme.typography.titleMedium)
            Text(check.instruction, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                running -> FilledTonalButton(stop) { Text("Stop") }
                result?.errorCode != null -> {
                    Text("Didn't work. ${result.errorCode.hint}", color = MaterialTheme.colorScheme.error)
                    Button(start) { Text("Try again") }
                }
                result?.ended?.completed == true && result.verdict == null -> {
                    Text(check.question, style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ answer(Verdict.YES) }) { Text("Yes") }
                        FilledTonalButton({ answer(Verdict.NO) }) { Text("No") }
                        TextButton({ answer(Verdict.NOT_SURE) }) { Text("Not sure") }
                    }
                }
                else -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(start) { Text(if (result == null) "Start" else "Run again") }
                    result?.verdict?.let { Text(when (it) { Verdict.YES -> "You saw it work"; Verdict.NO -> "You said it didn't work"; Verdict.NOT_SURE -> "Not sure" }) }
                }
            }
        }
    }
}
