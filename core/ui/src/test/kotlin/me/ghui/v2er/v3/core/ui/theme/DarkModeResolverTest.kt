package me.ghui.v2er.v3.core.ui.theme

import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.DarkModeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class DarkModeResolverTest {

    @Test
    fun followSystemRespectsSystemFlag() {
        val config = DarkModeConfig(mode = DarkModeMode.FOLLOW_SYSTEM)
        assertTrue(resolveDarkTheme(config, isSystemDark = true, now = LocalTime.of(12, 0)))
        assertFalse(resolveDarkTheme(config, isSystemDark = false, now = LocalTime.of(23, 0)))
    }

    @Test
    fun alwaysLightAndAlwaysDarkOverrideSystem() {
        val light = DarkModeConfig(mode = DarkModeMode.ALWAYS_LIGHT)
        val dark = DarkModeConfig(mode = DarkModeMode.ALWAYS_DARK)
        assertFalse(resolveDarkTheme(light, isSystemDark = true, now = LocalTime.of(22, 0)))
        assertTrue(resolveDarkTheme(dark, isSystemDark = false, now = LocalTime.of(10, 0)))
    }

    @Test
    fun scheduledNormalDayNightWindow() {
        val config = DarkModeConfig(
            mode = DarkModeMode.SCHEDULED,
            dayStartTime = "07:00",
            nightStartTime = "19:00",
        )
        assertTrue(resolveDarkTheme(config, isSystemDark = false, now = LocalTime.of(6, 59)))
        assertFalse(resolveDarkTheme(config, isSystemDark = true, now = LocalTime.of(7, 0)))
        assertFalse(resolveDarkTheme(config, isSystemDark = true, now = LocalTime.of(13, 30)))
        assertFalse(resolveDarkTheme(config, isSystemDark = true, now = LocalTime.of(18, 59)))
        assertTrue(resolveDarkTheme(config, isSystemDark = false, now = LocalTime.of(19, 0)))
        assertTrue(resolveDarkTheme(config, isSystemDark = false, now = LocalTime.of(23, 45)))
    }

    @Test
    fun scheduledInvertedWindow() {
        val config = DarkModeConfig(
            mode = DarkModeMode.SCHEDULED,
            dayStartTime = "20:00",
            nightStartTime = "06:00",
        )
        assertFalse(resolveDarkTheme(config, isSystemDark = true, now = LocalTime.of(5, 59)))
        assertTrue(resolveDarkTheme(config, isSystemDark = false, now = LocalTime.of(6, 0)))
        assertTrue(resolveDarkTheme(config, isSystemDark = false, now = LocalTime.of(19, 59)))
        assertFalse(resolveDarkTheme(config, isSystemDark = true, now = LocalTime.of(20, 0)))
    }

    @Test
    fun scheduledMalformedTimesFallbackToDefaults() {
        val config = DarkModeConfig(
            mode = DarkModeMode.SCHEDULED,
            dayStartTime = "invalid",
            nightStartTime = "",
        )
        assertFalse(resolveDarkTheme(config, isSystemDark = true, now = LocalTime.of(12, 0)))
        assertTrue(resolveDarkTheme(config, isSystemDark = false, now = LocalTime.of(21, 0)))
    }
}
