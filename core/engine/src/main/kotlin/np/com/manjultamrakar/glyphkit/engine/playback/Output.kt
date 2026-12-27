package np.com.manjultamrakar.glyphkit.engine.playback

import java.util.concurrent.CopyOnWriteArrayList
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode

interface GlyphOutput {
    val name: String

    suspend fun open(): ErrorCode?

    fun submit(levels: IntArray): ErrorCode?

    fun close()
}

class SimulatedGlyph(private val keepFrames: Int = 10_000) : GlyphOutput {
    override val name = "simulator"
    val frames = CopyOnWriteArrayList<IntArray>()
    @Volatile var isOpen = false; private set
    @Volatile var opens = 0; private set
    @Volatile var failOpens = 0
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
