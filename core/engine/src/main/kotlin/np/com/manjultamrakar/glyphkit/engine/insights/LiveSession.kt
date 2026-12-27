package np.com.manjultamrakar.glyphkit.engine.insights

import kotlinx.serialization.Serializable
import np.com.manjultamrakar.glyphkit.observability.api.Timestamp

@Serializable enum class SessionState { WORKING, WAITING, IDLE }

@Serializable
data class LiveSession(
    val sessionId: String,
    val source: String,
    val project: String? = null,
    val state: SessionState = SessionState.IDLE,
    val startedAt: Timestamp,
    val since: Timestamp,
    val lastEventAt: Timestamp,
    val subagents: Int = 0,
    val turns: Int = 0,
)
