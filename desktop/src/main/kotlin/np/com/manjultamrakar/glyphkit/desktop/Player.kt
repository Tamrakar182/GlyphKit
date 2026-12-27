package np.com.manjultamrakar.glyphkit.desktop

import np.com.manjultamrakar.glyphkit.engine.playback.Origin
import np.com.manjultamrakar.glyphkit.engine.playback.PlayRequest
import np.com.manjultamrakar.glyphkit.engine.playback.Priority
import np.com.manjultamrakar.glyphkit.engine.playback.Stage
import np.com.manjultamrakar.glyphkit.glyphscript.GlyphScript
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.TraceContext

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
