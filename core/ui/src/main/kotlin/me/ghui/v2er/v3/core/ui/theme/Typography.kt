package me.ghui.v2er.v3.core.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import me.ghui.v2er.v3.core.model.FontScale

private fun TextStyle.scaleBy(multiplier: Float): TextStyle = copy(
    fontSize = (fontSize.value * multiplier).sp,
    lineHeight = (lineHeight.value * multiplier).sp,
)

fun createV2erTypography(fontScale: FontScale = FontScale.MEDIUM): Typography {
    val m = fontScale.multiplier
    return Typography(
        displayLarge = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 36.sp,
            lineHeight = 44.sp,
        ).scaleBy(m),
        displayMedium = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 30.sp,
            lineHeight = 38.sp,
        ).scaleBy(m),
        displaySmall = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 26.sp,
            lineHeight = 34.sp,
        ).scaleBy(m),
        headlineLarge = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            lineHeight = 32.sp,
        ).scaleBy(m),
        headlineMedium = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 21.sp,
            lineHeight = 28.sp,
        ).scaleBy(m),
        headlineSmall = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 19.sp,
            lineHeight = 27.sp,
        ).scaleBy(m),
        titleLarge = TextStyle(
            fontWeight = FontWeight.SemiBold,
            fontSize = 17.sp,
            lineHeight = 23.sp,
        ).scaleBy(m),
        titleMedium = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 15.5.sp,
            lineHeight = 22.sp,
        ).scaleBy(m),
        titleSmall = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 14.sp,
            lineHeight = 20.sp,
        ).scaleBy(m),
        bodyLarge = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 15.5.sp,
            lineHeight = 25.sp,
        ).scaleBy(m),
        bodyMedium = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 14.5.sp,
            lineHeight = 22.5.sp,
        ).scaleBy(m),
        bodySmall = TextStyle(
            fontWeight = FontWeight.Normal,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
        ).scaleBy(m),
        labelLarge = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 18.sp,
        ).scaleBy(m),
        labelMedium = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            lineHeight = 16.sp,
        ).scaleBy(m),
        labelSmall = TextStyle(
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        ).scaleBy(m),
    )
}
