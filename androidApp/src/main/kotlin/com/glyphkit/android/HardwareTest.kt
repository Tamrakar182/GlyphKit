package com.glyphkit.android

import android.os.Build
import com.glyphkit.engine.playback.EndReason
import com.glyphkit.engine.playback.Origin
import com.glyphkit.engine.playback.PlayRequest
import com.glyphkit.engine.playback.PlaybackReport
import com.glyphkit.engine.playback.Priority
import com.glyphkit.engine.playback.Stage
import com.glyphkit.glyphscript.Easing
import com.glyphkit.glyphscript.Effect
import com.glyphkit.glyphscript.EasingType
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.Keyframe
import com.glyphkit.glyphscript.Track
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.GlyphJson
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.TimeRange
import com.glyphkit.observability.api.TimeWindow
import com.glyphkit.observability.api.Timestamp
import java.io.File
import java.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

enum class HardwareCheck(val title: String, val instruction: String, val question: String, val needsBackground: Boolean = false) {
    EVERY_LIGHT("Every light in turn", "Turn the phone over. The arc lights up step by step from its lower left end, then the light on the right, then the one at the lower left.", "Did every light come on, in that order?"),
    BRIGHTNESS("Brightness steps", "All lights step through five levels, from dim to full.", "Could you tell five different levels apart?"),
    MOTION("Smooth motion", "A comet runs along the arc three times.", "Did it glide without stutter?"),
    BACKGROUND("Behind another app", "After you press Start, open any other app and turn the phone over. The lights breathe for 30 seconds.", "Did the lights keep going while the other app was open?", needsBackground = true),
}

@Serializable enum class Verdict { YES, NO, NOT_SURE }

@Serializable
data class CheckResult(
    val check: HardwareCheck,
    val at: Timestamp,
    val furthestStage: Stage,
    val ended: EndReason? = null,
    val errorCode: ErrorCode? = null,
    /** What the person saw. Nothing else here proves that light appeared. */
    val verdict: Verdict? = null,
    val model: String = Build.MODEL,
    val android: Int = Build.VERSION.SDK_INT,
)

data class HardwareTestState(val running: HardwareCheck? = null, val results: Map<HardwareCheck, CheckResult> = emptyMap())

/** Four short checks that answer what Nothing's documentation leaves open. */
class HardwareTest(private val app: GlyphApplication) {
    private val file = File(app.filesDir, "hardware-test.json")
    private val _state = MutableStateFlow(HardwareTestState(results = load()))
    val state: StateFlow<HardwareTestState> = _state.asStateFlow()
    private var requestId: String? = null

    init { app.scope.launch { app.reports.collect(::report) } }

    fun start(check: HardwareCheck) {
        val request = PlayRequest(script = script(check), origin = Origin.USER, priority = Priority.URGENT, key = "hardware-test")
        requestId = request.id
        _state.update { HardwareTestState(check, it.results + (check to CheckResult(check, Instant.now(), Stage.ACCEPTED))) }
        app.engine.submit(request)
    }

    fun stop() = app.engine.stopAll()

    fun answer(check: HardwareCheck, verdict: Verdict) {
        // On the simulator there is no light to have seen.
        val seen = verdict == Verdict.YES && app.profile != null
        change(check) { it.copy(verdict = verdict, furthestStage = if (seen) Stage.ILLUMINATION_CONFIRMED else it.furthestStage) }
        app.observability.logger("hardware-test").info("HARDWARE_CHECK_ANSWERED", "${check.name}: $verdict", attributes = mapOf("model" to Build.MODEL, "android" to Build.VERSION.SDK_INT))
        save()
    }

    /** Average time for Nothing's SDK to take a frame, in milliseconds. */
    fun averageSubmitMs(): Double? = app.observability.aggregates.total(Metric.HARDWARE_FRAME_SUBMIT.name, TimeWindow.of(TimeRange.LAST_HOUR))
        .takeIf { it.count > 0 }?.percentile(0.5)

    private fun report(report: PlaybackReport) {
        val check = _state.value.running ?: return
        if (report.requestId != requestId) return
        change(check) { it.copy(furthestStage = maxOf(it.furthestStage, report.stage), ended = report.ended ?: it.ended, errorCode = report.errorCode ?: it.errorCode) }
        if (report.ended != null || report.suppressed != null) {
            _state.update { it.copy(running = null) }
            if (check.needsBackground && !app.paired) GlyphService.stop(app)
            save()
        }
    }

    private fun change(check: HardwareCheck, change: (CheckResult) -> CheckResult) = _state.update { state ->
        state.copy(results = state.results + (check to change(state.results[check] ?: return@update state)))
    }

    private fun load() = runCatching { GlyphJson.decodeFromString<List<CheckResult>>(file.readText()).associateBy { it.check } }.getOrDefault(emptyMap())

    private fun save() {
        val text = GlyphJson.encodeToString(_state.value.results.values.toList())
        app.scope.launch { runCatching { file.writeText(text) } }
    }

    private fun script(check: HardwareCheck): GlyphScript = when (check) {
        HardwareCheck.EVERY_LIGHT -> {
            val names = app.engine.device.channels.map { it.name }
            GlyphScript(name = check.title, durationMs = names.size * 300, tracks = names.mapIndexed { i, name -> Track(name, Effect.HOLD, startMs = i * 300, durationMs = 300) })
        }
        HardwareCheck.BRIGHTNESS -> {
            val levels = listOf(0.05, 0.2, 0.4, 0.7, 1.0)
            // Two keyframes per level, a hair apart, make a step instead of a slope.
            val steps = levels.flatMapIndexed { i, level -> listOf(Keyframe(i / 5.0 + if (i == 0) 0.0 else 0.002, level), Keyframe((i + 1) / 5.0, level)) }
            GlyphScript(name = check.title, durationMs = 6000, tracks = listOf(Track("ALL", Effect.KEYFRAMES, keyframes = steps)))
        }
        HardwareCheck.MOTION -> GlyphScript(name = check.title, durationMs = 2400, repeatCount = 3, tracks = listOf(Track("ARC", Effect.COMET, tailLength = 8.0, easing = Easing(EasingType.EASE_IN_OUT))))
        HardwareCheck.BACKGROUND -> GlyphScript(name = check.title, durationMs = 3000, repeatCount = 10, tracks = listOf(Track("ALL", Effect.BREATHE)))
    }
}
