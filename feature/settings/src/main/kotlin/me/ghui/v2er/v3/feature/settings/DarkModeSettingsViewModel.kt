package me.ghui.v2er.v3.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.DarkModeMode
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class DarkModeSettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    val config: StateFlow<DarkModeConfig> = settingsRepository.settings
        .map { it.darkModeConfig }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = DarkModeConfig(),
        )

    fun setAutoEnabled(enabled: Boolean) {
        val current = config.value
        val nextMode = if (enabled) {
            if (current.mode == DarkModeMode.SCHEDULED) DarkModeMode.SCHEDULED else DarkModeMode.FOLLOW_SYSTEM
        } else {
            DarkModeMode.ALWAYS_LIGHT
        }
        updateConfig(current.copy(mode = nextMode))
    }

    fun setMode(mode: DarkModeMode) {
        updateConfig(config.value.copy(mode = mode))
    }

    fun setDayStartTime(hour: Int, minute: Int) {
        val formatted = String.format(Locale.ROOT, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
        updateConfig(config.value.copy(dayStartTime = formatted))
    }

    fun setNightStartTime(hour: Int, minute: Int) {
        val formatted = String.format(Locale.ROOT, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))
        updateConfig(config.value.copy(nightStartTime = formatted))
    }

    private fun updateConfig(next: DarkModeConfig) {
        viewModelScope.launch {
            settingsRepository.updateDarkModeConfig(next)
        }
    }
}
