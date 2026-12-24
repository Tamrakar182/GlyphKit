package com.glyphkit.android

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

@OptIn(ExperimentalTextApi::class)
private val sans = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map {
        Font(R.font.google_sans_flex, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

private val typography = Typography().run {
    fun TextStyle.flex() = copy(fontFamily = sans)
    Typography(
        displayLarge.flex(), displayMedium.flex(), displaySmall.flex(), headlineLarge.flex(), headlineMedium.flex(), headlineSmall.flex(),
        titleLarge.flex(), titleMedium.flex(), titleSmall.flex(), bodyLarge.flex(), bodyMedium.flex(), bodySmall.flex(),
        labelLarge.flex(), labelMedium.flex(), labelSmall.flex(),
    )
}

/** Always dark, so the lights in the preview read as lights. */
@Composable
fun GlyphTheme(content: @Composable () -> Unit) = MaterialTheme(dynamicDarkColorScheme(LocalContext.current), typography = typography, content = content)
