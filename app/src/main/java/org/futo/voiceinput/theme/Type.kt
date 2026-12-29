package org.futo.voiceinput.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.futo.voiceinput.R

@OptIn(ExperimentalTextApi::class)
private fun jakarta(weight: FontWeight) = Font(
    R.font.plus_jakarta_sans, weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight))
)

private val PlusJakartaSans = FontFamily(
    jakarta(FontWeight.Normal), jakarta(FontWeight.Medium), jakarta(FontWeight.SemiBold),
    jakarta(FontWeight.Bold), jakarta(FontWeight.ExtraBold)
)

private fun style(weight: FontWeight, size: Int, line: Int, tracking: TextUnit = 0.em) = TextStyle(
    fontFamily = PlusJakartaSans, fontWeight = weight,
    fontSize = size.sp, lineHeight = line.sp, letterSpacing = tracking
)

val Typography = Typography(
    displayLarge = style(FontWeight.ExtraBold, 52, 60, (-0.03).em),
    displayMedium = style(FontWeight.ExtraBold, 42, 50, (-0.03).em),
    displaySmall = style(FontWeight.ExtraBold, 34, 42, (-0.025).em),
    headlineLarge = style(FontWeight.ExtraBold, 30, 38, (-0.025).em),
    headlineMedium = style(FontWeight.ExtraBold, 26, 34, (-0.025).em),
    headlineSmall = style(FontWeight.ExtraBold, 22, 30, (-0.02).em),
    titleLarge = style(FontWeight.Bold, 20, 28, (-0.015).em),
    titleMedium = style(FontWeight.Bold, 17, 24, (-0.01).em),
    titleSmall = style(FontWeight.SemiBold, 15, 21),
    bodyLarge = style(FontWeight.Normal, 16, 24),
    bodyMedium = style(FontWeight.Normal, 14, 21),
    bodySmall = style(FontWeight.Normal, 13, 18),
    labelLarge = style(FontWeight.Bold, 14, 20),
    labelMedium = style(FontWeight.SemiBold, 12, 17),
    labelSmall = style(FontWeight.Medium, 12, 16)
)
