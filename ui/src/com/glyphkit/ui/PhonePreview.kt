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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import com.glyphkit.glyphscript.DeviceProfile
import com.glyphkit.glyphscript.GlyphScript
import com.glyphkit.glyphscript.GlyphScripts

private val body = Color(0xFF303032)
private val inset = Color(0xFF232325)
private val outline = Color(0xFF4A4A4D)
private val unlit = Color(0xFF4C4C4F)

private const val BACK_WIDTH = 462f

/** The relief below the camera, in units where the back is [BACK_WIDTH] wide. */
private val relief = Path().apply {
    moveTo(36f, 414f); lineTo(170f, 414f); lineTo(170f, 420f); quadraticTo(170f, 426f, 176f, 426f)
    lineTo(296f, 426f)
    arcTo(Rect(158.5f, 426f, 433.5f, 701f), -90f, 180f, false)
    lineTo(182f, 701f); lineTo(157f, 726f); lineTo(157f, 760f); quadraticTo(157f, 785f, 182f, 785f)
    lineTo(338f, 785f); quadraticTo(373f, 785f, 373f, 820f); lineTo(373f, 839f)
    lineTo(308f, 839f); quadraticTo(302f, 830f, 296f, 839f); lineTo(296f, 850f)
    lineTo(157f, 850f); lineTo(157f, 958f); lineTo(80f, 958f); quadraticTo(24f, 958f, 24f, 902f)
    lineTo(24f, 634f); lineTo(56f, 634f); lineTo(102f, 589f); quadraticTo(126f, 566f, 160f, 566f); lineTo(174f, 561f)
    cubicTo(98f, 561f, 36f, 495f, 36f, 414f); close()
}

/** Thin lines on the relief. */
private val seams = Path().apply {
    moveTo(103f, 426f); cubicTo(103f, 463f, 135f, 493f, 174f, 493f); lineTo(300f, 493f)
    arcTo(Rect(230f, 493f, 370f, 633f), -90f, 180f, false)
    lineTo(160f, 633f); lineTo(94f, 697f); quadraticTo(90f, 701f, 90f, 708f); lineTo(90f, 893f)
    moveTo(158f, 563.5f); lineTo(300f, 563.5f)
    moveTo(24f, 702f); lineTo(33f, 702f); moveTo(24f, 772f); lineTo(33f, 772f)
}

/** Filled on a whole back, only lines when the lights stand alone. */
private fun DrawScope.camera(lines: Boolean) {
    fun colour(filled: Color) = if (lines) outline else filled
    val style = if (lines) Stroke(3f) else Fill
    drawCircle(colour(inset), 187f, Offset(257f, 236f), style = style)
    drawRoundRect(colour(body), Offset(123f, 161f), Size(267f, 151f), CornerRadius(75.5f), style = style)
    for (x in listOf(198f, 315f)) drawCircle(colour(inset), 40f, Offset(x, 236.5f), style = style)
    drawCircle(colour(body), 12f, Offset(378f, 151f), style = style)
}

/** The back of the phone. [frame] is read while drawing, so a new frame redraws without recomposing. */
@Composable
fun PhonePreview(device: DeviceProfile, frame: () -> FloatArray, modifier: Modifier = Modifier, lightsOnly: Boolean = false) {
    // The lights sit in the upper part of the back. Small previews show only that.
    val height = if (lightsOnly) 460f else device.height
    val paths = remember(device) {
        device.channels.map { channel ->
            Path().apply { channel.path.forEachIndexed { i, point -> if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) } }
        }
    }
    // The arc is many short lights. Its two ends are round, and drawn first so their neighbours cover the inner half.
    val order = remember(device) {
        val arc = device.channels.indices.filter { device.channels[it].zone == "ARC" }
        val ends = listOfNotNull(arc.firstOrNull(), arc.lastOrNull())
        (ends + device.channels.indices.filter { it !in ends }).map { it to (it in ends || it !in arc) }
    }
    Canvas(modifier.aspectRatio(device.width / height)) {
        scale(size.width / device.width, Offset.Zero) {
            if (!lightsOnly) {
                drawRoundRect(body, size = Size(device.width, device.height), cornerRadius = CornerRadius(90f))
                scale(device.width / BACK_WIDTH, Offset.Zero) { drawPath(relief, inset); drawPath(seams, body, style = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round)) }
            }
            camera(lines = lightsOnly)
            val light = frame()
            for ((i, round) in order) {
                val level = light.getOrElse(i) { 0f }.coerceIn(0f, 1f)
                drawPath(paths[i], lerp(unlit, Color.White, level), style = Stroke(device.strokeWidth, cap = if (round) StrokeCap.Round else StrokeCap.Butt, join = StrokeJoin.Round))
            }
        }
    }
}

/** Plays [script] on the screen only. Shows dark lights when it can't be compiled or isn't [playing]. */
@Composable
fun PatternPreview(script: GlyphScript, device: DeviceProfile, modifier: Modifier = Modifier, lightsOnly: Boolean = true, playing: Boolean = true) {
    val pattern = remember(script, device) { GlyphScripts.compile(script.copy(repeatCount = 0), device).pattern }
    val time = remember(script) { mutableLongStateOf(0) }
    LaunchedEffect(pattern, playing) {
        if (pattern == null || !playing) return@LaunchedEffect
        val start = withFrameMillis { it }
        while (true) withFrameMillis { time.longValue = it - start }
    }
    val dark = remember(device) { FloatArray(device.channelCount) }
    PhonePreview(device, { if (playing) pattern?.sample(time.longValue.toDouble()) ?: dark else dark }, modifier, lightsOnly)
}
