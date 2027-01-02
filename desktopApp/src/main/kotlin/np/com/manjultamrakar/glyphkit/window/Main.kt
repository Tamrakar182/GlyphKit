package np.com.manjultamrakar.glyphkit.window

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.awt.desktop.AppReopenedListener
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import np.com.manjultamrakar.glyphkit.engine.insights.Dashboard
import np.com.manjultamrakar.glyphkit.engine.insights.InsightSource
import np.com.manjultamrakar.glyphkit.engine.insights.InspectorPage
import np.com.manjultamrakar.glyphkit.engine.insights.InspectorQuery
import np.com.manjultamrakar.glyphkit.engine.protocol.DEFAULT_PORT
import np.com.manjultamrakar.glyphkit.observability.api.GlyphJson
import np.com.manjultamrakar.glyphkit.observability.api.SpanRecord
import np.com.manjultamrakar.glyphkit.observability.api.TimeRange
import np.com.manjultamrakar.glyphkit.observability.diagnostics.DiagnosticBundle
import np.com.manjultamrakar.glyphkit.ui.AnalyticsScreen
import np.com.manjultamrakar.glyphkit.ui.DiagnosticsScreen
import np.com.manjultamrakar.glyphkit.ui.InspectorScreen
import np.com.manjultamrakar.glyphkit.ui.NothingTheme
import np.com.manjultamrakar.glyphkit.ui.TraceScreen
import np.com.manjultamrakar.glyphkit.window.resources.Res
import np.com.manjultamrakar.glyphkit.window.resources.ic_glyph
import np.com.manjultamrakar.glyphkit.window.resources.icon
import org.jetbrains.compose.resources.painterResource

private val usualHome = File(System.getenv("GLYPHKIT_HOME") ?: "${System.getProperty("user.home")}/.glyphkit")

class Agent(private val home: File = usualHome, private val port: Int = System.getenv("GLYPHKIT_PORT")?.toIntOrNull() ?: DEFAULT_PORT) : InsightSource {
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()

    private suspend fun call(path: String, body: String? = null): String? = withContext(Dispatchers.IO) {
        try {
            val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/v1$path")).timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer ${File(home, "token").readText().trim()}")
            if (body != null) request.POST(HttpRequest.BodyPublishers.ofString(body))
            http.send(request.build(), HttpResponse.BodyHandlers.ofString()).takeIf { it.statusCode() == 200 }?.body()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun dashboard(range: TimeRange): Dashboard? = call("/dashboard?range=$range")?.let { GlyphJson.decodeFromString(it) }
    override suspend fun page(query: InspectorQuery): InspectorPage? = call("/inspect", GlyphJson.encodeToString(query))?.let { GlyphJson.decodeFromString(it) }
    override suspend fun trace(id: String): List<SpanRecord>? = call("/traces/${id.filter(Char::isLetterOrDigit)}")?.let { GlyphJson.decodeFromString(it) }

    suspend fun state(): String {
        val status = call("/status") ?: return "The desktop agent isn't running"
        return if (GlyphJson.parseToJsonElement(status).jsonObject["phone"] is JsonObject) "Phone connected" else "No phone connected"
    }

    suspend fun diagnostics(): Map<String, String>? = call("/diagnostics")?.let { GlyphJson.decodeFromString(it) }
}

private val sans = FontFamily(Font("geist.ttf"))
private val serif = FontFamily(Font("roboto_serif_light.ttf"))
private val dots = FontFamily(Font("doto_round.ttf"))

enum class Place(val label: String, val icon: ImageVector) { ANALYTICS("Analytics", Icons.Outlined.BarChart), INSPECTOR("Inspector", Icons.Outlined.Search), DIAGNOSTICS("Diagnostics", Icons.Outlined.BugReport) }

@Composable
fun Window(source: InsightSource, diagnostics: suspend () -> Map<String, String>?, start: Place = Place.ANALYTICS, top: Dp = 0.dp, copy: (String) -> Unit = {}, save: (Map<String, String>) -> Unit = {}) = NothingTheme(sans, serif, dots) {
    var place by remember { mutableStateOf(start) }
    var trace by remember { mutableStateOf<String?>(null) }
    Surface(Modifier.fillMaxSize()) {
        Row(Modifier.padding(top = top)) {
            NavigationRail { for (it in Place.entries) NavigationRailItem(place == it, { place = it; trace = null }, { Icon(it.icon, null) }, label = { Text(it.label) }) }
            Column(Modifier.weight(1f)) {
                val insets = PaddingValues(24.dp)
                val id = trace
                when {
                    id != null -> TraceScreen(source, id, insets) { trace = null }
                    place == Place.ANALYTICS -> AnalyticsScreen(source, insets) { trace = it }
                    place == Place.INSPECTOR -> InspectorScreen(source, insets, copy, { trace = it })
                    else -> DiagnosticsScreen(diagnostics, insets, save)
                }
            }
        }
    }
}

fun main() {
    val mac = System.getProperty("os.name").startsWith("Mac")
    if (mac) {
        System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua")
        System.setProperty("apple.awt.enableTemplateImages", "true")
    }
    val windows = System.getProperty("os.name").startsWith("Windows")
    val firstTime = !usualHome.exists()
    val only = if (windows) OnlyWindow(usualHome) else null
    if (only?.first == false) return
    val windowsAgent = WindowsAgent.here()
    val agent = Agent()
    application {
        var visible by remember { mutableStateOf(true) }
        var opened by remember { mutableStateOf(0) }
        fun show() { visible = true; opened++ }
        LaunchedEffect(Unit) {
            val desktop = if (Desktop.isDesktopSupported()) Desktop.getDesktop() else return@LaunchedEffect
            if (desktop.isSupported(Desktop.Action.APP_EVENT_REOPENED)) desktop.addAppEventListener(AppReopenedListener { show() })
        }
        if (windowsAgent != null) LaunchedEffect(Unit) {
            withContext(Dispatchers.IO) { windowsAgent.start() }
            if (firstTime) windowsAgent.openSetup()
        }
        if (only != null) LaunchedEffect(Unit) { while (true) { if (withContext(Dispatchers.IO) { only.wanted() }) show(); delay(300) } }
        if (isTraySupported) {
            var state by remember { mutableStateOf("Looking for the desktop agent") }
            LaunchedEffect(Unit) { while (true) { state = agent.state(); delay(5_000) } }
            Tray(painterResource(if (windows) Res.drawable.icon else Res.drawable.ic_glyph), tooltip = "GlyphKit", onAction = ::show) {
                Item(state, enabled = false) {}
                Separator()
                Item("Open GlyphKit", onClick = ::show)
                if (windowsAgent != null) Item("Set up in a terminal", onClick = windowsAgent::openSetup)
                Separator()
                Item("Quit GlyphKit", onClick = ::exitApplication)
            }
        }
        val size = rememberWindowState(size = DpSize(1180.dp, 820.dp))
        if (visible) Window({ if (isTraySupported) visible = false else exitApplication() }, size, title = "GlyphKit", icon = painterResource(Res.drawable.icon)) {
            remember {
                if (mac) {
                    for (name in listOf("fullWindowContent", "transparentTitleBar")) window.rootPane.putClientProperty("apple.awt.$name", true)
                    window.rootPane.putClientProperty("apple.awt.windowTitleVisible", false)
                    MacTitleBar.handleDoubleClicks(window)
                }
            }
            LaunchedEffect(opened) { if (opened > 0) window.toFront() }
            Window(agent, agent::diagnostics, top = if (mac) 28.dp else 0.dp, copy = { Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(it), null) }) { files ->
                val dialog = FileDialog(null as Frame?, "Save diagnostics", FileDialog.SAVE).apply { file = "glyphkit-diagnostics.zip"; isVisible = true }
                dialog.file?.let { DiagnosticBundle(files).writeTo(File(dialog.directory, it)) }
            }
        }
    }
}
