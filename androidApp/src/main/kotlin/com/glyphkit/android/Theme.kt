package com.glyphkit.android

import androidx.compose.runtime.Composable
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.glyphkit.ui.NothingTheme

// Nothing's own typefaces aren't free to ship. These are open ones that come close; see licenses/.
@OptIn(ExperimentalTextApi::class)
private val sans = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map {
        Font(R.font.geist, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)
private val serif = FontFamily(Font(R.font.roboto_serif_light))
private val dots = FontFamily(Font(R.font.doto_round))

@Composable
fun GlyphTheme(content: @Composable () -> Unit) = NothingTheme(sans, serif, dots, content)
