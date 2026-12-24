package com.glyphkit.desktop

import com.glyphkit.engine.playback.Origin
import com.glyphkit.engine.playback.PlayRequest
import com.glyphkit.engine.playback.Priority
import com.glyphkit.engine.playback.Stage
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.TraceContext

/** Plays one checked script on the phone and waits to hear how it went. */
class Player(private val phones: Phones) {
    val phoneConnected: Boolean get() = phones.connection != null

    suspend fun play(script: GlyphScript, origin: Origin, priority: Priority, trace: TraceContext): PlayResult {
        val request = PlayRequest(script = script, priority = priority, origin = origin, trace = trace)
        val error = phones.play(request)
        val report = if (error == null) phones.outcome(request.id) else null
        val problem = error ?: report?.errorCode
        val stage = report?.stage ?: if (error == null) Stage.DELIVERED else Stage.ACCEPTED
        return PlayResult(request.id, trace.traceId, request.patternId, stage, report?.ended, report?.suppressed, problem, problem?.hint)
    }

    suspend fun stop(): ErrorCode? = phones.stopAll()
}
