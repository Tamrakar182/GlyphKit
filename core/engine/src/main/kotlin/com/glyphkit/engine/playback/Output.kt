package com.glyphkit.engine.playback

import com.glyphkit.observability.api.ErrorCode
import java.util.concurrent.CopyOnWriteArrayList

/** Where frames go: a phone's lights or the simulator. Calls come from one coroutine at a time. */
interface GlyphOutput {
    /** Short name for traces, such as `nothing-sdk` or `simulator`. */
    val name: String

    /** Takes the lights. Returns what went wrong, or null. Safe to call when already open. */
    suspend fun open(): ErrorCode?

    /**
     * Hands one level per channel to the hardware. Null means the call returned without an error,
     * which is not proof that anything lit up.
     */
    fun submit(levels: IntArray): ErrorCode?

    /** Turns the lights off and lets go of them. */
    fun close()
}

/** Lights that only exist in memory. It can be told to fail the way real hardware does. */
class SimulatedGlyph(private val keepFrames: Int = 10_000) : GlyphOutput {
    override val name = "simulator"
    val frames = CopyOnWriteArrayList<IntArray>()
    @Volatile var isOpen = false; private set
    @Volatile var opens = 0; private set
    /** How many of the next [open] calls fail. */
    @Volatile var failOpens = 0
    /** How many of the next [submit] calls fail. */
    @Volatile var failSubmits = 0

    override suspend fun open(): ErrorCode? {
        if (failOpens > 0) { failOpens--; return ErrorCode.SDK_SESSION_FAILED }
        if (!isOpen) opens++
        isOpen = true
        return null
    }

    override fun submit(levels: IntArray): ErrorCode? {
        if (!isOpen) return ErrorCode.SDK_DISCONNECTED
        if (failSubmits > 0) { failSubmits--; return ErrorCode.SDK_FRAME_REJECTED }
        if (frames.size < keepFrames) frames += levels.copyOf()
        return null
    }

    override fun close() { isOpen = false }
}
