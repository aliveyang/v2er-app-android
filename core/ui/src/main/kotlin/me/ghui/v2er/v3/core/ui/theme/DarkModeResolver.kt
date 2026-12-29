package me.ghui.v2er.v3.core.ui.theme

import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.DarkModeMode
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

private val DEFAULT_DAY_START: LocalTime = LocalTime.of(7, 0)
private val DEFAULT_NIGHT_START: LocalTime = LocalTime.of(19, 0)
private val FLEXIBLE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")

fun parseScheduleTime(raw: String, fallback: LocalTime): LocalTime {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return fallback
    return try {
        LocalTime.parse(trimmed, FLEXIBLE_TIME_FORMATTER)
    } catch (_: DateTimeParseException) {
        try {
            LocalTime.parse(trimmed)
        } catch (_: DateTimeParseException) {
            fallback
        }
    }
}

fun resolveDarkTheme(
    config: DarkModeConfig,
    isSystemDark: Boolean,
    now: LocalTime = LocalTime.now(),
): Boolean = when (config.mode) {
    DarkModeMode.FOLLOW_SYSTEM -> isSystemDark
    DarkModeMode.ALWAYS_LIGHT -> false
    DarkModeMode.ALWAYS_DARK -> true
    DarkModeMode.SCHEDULED -> {
        val dayStart = parseScheduleTime(config.dayStartTime, DEFAULT_DAY_START)
        val nightStart = parseScheduleTime(config.nightStartTime, DEFAULT_NIGHT_START)
        when {
            dayStart == nightStart -> isSystemDark
            dayStart.isBefore(nightStart) -> {
                val isDaytime = !now.isBefore(dayStart) && now.isBefore(nightStart)
                !isDaytime
            }
            else -> {
                // Inverted schedule: e.g. nightStart = 06:00, dayStart = 20:00
                !now.isBefore(nightStart) && now.isBefore(dayStart)
            }
        }
    }
}
