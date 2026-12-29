package me.ghui.v2er.v3.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.ThemeStyle

val LocalV2erDarkTheme = staticCompositionLocalOf { false }
val LocalV2erFontScale = staticCompositionLocalOf { FontScale.MEDIUM }

@Composable
fun V2erTheme(
    themeStyle: ThemeStyle = ThemeStyle.DYNAMIC,
    darkModeConfig: DarkModeConfig = DarkModeConfig(),
    fontScale: FontScale = FontScale.MEDIUM,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val darkTheme = resolveDarkTheme(
        config = darkModeConfig,
        isSystemDark = systemDark,
    )
    val context = LocalContext.current

    val colorScheme = when (themeStyle) {
        ThemeStyle.DYNAMIC -> if (darkTheme) {
            dynamicDarkColorScheme(context)
        } else {
            dynamicLightColorScheme(context)
        }
        ThemeStyle.CLASSIC_MONOCHROME -> if (darkTheme) {
            ClassicMonochromeDarkColorScheme
        } else {
            ClassicMonochromeLightColorScheme
        }
    }

    val typography = remember(fontScale) { createV2erTypography(fontScale) }

    CompositionLocalProvider(
        LocalV2erDarkTheme provides darkTheme,
        LocalV2erFontScale provides fontScale,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content,
        )
    }
}
