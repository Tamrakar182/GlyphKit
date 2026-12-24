package com.glyphkit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.GlyphScripts

/** The back of the phone. [frame] is read while drawing, so a new frame redraws without recomposing. */
@Composable
fun PhonePreview(device: DeviceProfile, frame: () -> FloatArray, modifier: Modifier = Modifier, lightsOnly: Boolean = false) {
    // The lights sit in the upper part of the back. Small previews show only that.
    val height = if (lightsOnly) 440f else device.height
    val paths = remember(device) {
        device.channels.map { channel ->
            Path().apply { channel.path.forEachIndexed { i, point -> if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) } }
        }
    }
    Canvas(modifier.aspectRatio(device.width / height)) {
        scale(size.width / device.width, Offset.Zero) {
            drawRoundRect(Color(0xFF1B1B1D), size = Size(device.width, height), cornerRadius = CornerRadius(if (lightsOnly) 40f else 64f))
            if (!lightsOnly) drawRoundRect(Color(0xFF38383C), size = Size(device.width, device.height), cornerRadius = CornerRadius(64f), style = Stroke(3f))
            val light = frame()
            for ((i, path) in paths.withIndex()) {
                val level = light.getOrElse(i) { 0f }
                // Neighbouring arc segments touch, so only the outer light zones get round ends.
                val cap = if (device.channels[i].zone == "ARC") StrokeCap.Butt else StrokeCap.Round
                if (level > 0.01f) drawPath(path, Color.White.copy(alpha = level * 0.18f), style = Stroke(device.strokeWidth * 2.6f, cap = cap, join = StrokeJoin.Round))
                drawPath(path, lerp(Color(0xFF3A3A3E), Color.White, level), style = Stroke(device.strokeWidth, cap = cap, join = StrokeJoin.Round))
            }
        }
    }
}

/** Plays [script] on the screen only. Shows dark lights when it can't be compiled. */
@Composable
fun PatternPreview(script: GlyphScript, device: DeviceProfile, modifier: Modifier = Modifier, lightsOnly: Boolean = true) {
    val pattern = remember(script, device) { GlyphScripts.compile(script.copy(repeatCount = 0), device).pattern }
    val time = remember(script) { mutableLongStateOf(0) }
    LaunchedEffect(pattern) {
        if (pattern == null) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) withFrameMillis { time.longValue = it - start }
    }
    val dark = remember(device) { FloatArray(device.channelCount) }
    PhonePreview(device, { pattern?.sample(time.longValue.toDouble()) ?: dark }, modifier, lightsOnly)
}
