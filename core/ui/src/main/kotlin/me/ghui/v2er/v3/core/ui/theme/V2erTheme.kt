package me.ghui.v2er.v3.core.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.ThemeStyle
import java.time.Duration
import java.time.LocalTime

val LocalV2erDarkTheme = staticCompositionLocalOf { false }
val LocalV2erFontScale = staticCompositionLocalOf { FontScale.MEDIUM }
val LocalV2erLinkColor = staticCompositionLocalOf { ClassicMonochromeLightLinkColor }

@Composable
fun V2erTheme(
    themeStyle: ThemeStyle = ThemeStyle.DYNAMIC,
    darkModeConfig: DarkModeConfig = DarkModeConfig(),
    fontScale: FontScale = FontScale.MEDIUM,
    content: @Composable () -> Unit,
) {
    var scheduleTick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(darkModeConfig) {
        if (darkModeConfig.mode != DarkModeMode.SCHEDULED) return@LaunchedEffect
        while (true) {
            val now = LocalTime.now()
            val delayMs = millisUntilNextDarkModeBoundary(now, darkModeConfig)
            delay(delayMs.coerceAtLeast(1_000L))
            scheduleTick++
        }
    }

    val systemDark = isSystemInDarkTheme()
    val darkTheme = remember(darkModeConfig, systemDark, scheduleTick) {
        resolveDarkTheme(
            config = darkModeConfig,
            isSystemDark = systemDark,
        )
    }
    val context = LocalContext.current

    val colorScheme = remember(themeStyle, darkTheme, context) {
        when (themeStyle) {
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
    }

    val typography = remember(fontScale) { createV2erTypography(fontScale) }
    val linkColor = remember(themeStyle, darkTheme, colorScheme) {
        when (themeStyle) {
            ThemeStyle.DYNAMIC -> colorScheme.primary
            ThemeStyle.CLASSIC_MONOCHROME -> if (darkTheme) {
                ClassicMonochromeDarkLinkColor
            } else {
                ClassicMonochromeLightLinkColor
            }
        }
    }

    CompositionLocalProvider(
        LocalV2erDarkTheme provides darkTheme,
        LocalV2erFontScale provides fontScale,
        LocalV2erLinkColor provides linkColor,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content,
        )
    }
}

private fun millisUntilNextDarkModeBoundary(
    now: LocalTime,
    config: DarkModeConfig,
): Long {
    val dayStart = parseLocalTimeOrDefault(config.dayStartTime, LocalTime.of(7, 0))
    val nightStart = parseLocalTimeOrDefault(config.nightStartTime, LocalTime.of(19, 0))
    val candidates = listOf(dayStart, nightStart).map { target ->
        val diff = Duration.between(now, target).toMillis()
        if (diff > 0L) diff else diff + 24L * 60L * 60L * 1_000L
    }
    return (candidates.minOrNull() ?: 60_000L) + 500L
}

private fun parseLocalTimeOrDefault(raw: String, fallback: LocalTime): LocalTime {
    val parts = raw.trim().split(":")
    if (parts.size != 2) return fallback
    val hour = parts[0].toIntOrNull() ?: return fallback
    val minute = parts[1].toIntOrNull() ?: return fallback
    return runCatching { LocalTime.of(hour, minute) }.getOrDefault(fallback)
}
