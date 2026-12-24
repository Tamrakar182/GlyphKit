package com.glyphkit.engine.insights

import com.glyphkit.observability.api.Timestamp
import kotlinx.serialization.Serializable

@Serializable enum class SessionState { WORKING, WAITING, IDLE }

/** One open conversation with an agent, as its events describe it. */
@Serializable
data class LiveSession(
    val sessionId: String,
    val source: String,
    val project: String? = null,
    val state: SessionState = SessionState.IDLE,
    val startedAt: Timestamp,
    /** When it entered [state]. */
    val since: Timestamp,
    val lastEventAt: Timestamp,
    val subagents: Int = 0,
    val turns: Int = 0,
)
