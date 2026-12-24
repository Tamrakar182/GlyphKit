package com.glyphkit.android

import android.Manifest
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import com.glyphkit.device.PhoneClient
import com.glyphkit.engine.insights.DashboardBuilder
import com.glyphkit.engine.insights.InsightSource
import com.glyphkit.engine.insights.Inspector
import com.glyphkit.engine.insights.InspectorSources
import com.glyphkit.engine.insights.LocalInsights
import com.glyphkit.engine.playback.GlyphEngine
import com.glyphkit.engine.playback.Origin
import com.glyphkit.engine.playback.PlayRequest
import com.glyphkit.engine.playback.PlaybackReport
import com.glyphkit.engine.playback.PlaybackSettings
import com.glyphkit.engine.playback.Priority
import com.glyphkit.engine.playback.SimulatedGlyph
import com.glyphkit.engine.protocol.NetworkPath
import com.glyphkit.engine.protocol.PROTOCOL_VERSION
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.observability.LocalObservability
import com.glyphkit.observability.api.CrashReport
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.ExceptionInfo
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.ObservedApp
import com.glyphkit.observability.diagnostics.DiagnosticExporter
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GlyphApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var observability: LocalObservability; private set
    lateinit var engine: GlyphEngine; private set
    lateinit var client: PhoneClient; private set
    lateinit var hardwareTest: HardwareTest; private set

    /** Null on phones whose lights GlyphKit doesn't know. Those get the simulator. */
    val profile: DeviceProfile? = DeviceProfile.byModel(Build.MODEL)
    val reports = MutableSharedFlow<PlaybackReport>(extraBufferCapacity = 64)

    private lateinit var store: AppStore

    override fun onCreate() {
        super.onCreate()
        store = AppStore(this)
        observability = LocalObservability(ObservedApp("phone", "android", BuildConfig.VERSION_NAME, PROTOCOL_VERSION), File(filesDir, "observability"))
        observability.crashes.install()
        if (observability.crashes.reportRecovery()) observability.logger("app").warn("RECOVERED", "The app crashed last time")
        val output = profile?.let { NothingGlyphOutput(this, it, observability) } ?: SimulatedGlyph(keepFrames = 0)
        engine = GlyphEngine(observability, output, profile ?: DeviceProfile.PHONE_2A, scope, store.settings, onReport = { reports.tryEmit(it) })
        engine.start()
        client = PhoneClient(observability, engine, reports, store, Build.MODEL, BuildConfig.VERSION_NAME, scope)
        hardwareTest = HardwareTest(this)
        observability.analytics.track(EventType.APP_STARTED)
        client.start()
        reconnectOnNetworkChange()
        scope.launch { runCatching { recordExits() } }
        scope.launch { while (true) { observability.performance.sampleMemory(); delay(60_000) } }
    }

    /** A new network may lead to the computer, so there is no point in waiting for the next attempt. */
    private fun reconnectOnNetworkChange() = getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = client.start()
    })

    /** Whether Android keeps the app from reaching the computer over Wi-Fi until the person agrees. */
    val needsLocalNetwork: Boolean get() = Build.VERSION.SDK_INT >= 37 && client.network?.hosts.orEmpty().any { it.path == NetworkPath.WIFI } &&
        checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED

    /** What this phone knows by itself, for when the computer isn't connected. */
    val ownInsights: InsightSource by lazy {
        LocalInsights(DashboardBuilder(observability), Inspector(observability, InspectorSources({ engine.state() to engine.hardware.value }, { client.traffic }, rules = { client.library.value.rules })))
    }

    suspend fun diagnostics(): Map<String, String> = withContext(Dispatchers.IO) {
        val environment = mapOf("appVersion" to BuildConfig.VERSION_NAME, "protocolVersion" to "$PROTOCOL_VERSION", "android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})", "model" to Build.MODEL, "glyphSdk" to "glyph-matrix-sdk 2.0", "kotlin" to KotlinVersion.CURRENT.toString())
        DiagnosticExporter(observability).collect(environment, mapOf(
            "glyph/hardware.json" to GlyphJson.encodeToString(engine.hardware.value), "glyph/scheduler.json" to GlyphJson.encodeToString(engine.state()),
            "glyph/device-profile.json" to GlyphJson.encodeToString(engine.device), "configuration/rules.json" to GlyphJson.encodeToString(client.library.value.rules),
        )).files
    }

    /** Android remembers why the app ended, also when it couldn't write that down itself. */
    private fun recordExits() {
        val preferences = getSharedPreferences("exits", MODE_PRIVATE)
        val seen = preferences.getLong("seen", 0)
        val exits = getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10).filter { it.timestamp > seen }
        for (exit in exits) {
            // Uncaught exceptions are already reported, with their stack.
            val name = when (exit.reason) {
                ApplicationExitInfo.REASON_ANR -> "NotResponding"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "NativeCrash"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "LowMemory"
                ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "ExcessiveResourceUsage"
                else -> continue
            }
            // An ANR comes with the state of every thread. The main one says where it hung.
            val main = if (exit.reason != ApplicationExitInfo.REASON_ANR) emptyList() else runCatching {
                exit.traceInputStream?.bufferedReader()?.useLines { lines -> lines.dropWhile { !it.startsWith("\"main\"") }.drop(1).takeWhile { it.isNotBlank() }.filter { it.trim().startsWith("at ") }.take(30).map { it.trim() }.toList() }
            }.getOrNull().orEmpty()
            observability.crashes.add(CrashReport("exit-${exit.timestamp}", Instant.ofEpochMilli(exit.timestamp), "phone", "android", exit.reason != ApplicationExitInfo.REASON_LOW_MEMORY, "reported by Android", ExceptionInfo(name, exit.description?.let(observability.redaction::text), main), emptyList(), BuildConfig.VERSION_NAME))
        }
        exits.maxOfOrNull { it.timestamp }?.let { preferences.edit().putLong("seen", it).apply() }
    }

    /** Whether the app has a reason to keep running when it isn't on screen. */
    val paired: Boolean get() = store.pairing != null

    /** Plays on this phone's lights because the person asked, so quiet hours don't apply. The limits do. */
    fun tryOut(script: GlyphScript) = engine.submit(
        PlayRequest(script = if (script.repeatCount == 0) script.copy(repeatCount = maxOf(1, 8_000 / script.durationMs)) else script, origin = Origin.USER, priority = Priority.URGENT, key = "try-out"),
    )

    fun changeSettings(settings: PlaybackSettings) {
        store.settings = settings
        engine.update { settings }
    }
}
