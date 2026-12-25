package com.glyphkit.android

import android.content.ClipData
import android.content.ClipboardManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.glyphkit.device.ConnectionState
import com.glyphkit.engine.library.ItemStatus
import com.glyphkit.observability.diagnostics.DiagnosticBundle
import com.glyphkit.ui.AnalyticsScreen
import com.glyphkit.ui.DiagnosticsScreen
import com.glyphkit.ui.InspectorScreen
import com.glyphkit.ui.TraceScreen

/** Three tabs, and full screens on top of them. Each screen is a short text, so it survives rotation and process death. */
@Composable
fun AppScreens(app: GlyphApplication, insets: PaddingValues, hardwareTest: @Composable (PaddingValues, back: () -> Unit) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    // "", "test", "rules", "inspector", "diagnostics", "licences", "licence:<name>", "trace:<id>", "pattern:<id>" or "studio:<id>".
    var open by rememberSaveable { mutableStateOf("") }
    val id = open.substringAfter(':', "")
    var traceFrom by rememberSaveable { mutableStateOf("") }
    fun openTrace(trace: String) { traceFrom = open; open = "trace:$trace" }
    fun back() { open = if (open.startsWith("studio:")) "pattern:$id" else if (open.startsWith("trace:")) traceFrom else if (open.startsWith("licence:")) "licences" else "" }
    BackHandler(open.isNotEmpty() || tab != 0) { if (open.isNotEmpty()) back() else tab = 0 }
    val connection by app.client.state.collectAsState()
    val insights = if (connection is ConnectionState.Connected) app.client.insights else app.ownInsights
    val clipboard = LocalContext.current.getSystemService(ClipboardManager::class.java)
    val saver = rememberDiagnosticsSaver()
    when {
        open == "test" -> hardwareTest(insets, ::back)
        open == "rules" -> RulesScreen(app, insets, ::back)
        open == "inspector" -> InspectorScreen(insights, insets, { clipboard.setPrimaryClip(ClipData.newPlainText("GlyphKit", it)) }, ::openTrace, ::back)
        open == "diagnostics" -> DiagnosticsScreen(app::diagnostics, insets, saver, ::back)
        open == "licences" -> LicencesScreen(insets, ::back) { open = "licence:$it" }
        open.startsWith("licence:") -> LicenceScreen(id, insets, ::back)
        open.startsWith("trace:") -> TraceScreen(insights, id, insets, ::back)
        open.startsWith("studio:") -> StudioScreen(app, id, insets, ::back)
        open.startsWith("pattern:") -> PatternScreen(app, id, insets, ::back) { open = "studio:$id" }
        else -> Column {
            Box(Modifier.weight(1f)) {
                val inner = PaddingValues(insets.calculateStartPadding(LayoutDirection.Ltr), insets.calculateTopPadding(), insets.calculateEndPadding(LayoutDirection.Ltr), 16.dp)
                when (tab) { 0 -> HomeScreen(app, inner) { open = it }; 1 -> PatternsScreen(app, inner) { open = "pattern:$it" }; else -> AnalyticsScreen(insights, inner, ::openTrace) }
            }
            val library by app.client.library.collectAsState()
            val waiting = library.items.count { it.status == ItemStatus.SUGGESTED }
            NavigationBar(containerColor = MaterialTheme.colorScheme.background) {
                NavigationBarItem(tab == 0, { tab = 0 }, { Icon(painterResource(R.drawable.ic_home), null) }, label = { Text("Home") })
                NavigationBarItem(
                    tab == 1, { tab = 1 },
                    { BadgedBox({ if (waiting > 0) Badge { Text("$waiting") } }) { Icon(painterResource(R.drawable.ic_glyph), null) } }, label = { Text("Patterns") },
                )
                NavigationBarItem(tab == 2, { tab = 2 }, { Icon(painterResource(R.drawable.ic_analytics), null) }, label = { Text("Analytics") })
            }
        }
    }
}

/** Lets the person choose where the file goes. */
@Composable
private fun rememberDiagnosticsSaver(): (Map<String, String>) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<Map<String, String>?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { target ->
        val files = pending
        if (target != null && files != null) context.contentResolver.openOutputStream(target)?.use { DiagnosticBundle(files).writeTo(it) }
        pending = null
    }
    return { files -> pending = files; launcher.launch("glyphkit-diagnostics.zip") }
}
