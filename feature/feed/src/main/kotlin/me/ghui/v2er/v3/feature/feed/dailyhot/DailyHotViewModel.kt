package me.ghui.v2er.v3.feature.feed.dailyhot

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.FeedRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.DailyHotItem
import javax.inject.Inject

data class DailyHotUiState(
    val items: List<DailyHotItem> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null,
)

@HiltViewModel
class DailyHotViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(DailyHotUiState(isLoading = true))
    val uiState: StateFlow<DailyHotUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
        load(forceRefresh = false)
    }

    fun refresh() = load(forceRefresh = true)

    private fun load(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isLoading = state.items.isEmpty(),
                    isRefreshing = forceRefresh && state.items.isNotEmpty(),
                    errorMessage = null,
                )
            }
            try {
                val items = feedRepository.getDailyHot(forceRefresh = forceRefresh)
                _uiState.update {
                    it.copy(
                        items = items,
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = message,
                    )
                }
            }
        }
    }
}
