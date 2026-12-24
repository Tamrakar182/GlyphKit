package com.glyphkit.android

import android.content.ComponentName
import android.content.Context
import com.glyphkit.engine.playback.GlyphOutput
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.observability.Observability
import com.glyphkit.observability.api.ErrorCode
import com.glyphkit.observability.api.EventType
import com.glyphkit.observability.api.Metric
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphException
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The real lights, through Nothing's service.
 *
 * The SDK catches errors from that service and only writes them to the system log, and it ignores
 * calls made before it is registered. So a call that returns normally says little: whether light
 * appeared has to be asked of a person.
 */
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
            if (bound) runCatching { manager.unInit() }
            // The SDK doesn't pass on whether the service exists, so a phone without it shows up as silence.
            val asked = runCatching { manager.init(callback); bound = true }
            if (asked.isFailure || withTimeoutOrNull(CONNECT_MS) { arrival.await() } == null) return failed(ErrorCode.SDK_DISCONNECTED)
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
        // Not turnOff(): that runs on another thread and could arrive after the session has closed.
        runCatching { manager.setFrameColors(IntArray(device.channelCount)) }
        runCatching { manager.closeSession() }
    }

    private companion object {
        const val CONNECT_MS = 3_000L
    }
}
