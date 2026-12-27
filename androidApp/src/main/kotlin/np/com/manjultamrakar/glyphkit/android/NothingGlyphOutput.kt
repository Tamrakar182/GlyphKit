package np.com.manjultamrakar.glyphkit.android

import android.content.ComponentName
import android.content.Context
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphException
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import np.com.manjultamrakar.glyphkit.engine.playback.GlyphOutput
import np.com.manjultamrakar.glyphkit.glyphscript.DeviceProfile
import np.com.manjultamrakar.glyphkit.observability.Observability
import np.com.manjultamrakar.glyphkit.observability.api.ErrorCode
import np.com.manjultamrakar.glyphkit.observability.api.EventType
import np.com.manjultamrakar.glyphkit.observability.api.Metric
import kotlin.time.Duration.Companion.milliseconds

class NothingGlyphOutput(private val context: Context, private val device: DeviceProfile, private val observability: Observability) : GlyphOutput {
    override val name = "nothing-sdk"
    private val manager = GlyphManager.getInstance(context.applicationContext)
    private val log = observability.logger("glyph-hardware")
    @Volatile private var connected = false
    private var registered = false
    private var bound = false
    private var waiting: CompletableDeferred<Unit>? = null

    private val callback = object : GlyphManager.Callback {
        override fun onServiceConnected(name: ComponentName?) {
            connected = true
            waiting?.complete(Unit)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            connected = false
            registered = false
            log.warn("SDK_DISCONNECTED", "The Glyph service went away", errorCode = ErrorCode.SDK_DISCONNECTED)
        }
    }

    override suspend fun open(): ErrorCode? = withContext(Dispatchers.Main) {
        connect() ?: try {
            manager.openSession()
            null
        } catch (error: GlyphException) {
            log.error("SDK_SESSION_FAILED", "openSession was refused", ErrorCode.SDK_SESSION_FAILED, error)
            ErrorCode.SDK_SESSION_FAILED
        }
    }

    private suspend fun connect(): ErrorCode? {
        val before = System.nanoTime()
        if (!connected) {
            val arrival = CompletableDeferred<Unit>().also { waiting = it }
            if (bound) {
                val _ = runCatching { manager.unInit() }
            }
            val asked = runCatching { manager.init(callback); bound = true }
            if (asked.isFailure || withTimeoutOrNull(CONNECT_MS.milliseconds) { arrival.await() } == null) return failed(ErrorCode.SDK_DISCONNECTED)
        }
        if (!registered) {
            registered = runCatching { manager.register(if (device == DeviceProfile.PHONE_2A_PLUS) Glyph.DEVICE_23113 else Glyph.DEVICE_23111) }.getOrDefault(false)
            if (!registered) return failed(ErrorCode.SDK_REGISTRATION_REFUSED)
            observability.metrics.record(Metric.HARDWARE_SDK_INIT, (System.nanoTime() - before) / 1e6)
            observability.analytics.track(EventType.GLYPH_SDK_INITIALIZED, properties = mapOf("model" to device.id))
        }
        return null
    }

    private fun failed(error: ErrorCode): ErrorCode {
        observability.analytics.track(EventType.GLYPH_SDK_FAILED, errorCode = error)
        return error
    }

    override fun submit(levels: IntArray): ErrorCode? {
        if (!connected || !registered) return ErrorCode.SDK_DISCONNECTED
        return try {
            manager.setFrameColors(levels)
            null
        } catch (_: GlyphException) {
            ErrorCode.SDK_FRAME_REJECTED
        }
    }

    override fun close() {
        val _ = runCatching { manager.setFrameColors(IntArray(device.channelCount)) }
        val _ = runCatching { manager.closeSession() }
    }

    private companion object {
        const val CONNECT_MS = 3_000L
    }
}
