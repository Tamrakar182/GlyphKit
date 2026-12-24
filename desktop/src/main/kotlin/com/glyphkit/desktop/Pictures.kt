package com.glyphkit.desktop

import com.glyphkit.glyphscript.CompiledPattern
import com.glyphkit.glyphscript.DeviceProfile
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Font
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.serialization.Serializable

@Serializable enum class PictureStyle { PHONE, GLYPHS_ONLY }

/** Draws patterns the way the phone app does, from the same evaluator and the same measurements. */
object Pictures {
    private val background = Color(0x0E0E10)
    private val text = Color(0xD0D0D4)
    private val faint = Color(0x8A8A90)

    /** The part of the back that holds the lights, with a margin. */
    private const val GLYPH_HEIGHT = 440f

    fun frame(pattern: CompiledPattern, atMs: Double, style: PictureStyle, parameters: Map<String, Double> = emptyMap()): ByteArray {
        val width = 480
        val image = canvas(width, height(pattern.device, style, width))
        image.draw { phone(it, pattern.device, pattern.sample(atMs, parameters), 0, 0, width, style) }
        return png(image)
    }

    /** Frames spread evenly over [spanMs], in reading order. */
    fun contactSheet(pattern: CompiledPattern, frames: Int, columns: Int, times: Boolean, style: PictureStyle, spanMs: Double, parameters: Map<String, Double> = emptyMap()): ByteArray {
        val cell = (1200 / columns).coerceIn(110, 300)
        val gap = 12
        val label = if (times) 22 else 0
        val high = height(pattern.device, style, cell)
        val rows = ceil(frames / columns.toDouble()).toInt()
        val image = canvas(columns * (cell + gap) + gap, rows * (high + label + gap) + gap)
        image.draw { g ->
            for (i in 0 until frames) {
                val x = gap + i % columns * (cell + gap)
                val y = gap + i / columns * (high + label + gap)
                val at = spanMs * i / frames
                phone(g, pattern.device, pattern.sample(at, parameters), x, y, cell, style)
                if (times) label(g, "${at.roundToInt()} ms", x + 4, y + high + 16, faint)
            }
        }
        return png(image)
    }

    /** One row per pattern: a strip of frames, then its heatmap. */
    fun comparison(patterns: List<CompiledPattern>, spanMs: (CompiledPattern) -> Double): ByteArray {
        val cell = 110
        val frames = 7
        val gap = 10
        val high = height(patterns.first().device, PictureStyle.GLYPHS_ONLY, cell)
        val row = high + 34
        val image = canvas(gap + frames * (cell + gap) + 300 + gap, patterns.size * row + gap)
        image.draw { g ->
            patterns.forEachIndexed { r, pattern ->
                val y = gap + r * row
                val span = spanMs(pattern)
                label(g, "${r + 1}. ${pattern.script.name}   ${span.roundToInt()} ms", gap, y + 14, text)
                for (i in 0 until frames) phone(g, pattern.device, pattern.sample(span * i / frames), gap + i * (cell + gap), y + 22, cell, PictureStyle.GLYPHS_ONLY)
                heat(g, pattern, span, gap + frames * (cell + gap), y + 22, 300, high)
            }
        }
        return png(image)
    }

    /** Light over time, one row per channel in the order effects travel. */
    fun heatmap(pattern: CompiledPattern, spanMs: Double): ByteArray {
        val left = 48
        val row = 14
        val order = pattern.device.groups.getValue("ALL")
        val image = canvas(left + 720 + 16, 16 + order.size * row + 30)
        image.draw { g ->
            order.forEachIndexed { i, channel -> label(g, pattern.device.channels[channel].name, 10, 16 + i * row + 11, faint, 11) }
            heat(g, pattern, spanMs, left, 16, 720, order.size * row)
            for (i in 0..4) label(g, "${(spanMs * i / 4).roundToInt()} ms", left + 720 * i / 4 - if (i == 4) 48 else 0, 16 + order.size * row + 20, faint, 11)
        }
        return png(image)
    }

    /** Average and highest brightness of each channel. */
    fun brightness(pattern: CompiledPattern, spanMs: Double): ByteArray {
        val order = pattern.device.groups.getValue("ALL")
        val samples = List(240) { pattern.sample(spanMs * it / 240) }
        val image = canvas(48 + order.size * 30 + 12, 300)
        image.draw { g ->
            label(g, "Filled: average brightness. Line: highest.", 48, 20, text)
            for (percent in 0..100 step 25) {
                val y = 260 - percent * 2
                g.color = Color(0x26262A); g.drawLine(48, y, image.width - 12, y)
                label(g, "$percent%", 8, y + 4, faint, 11)
            }
            order.forEachIndexed { i, channel ->
                val x = 52 + i * 30
                val average = samples.map { it[channel] }.average()
                val peak = samples.maxOf { it[channel] }
                g.color = Color(0x9DB2F5); g.fillRect(x, 260 - (average * 200).roundToInt(), 22, (average * 200).roundToInt())
                g.color = Color.WHITE; g.fillRect(x, 260 - (peak * 200).roundToInt(), 22, 2)
                label(g, pattern.device.channels[channel].name, x, 278, faint, 11)
            }
        }
        return png(image)
    }

    private fun heat(g: Graphics2D, pattern: CompiledPattern, spanMs: Double, x: Int, y: Int, width: Int, height: Int) {
        val order = pattern.device.groups.getValue("ALL")
        for (column in 0 until width) {
            val light = pattern.sample(spanMs * column / width)
            order.forEachIndexed { i, channel ->
                val level = (24 + light[channel] * 231).roundToInt().coerceIn(0, 255)
                g.color = Color(level, level, level)
                val top = y + height * i / order.size
                g.fillRect(x + column, top, 1, y + height * (i + 1) / order.size - top)
            }
        }
    }

    private fun height(device: DeviceProfile, style: PictureStyle, width: Int) = ((if (style == PictureStyle.PHONE) device.height else GLYPH_HEIGHT) * width / device.width).roundToInt()

    private fun phone(target: Graphics2D, device: DeviceProfile, light: FloatArray, x: Int, y: Int, width: Int, style: PictureStyle) {
        val g = target.create(x, y, width, height(device, style, width)) as Graphics2D
        val scale = width / device.width.toDouble()
        g.scale(scale, scale)
        g.color = Color(0x1B1B1D)
        g.fill(if (style == PictureStyle.PHONE) RoundRectangle2D.Float(0f, 0f, device.width, device.height, 128f, 128f) else RoundRectangle2D.Float(0f, 0f, device.width, GLYPH_HEIGHT, 40f, 40f))
        for (channel in device.channels) {
            val path = Path2D.Float().apply { channel.path.forEachIndexed { i, point -> if (i == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) } }
            val cap = if (channel.zone == "ARC") BasicStroke.CAP_BUTT else BasicStroke.CAP_ROUND
            val level = light[channel.index].coerceIn(0f, 1f)
            if (level > 0.01f) {
                g.color = Color(1f, 1f, 1f, level * 0.18f)
                g.stroke = BasicStroke(device.strokeWidth * 2.6f, cap, BasicStroke.JOIN_ROUND)
                g.draw(path)
            }
            val shade = (58 + (255 - 58) * level).roundToInt()
            g.color = Color(shade, shade, minOf(255, shade + ((1 - level) * 4).roundToInt()))
            g.stroke = BasicStroke(device.strokeWidth, cap, BasicStroke.JOIN_ROUND)
            g.draw(path)
        }
        g.dispose()
    }

    private fun label(g: Graphics2D, value: String, x: Int, y: Int, color: Color, size: Int = 13) {
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, size)
        g.color = color
        g.drawString(value, x, y)
    }

    private fun canvas(width: Int, height: Int) = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)

    private fun BufferedImage.draw(block: (Graphics2D) -> Unit) {
        val g = createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        // Without this, short strokes snap to whole pixels and the arc looks ragged.
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
        g.color = background
        g.fillRect(0, 0, width, height)
        block(g)
        g.dispose()
    }

    private fun png(image: BufferedImage) = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
}
