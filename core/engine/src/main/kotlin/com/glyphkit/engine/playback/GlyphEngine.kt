package com.glyphkit.engine.playback

import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.glyphscript.GlyphScripts
import com.glyphkit.glyphscript.RuntimeInput
import com.glyphkit.observability.Observability
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventContext
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Metric
import com.glyphkit.observability.api.SpanStatus
import java.time.ZonedDateTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Checks requests, decides what plays, and sends frames to [output]. Safe to call from any thread.
 * [onReport] is called from inside the engine and must return quickly.
 */
class GlyphEngine(
    private val observability: Observability,
    private val output: GlyphOutput,
    val device: DeviceProfile,
    private val scope: CoroutineScope,
    initialSettings: PlaybackSettings = PlaybackSettings(),
    private val nanos: () -> Long = System::nanoTime,
    private val clock: () -> ZonedDateTime = ZonedDateTime::now,
    private val onReport: (PlaybackReport) -> Unit = {},
) {
    private val log = observability.logger("playback")
    private val metrics = observability.metrics
    private val lock = Any()
    private val scheduler = Scheduler()
    private val recent = ArrayDeque<SchedulerDecision>()
    private val sharedInputs = HashMap<RuntimeInput, Double>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val started = AtomicBoolean()
    private var order = 0L
    private var sessionOpen = false
    private val frameNanos = 1_000_000_000L / device.maxUpdatesPerSecond

    @Volatile var settings: PlaybackSettings = initialSettings; private set

    private val _frame = MutableStateFlow(FloatArray(device.channelCount))
    /** Brightness per channel as last handed over, from 0 to 1, for drawing a live preview. */
    val frame: StateFlow<FloatArray> = _frame.asStateFlow()

    private val _hardware = MutableStateFlow(HardwareState(output.name, device.id))
    val hardware: StateFlow<HardwareState> = _hardware.asStateFlow()

    /** Starts playing. Cancel the returned job to turn the lights off and stop for good. */
    fun start(): Job {
        check(started.compareAndSet(false, true)) { "The engine is already running" }
        return scope.launch {
            try {
                while (true) {
                    val next = synchronized(lock) { drop(scheduler.advance(nanos())); scheduler.current }
                    if (next == null) { closeSession(); wake.receive() } else guard(next)
                }
            } finally {
                closeSession()
            }
        }
    }

    fun submit(request: PlayRequest): Submission {
        val span = observability.tracer.start("Animation scheduled", request.trace, mapOf("patternId" to request.patternId, "priority" to request.priority, "origin" to request.origin))
        val now = settings
        val blocked = when {
            !now.enabled -> SuppressionReason.SWITCHED_OFF
            request.origin != Origin.USER && now.quietHours.covers(clock().toLocalTime()) -> SuppressionReason.QUIET_HOURS
            else -> null
        }
        if (blocked != null) {
            suppressed(request, blocked)
            span.attribute("reason", blocked).end(SpanStatus.SUPPRESSED)
            return Submission(request.id, false, suppressed = blocked)
        }
        // Always checked here too, whatever the sender claims to have checked.
        val compiled = GlyphScripts.compile(request.script, device, now.safety)
        val pattern = compiled.pattern
        if (pattern == null) {
            val problem = compiled.errors.firstOrNull()?.let { "${it.path}: ${it.message}" }
            val code = if (compiled.analysis == null) ErrorCode.PATTERN_INVALID else ErrorCode.PATTERN_UNSAFE
            observability.analytics.track(EventType.PATTERN_VALIDATION_FAILED, context(request), errorCode = code, properties = mapOf("patternId" to request.patternId, "problem" to problem))
            suppressed(request, SuppressionReason.INVALID_PATTERN, code)
            span.end(SpanStatus.ERROR, code, problem)
            return Submission(request.id, false, suppressed = SuppressionReason.INVALID_PATTERN, errorCode = code, message = problem)
        }
        val position = synchronized(lock) {
            val interrupted = scheduler.current
            val playback = Playback(request, pattern, order++, nanos())
            val result = scheduler.submit(playback)
            if (interrupted != null && scheduler.current === playback && interrupted.request.key.let { it == null || it != request.key }) {
                metrics.count(Metric.ANIMATION_PREEMPTED)
                observability.analytics.track(EventType.PATTERN_PREEMPTED, context(interrupted.request), properties = mapOf("patternId" to interrupted.request.patternId, "byPatternId" to request.patternId))
            }
            if (result.dropped.none { it.playback === playback }) {
                note(request, if (result.position == 0) SchedulerAction.STARTED else SchedulerAction.QUEUED)
            }
            result.ended.forEach { end(it.playback, it.reason) }
            drop(result.dropped)
            if (result.dropped.any { it.playback === playback }) -1 else result.position
        }
        wake.trySend(Unit)
        if (position < 0) {
            span.attribute("reason", SuppressionReason.QUEUE_FULL).end(SpanStatus.SUPPRESSED)
            return Submission(request.id, false, suppressed = SuppressionReason.QUEUE_FULL)
        }
        onReport(PlaybackReport(request.id, request.patternId, Stage.SCHEDULED))
        span.attribute("position", position).end()
        return Submission(request.id, true, position)
    }

    /** Ends what [key] stands for, because it is over. */
    fun finish(key: String): Boolean = remove(EndReason.NO_LONGER_NEEDED) { it.request.key == key }

    fun cancel(requestId: String): Boolean = remove(EndReason.STOPPED) { it.request.id == requestId }

    /** The immediate stop: ends what is playing and empties the queue. The lights are off within a frame. */
    fun stopAll(): Boolean = remove(EndReason.STOPPED) { true }

    private fun remove(reason: EndReason, matches: (Playback) -> Boolean): Boolean {
        val any = synchronized(lock) {
            val ended = scheduler.remove(reason, matches)
            ended.forEach { end(it.playback, reason) }
            drop(scheduler.advance(nanos()))
            ended.isNotEmpty()
        }
        wake.trySend(Unit)
        return any
    }

    /** Changes the values patterns react to: those of one [key], or shared ones when it is null. */
    fun update(key: String?, inputs: Map<RuntimeInput, Double>) = synchronized(lock) {
        if (key == null) sharedInputs += inputs
        else scheduler.all().filter { it.request.key == key }.forEach { it.inputs += inputs }
    }

    /** Applies at once. What is playing under older, looser limits is stopped. */
    fun update(change: (PlaybackSettings) -> PlaybackSettings) {
        val before = settings
        val after = change(before)
        settings = after
        val quiet = after.quietHours.covers(clock().toLocalTime())
        if (!after.enabled || after.safety != before.safety) stopAll()
        else if (quiet) remove(EndReason.STOPPED) { it.request.origin != Origin.USER }
    }

    fun state(): SchedulerState = synchronized(lock) {
        val current = scheduler.current
        SchedulerState(
            playing = current?.let(::describe),
            queue = scheduler.queue.map(::describe),
            channelOwners = current?.touched.orEmpty().sorted().associate { device.channels[it].name to current!!.request.id },
            quietNow = settings.quietHours.covers(clock().toLocalTime()),
            recent = recent.toList(),
        )
    }

    private fun describe(playback: Playback) = playback.request.run {
        ScheduledItem(id, patternId, key, priority, origin, playback.repeats, playback.playedMs.toLong(), trace?.traceId)
    }

    private fun isCurrent(playback: Playback) = synchronized(lock) { scheduler.current === playback }

    /** One broken playback must not take the engine down. */
    private suspend fun guard(playback: Playback) {
        try {
            play(playback)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            observability.crashes.reportNonFatal(error, "playback", context(playback.request))
            finish(playback, EndReason.HARDWARE_FAILED, ErrorCode.INTERNAL)
        }
    }

    private suspend fun play(playback: Playback) {
        val request = playback.request
        if (playback.span == null) {
            playback.span = observability.tracer.start("Animation played", request.trace, mapOf("patternId" to request.patternId, "output" to output.name))
            metrics.count(Metric.ANIMATION_STARTED)
            observability.analytics.track(EventType.PATTERN_PLAYBACK_STARTED, context(request), properties = mapOf("patternId" to request.patternId, "output" to output.name))
        } else {
            synchronized(lock) { note(request, SchedulerAction.RESUMED) }
        }
        if (!openSession(playback)) return
        metrics.gauge(Metric.ANIMATION_ACTIVE, 1.0)

        val total = playback.pattern.totalMs
        val limitMs = settings.safety.maxContinuousMinutes * 60_000.0
        var last = nanos()
        var deadline = last
        var shown: IntArray? = null
        var failures = 0
        while (isCurrent(playback)) {
            val now = nanos()
            val stepMs = (now - last) / 1e6
            last = now
            playback.playedMs += stepMs
            shown?.let { account(playback, it, stepMs) }
            if (total != null && playback.playedMs >= total) return finish(playback, EndReason.PLAYED_TO_END)
            if (playback.playedMs >= limitMs) return finish(playback, EndReason.TIME_LIMIT)
            if (request.origin != Origin.USER && settings.quietHours.enabled && settings.quietHours.covers(clock().toLocalTime())) return finish(playback, EndReason.STOPPED)

            // Timing every frame would cost more than it tells.
            val measured = playback.frames % MEASURE_EVERY == 0L
            val before = if (measured) System.nanoTime() else 0
            val light = playback.run.frame(playback.playedMs, parameters(playback, stepMs))
            if (measured) metrics.record(Metric.ANIMATION_EVALUATION, (System.nanoTime() - before) / 1e3)
            playback.frames++
            playback.brightnessSum += light.average()

            val levels = IntArray(light.size) { (light[it] * device.fullLevel).roundToInt() }
            if (!levels.contentEquals(shown)) {
                val error = send(playback, levels, measured)
                if (error == null) {
                    failures = 0
                    shown = levels
                    _frame.value = light
                } else if (++failures >= FAILURES_BEFORE_REOPEN) {
                    failures = 0
                    shown = null
                    closeSession(error)
                    if (!openSession(playback)) return
                    last = nanos()
                    deadline = last
                }
            }
            deadline += frameNanos
            val left = deadline - nanos()
            if (left <= 0) {
                val missed = -left / frameNanos
                playback.skipped += missed
                deadline += missed * frameNanos
            }
            // Always gives way, so a slow phone can still be stopped.
            delay(maxOf(left, 1_000_000).nanoseconds)
        }
    }

    private fun send(playback: Playback, levels: IntArray, measured: Boolean): ErrorCode? {
        val first = playback.submitted == 0L
        val span = if (first) observability.tracer.start("First frame submitted", playback.span?.context) else null
        val before = System.nanoTime()
        val error = output.submit(levels)
        if (measured || first) metrics.record(Metric.HARDWARE_FRAME_SUBMIT, (System.nanoTime() - before) / 1e6)
        if (error == null) {
            playback.submitted++
            span?.end()
            _hardware.value = _hardware.value.copy(lastLevels = levels.toList(), lastSubmitAt = clock().toInstant())
            if (first) onReport(PlaybackReport(playback.request.id, playback.request.patternId, Stage.FRAME_SUBMITTED))
        } else {
            span?.end(SpanStatus.ERROR, error)
            metrics.count(Metric.HARDWARE_SUBMIT_FAILURES)
            failed(error, frames = 1)
        }
        return error
    }

    private fun account(playback: Playback, shown: IntArray, stepMs: Double) {
        var lit = false
        for (i in shown.indices) if (shown[i] > 0) { playback.litMs[i] += stepMs; lit = true }
        if (lit) playback.activeMs += stepMs
    }

    /** Tries a few times, then gives up on this playback. Returns false when it should not go on. */
    private suspend fun openSession(playback: Playback): Boolean {
        if (sessionOpen) return true
        var wait = FIRST_RETRY
        for (attempt in 1..OPEN_ATTEMPTS) {
            if (!isCurrent(playback)) return false
            val context = context(playback.request)
            if (attempt > 1) {
                _hardware.value = _hardware.value.copy(reopenAttempts = _hardware.value.reopenAttempts + 1)
                observability.analytics.track(EventType.GLYPH_RECONNECTION_ATTEMPTED, context, properties = mapOf("attempt" to attempt))
            }
            val span = observability.tracer.start("Glyph session opened", playback.span?.context, mapOf("attempt" to attempt))
            val before = nanos()
            val error = output.open()
            if (error == null) {
                val took = (nanos() - before) / 1e6
                metrics.record(Metric.HARDWARE_SESSION_OPEN, took)
                observability.analytics.track(EventType.GLYPH_SESSION_OPENED, context, durationMs = took.toLong())
                span.end()
                sessionOpen = true
                _hardware.value = _hardware.value.copy(sessionOpen = true)
                return true
            }
            span.end(SpanStatus.ERROR, error)
            failed(error)
            log.warn("GLYPH_SESSION_FAILED", "Couldn't take the lights", context, mapOf("attempt" to attempt), error)
            observability.analytics.track(EventType.GLYPH_SESSION_FAILED, context, errorCode = error)
            if (attempt == OPEN_ATTEMPTS) {
                finish(playback, EndReason.HARDWARE_FAILED, error)
                return false
            }
            // A stop during the wait must be noticed at once.
            withTimeoutOrNull(wait.milliseconds) { while (isCurrent(playback)) wake.receive() }
            wait *= 2
        }
        return false
    }

    private fun closeSession(because: ErrorCode? = null) {
        if (!sessionOpen) return
        sessionOpen = false
        runCatching { output.close() }
        _frame.value = FloatArray(device.channelCount)
        _hardware.value = _hardware.value.copy(sessionOpen = false, lastLevels = List(device.channelCount) { 0 })
        metrics.gauge(Metric.ANIMATION_ACTIVE, 0.0)
        if (because != null) metrics.count(Metric.HARDWARE_DISCONNECTS)
        observability.analytics.track(EventType.GLYPH_SESSION_CLOSED, errorCode = because)
    }

    private fun failed(error: ErrorCode, frames: Int = 0) {
        val state = _hardware.value
        _hardware.value = state.copy(lastError = error, lastErrorAt = clock().toInstant(), failedFrames = state.failedFrames + frames)
        // The first failure of a run is news; the total is in the metrics.
        if (frames > 0 && state.lastError != error) observability.analytics.track(EventType.GLYPH_FRAME_SUBMISSION_FAILED, errorCode = error, properties = mapOf("failedFrames" to state.failedFrames + frames))
    }

    /** Values glide to their new setting, so a jump in progress doesn't look like a glitch. */
    private fun parameters(playback: Playback, stepMs: Double): Map<String, Double> {
        val specs = playback.pattern.script.parameters
        if (specs.isEmpty()) return emptyMap()
        val share = 1 - exp(-stepMs / GLIDE_MS)
        synchronized(lock) {
            for ((name, spec) in specs) {
                val target = spec.source?.let { playback.inputs[it] ?: sharedInputs[it] } ?: playback.request.parameters[name] ?: spec.default
                val from = playback.smoothed[name] ?: target
                playback.smoothed[name] = from + (target - from) * share
            }
        }
        return playback.smoothed
    }

    private fun finish(playback: Playback, reason: EndReason, error: ErrorCode? = null) = synchronized(lock) {
        if (scheduler.current !== playback) return@synchronized
        end(playback, reason, error)
        drop(scheduler.finish(playback, nanos()))
    }

    private fun drop(dropped: List<Scheduler.Dropped>) = dropped.forEach {
        if (it.playback.span != null) end(it.playback, EndReason.PREEMPTED) else {
            suppressed(it.playback.request, it.reason)
            observability.tracer.start("Animation dropped", it.playback.request.trace, mapOf("reason" to it.reason)).end(SpanStatus.SUPPRESSED)
        }
    }

    private fun end(playback: Playback, reason: EndReason, error: ErrorCode? = null) {
        val request = playback.request
        note(request, SchedulerAction.ENDED, reason.name)
        metrics.count(Metric.ANIMATION_FRAMES, playback.frames)
        metrics.count(Metric.ANIMATION_SKIPPED_FRAMES, playback.skipped)
        metrics.count(Metric.HARDWARE_ACTIVE, playback.activeMs.toLong())
        if (reason.completed) metrics.count(Metric.ANIMATION_COMPLETED)
        observability.analytics.track(
            if (reason.completed) EventType.PATTERN_PLAYBACK_COMPLETED else EventType.PATTERN_PLAYBACK_CANCELLED,
            context(request), durationMs = playback.playedMs.toLong(), errorCode = error,
            properties = mapOf(
                "patternId" to request.patternId, "output" to output.name, "activeMs" to playback.activeMs.toLong(), "reason" to reason,
                "averageBrightness" to if (playback.frames == 0L) 0.0 else (playback.brightnessSum / playback.frames * 1000).roundToInt() / 1000.0,
                "frames" to playback.frames, "skippedFrames" to playback.skipped,
                "channelUse" to playback.litMs.joinToString(",") { it.toLong().toString() },
            ),
        )
        playback.span?.attribute("reason", reason)?.attribute("frames", playback.frames)?.attribute("skippedFrames", playback.skipped)?.end(
            when { error != null -> SpanStatus.ERROR; reason.completed -> SpanStatus.OK; else -> SpanStatus.CANCELLED }, error,
        )
        val stage = when {
            playback.submitted == 0L -> Stage.SCHEDULED
            reason.completed && error == null -> Stage.SDK_SUCCEEDED
            else -> Stage.FRAME_SUBMITTED
        }
        onReport(PlaybackReport(request.id, request.patternId, stage, ended = reason, errorCode = error))
    }

    private fun suppressed(request: PlayRequest, reason: SuppressionReason, error: ErrorCode? = null) {
        synchronized(lock) { note(request, SchedulerAction.SUPPRESSED, reason.name) }
        metrics.count(Metric.ANIMATION_SUPPRESSED, label = reason.name)
        observability.analytics.track(EventType.PATTERN_SUPPRESSED, context(request), errorCode = error, properties = mapOf("patternId" to request.patternId, "reason" to reason))
        onReport(PlaybackReport(request.id, request.patternId, Stage.DELIVERED, suppressed = reason, errorCode = error))
    }

    private fun note(request: PlayRequest, action: SchedulerAction, reason: String? = null) {
        recent.addFirst(SchedulerDecision(clock().toInstant(), request.id, request.patternId, action, reason, request.trace?.traceId))
        if (recent.size > 100) recent.removeLast()
    }

    private fun context(request: PlayRequest) = EventContext(trace = request.trace, device = device.id)

    private companion object {
        const val MEASURE_EVERY = 30L
        const val FAILURES_BEFORE_REOPEN = 5
        const val OPEN_ATTEMPTS = 4
        const val FIRST_RETRY = 200L
        const val GLIDE_MS = 250.0
    }
}
