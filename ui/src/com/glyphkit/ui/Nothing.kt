package com.glyphkit.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Greys, white and one red, as in Nothing's own apps. */
object Ink {
    val ground = Color.Black
    val card = Color(0xFF1B1B1B)
    val raised = Color(0xFF474747)
    val quiet = Color(0xFFA3A3A3)
    val bright = Color(0xFFF2F2F2)
    val red = Color(0xFFD71921)
    /** The same red, light enough to read as text on a card. */
    val redText = Color(0xFFFF7A7A)
}

private val colours = darkColorScheme(
    primary = Ink.bright, onPrimary = Ink.ground, primaryContainer = Ink.raised, onPrimaryContainer = Ink.bright, inversePrimary = Ink.ground,
    secondary = Ink.bright, onSecondary = Ink.ground, secondaryContainer = Ink.raised, onSecondaryContainer = Ink.bright,
    tertiary = Ink.bright, onTertiary = Ink.ground, tertiaryContainer = Ink.raised, onTertiaryContainer = Ink.bright,
    background = Ink.ground, onBackground = Ink.bright, surface = Ink.ground, onSurface = Ink.bright, surfaceVariant = Color(0xFF2E2E2E), onSurfaceVariant = Ink.quiet, surfaceTint = Ink.card,
    inverseSurface = Ink.bright, inverseOnSurface = Ink.ground, error = Ink.redText, onError = Ink.ground, errorContainer = Ink.red, onErrorContainer = Color.White,
    outline = Color(0xFF6E6E6E), outlineVariant = Ink.raised, surfaceBright = Ink.raised, surfaceDim = Ink.ground,
    surfaceContainerLowest = Color(0xFF0D0D0D), surfaceContainerLow = Color(0xFF141414), surfaceContainer = Color(0xFF262626), surfaceContainerHigh = Ink.card, surfaceContainerHighest = Color(0xFF333333),
)

private val BLOCK = 24.dp
private val SEAM = 4.dp
private val shapes = Shapes(extraSmall = RoundedCornerShape(12.dp), small = RoundedCornerShape(16.dp), medium = RoundedCornerShape(BLOCK), large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(28.dp))

/** Titles are set in [serif], numbers to look at in [dots] (the display styles), everything else in [sans]. */
private fun typography(sans: FontFamily, serif: FontFamily, dots: FontFamily) = Typography().run {
    fun TextStyle.sans() = copy(fontFamily = sans)
    fun TextStyle.serif() = copy(fontFamily = serif, fontWeight = FontWeight.Normal, letterSpacing = (-0.5).sp)
    fun TextStyle.dots() = copy(fontFamily = dots, fontWeight = FontWeight.Normal, letterSpacing = (-1).sp)
    Typography(
        displayLarge.dots(), displayMedium.dots(), displaySmall.dots().copy(fontSize = 28.sp, lineHeight = 34.sp),
        headlineLarge.serif(), headlineMedium.serif().copy(fontSize = 34.sp, lineHeight = 42.sp), headlineSmall.serif(),
        titleLarge.sans(), titleMedium.sans().copy(fontSize = 17.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.sp), titleSmall.sans(),
        bodyLarge.sans().copy(letterSpacing = 0.sp), bodyMedium.sans().copy(letterSpacing = 0.sp), bodySmall.sans().copy(letterSpacing = 0.sp),
        labelLarge.sans(), labelMedium.sans(), labelSmall.sans(),
    )
}

/** Always dark, so the lights in the preview read as lights. Each app loads the fonts its own way. */
@Composable
fun NothingTheme(sans: FontFamily, serif: FontFamily, dots: FontFamily, content: @Composable () -> Unit) =
    MaterialTheme(colours, shapes = shapes, typography = remember(sans, serif, dots) { typography(sans, serif, dots) }, content = content)

/** The top of a screen: a thin arrow when there is somewhere to go back to, then the name. */
@Composable
fun Heading(title: String, back: (() -> Unit)? = null, detail: String? = null, action: @Composable RowScope.() -> Unit = {}) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
    if (back != null) BackArrow(back)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        action()
    }
    if (detail != null) Quiet(detail)
}

@Composable
private fun BackArrow(back: () -> Unit) = Box(
    // The arrow lines up with the title, and the area to touch is larger than the arrow.
    Modifier.offset(x = (-14).dp).size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = back).semantics { contentDescription = "Back" }, Alignment.Center,
) {
    Canvas(Modifier.size(20.dp)) {
        val middle = size.height / 2; val head = size.height * 0.42f; val line = 1.6f.dp.toPx()
        drawLine(Ink.bright, Offset(0f, middle), Offset(size.width, middle), line, StrokeCap.Round)
        for (side in listOf(-1, 1)) drawLine(Ink.bright, Offset(0f, middle), Offset(head, middle + side * head), line, StrokeCap.Round)
    }
}

/** Only the picture of a switch. The row it is in takes the touch and says what it is. */
@Composable
fun NothingSwitch(on: Boolean) {
    val place by animateFloatAsState(if (on) 1f else 0f)
    Canvas(Modifier.size(42.dp, 28.dp)) {
        val gap = 2.dp.toPx(); val radius = size.height / 2 - gap
        drawRoundRect(lerp(Ink.raised, Ink.bright, place), cornerRadius = CornerRadius(size.height / 2))
        drawCircle(Ink.ground, radius, Offset(size.height / 2 + (size.width - size.height) * place, size.height / 2))
    }
}

/** The thin gap between rows of one block. */
val rowGap = 2.dp

/** The corners a card gets where it stands. Inside a [Group] they are nearly square. */
val LocalRowShape = staticCompositionLocalOf<Shape> { RoundedCornerShape(BLOCK) }

/** Cards as rows of one block, as in Nothing's settings: hardly apart, and round only on the outside. */
@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(BLOCK)), Arrangement.spacedBy(rowGap)) {
    CompositionLocalProvider(LocalRowShape provides RoundedCornerShape(SEAM)) { content() }
}

/** The same for row [index] of [count] in a lazy list, which can't be clipped as a whole. */
fun rowShape(index: Int, count: Int): Shape {
    val top = if (index == 0) BLOCK else SEAM; val bottom = if (index == count - 1) BLOCK else SEAM
    return RoundedCornerShape(top, top, bottom, bottom)
}

/** A row that opens another screen. */
@Composable
fun OpenRow(title: String, detail: String, open: () -> Unit) = Card(open, Modifier.fillMaxWidth(), shape = LocalRowShape.current, colors = CardDefaults.cardColors(MaterialTheme.colorScheme.surfaceContainerHigh)) {
    Column(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Quiet(detail)
    }
}

/** A thin line with a round knob. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NothingSlider(value: Float, change: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, finished: () -> Unit = {}) {
    val state = remember(range) { SliderState(value, trackRange = range) }
    state.value = value
    Slider(
        state, change, onValueChangeFinished = finished,
        thumb = { Box(Modifier.size(20.dp).background(Ink.bright, CircleShape)) },
        track = {
            Canvas(Modifier.fillMaxWidth().height(4.dp)) {
                val reached = size.width * it.coercedValueAsFraction
                val round = CornerRadius(size.height / 2)
                drawRoundRect(Ink.raised, cornerRadius = round)
                drawRoundRect(Ink.bright, Offset(if (layoutDirection == LayoutDirection.Rtl) size.width - reached else 0f, 0f), Size(reached, size.height), round)
            }
        },
    )
}

/** A name on the left and its number in dots on the right, above a slider. */
@Composable
fun Measure(label: String, value: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    Text(label, Modifier.weight(1f))
    Text(value, style = MaterialTheme.typography.displaySmall.copy(fontSize = 20.sp, lineHeight = 26.sp))
}
