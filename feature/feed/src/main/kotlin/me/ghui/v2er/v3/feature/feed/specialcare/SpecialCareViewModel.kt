package me.ghui.v2er.v3.feature.feed.specialcare

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.FeedRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.TopicSummary
import javax.inject.Inject

data class SpecialCareUiState(
    val isLoggedIn: Boolean = false,
    val items: List<TopicSummary> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val currentPage: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val loadMoreError: String? = null,
)

@HiltViewModel
class SpecialCareViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SpecialCareUiState())
    val uiState: StateFlow<SpecialCareUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                authRepository.session,
                settingsRepository.settings,
            ) { session, settings ->
                (session?.isLoggedIn == true) to settings
            }.collect { (loggedIn, settings) ->
                val wasLoggedIn = _uiState.value.isLoggedIn
                _uiState.update { it.copy(isLoggedIn = loggedIn, settings = settings) }
                if (loggedIn && (!wasLoggedIn || _uiState.value.items.isEmpty())) {
                    load(page = 1, forceRefresh = false)
                } else if (!loggedIn) {
                    _uiState.update {
                        it.copy(
                            items = emptyList(),
                            currentPage = 0,
                            hasMore = false,
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            errorMessage = null,
                            loadMoreError = null,
                        )
                    }
                }
            }
        }
    }

    fun refresh() {
        if (!_uiState.value.isLoggedIn) return
        load(page = 1, forceRefresh = true)
    }

    fun loadMore() {
        val state = _uiState.value
        if (!state.isLoggedIn || !state.hasMore || state.isLoading || state.isRefreshing || state.isLoadingMore) {
            return
        }
        load(page = state.currentPage + 1, forceRefresh = false)
    }

    private fun load(page: Int, forceRefresh: Boolean) {
        viewModelScope.launch {
            val isFirstPage = page <= 1
            _uiState.update { state ->
                state.copy(
                    isLoading = isFirstPage && state.items.isEmpty(),
                    isRefreshing = isFirstPage && forceRefresh && state.items.isNotEmpty(),
                    isLoadingMore = !isFirstPage,
                    errorMessage = if (isFirstPage) null else state.errorMessage,
                    loadMoreError = if (!isFirstPage) null else state.loadMoreError,
                )
            }
            try {
                val result = feedRepository.getSpecialCare(page = page, forceRefresh = forceRefresh)
                _uiState.update { state ->
                    val merged = if (isFirstPage) {
                        result.items
                    } else {
                        val existingIds = state.items.mapTo(HashSet()) { it.id }
                        state.items + result.items.filterNot { it.id in existingIds }
                    }
                    state.copy(
                        items = merged,
                        currentPage = page,
                        hasMore = result.hasMore,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = null,
                        loadMoreError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = if (isFirstPage) message else state.errorMessage,
                        loadMoreError = if (!isFirstPage) message else null,
                    )
                }
            }
        }
    }
}
