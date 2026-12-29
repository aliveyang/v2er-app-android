package me.ghui.v2er.v3.feature.feed.star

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
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.TopicSummary
import javax.inject.Inject

data class StarUiState(
    val isLoggedIn: Boolean = false,
    val selectedTab: Int = 0,
    val settings: AppSettings = AppSettings(),
    val topics: List<TopicSummary> = emptyList(),
    val topicsPage: Int = 0,
    val topicsHasMore: Boolean = false,
    val topicsLoading: Boolean = false,
    val topicsRefreshing: Boolean = false,
    val topicsLoadingMore: Boolean = false,
    val topicsError: String? = null,
    val topicsLoadMoreError: String? = null,
    val nodes: List<StarredNodeItem> = emptyList(),
    val nodesLoading: Boolean = false,
    val nodesRefreshing: Boolean = false,
    val nodesError: String? = null,
)

@HiltViewModel
class StarViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(StarUiState())
    val uiState: StateFlow<StarUiState> = _uiState.asStateFlow()

    private var initialTabApplied = false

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
                if (loggedIn && !wasLoggedIn) {
                    loadCurrentTab(forceRefresh = false)
                } else if (!loggedIn) {
                    _uiState.update {
                        it.copy(
                            topics = emptyList(),
                            topicsPage = 0,
                            topicsHasMore = false,
                            topicsLoading = false,
                            topicsRefreshing = false,
                            topicsLoadingMore = false,
                            topicsError = null,
                            topicsLoadMoreError = null,
                            nodes = emptyList(),
                            nodesLoading = false,
                            nodesRefreshing = false,
                            nodesError = null,
                        )
                    }
                }
            }
        }
    }

    fun applyInitialTab(initialTab: Int) {
        if (initialTabApplied) return
        initialTabApplied = true
        val normalized = initialTab.coerceIn(0, 1)
        _uiState.update { it.copy(selectedTab = normalized) }
        if (_uiState.value.isLoggedIn) {
            loadCurrentTab(forceRefresh = false)
        }
    }

    fun selectTab(index: Int) {
        val normalized = index.coerceIn(0, 1)
        _uiState.update { it.copy(selectedTab = normalized) }
        if (_uiState.value.isLoggedIn) {
            loadCurrentTab(forceRefresh = false)
        }
    }

    private fun loadCurrentTab(forceRefresh: Boolean) {
        val state = _uiState.value
        if (state.selectedTab == 0) {
            if (forceRefresh || (state.topics.isEmpty() && !state.topicsLoading)) {
                loadTopics(page = 1, forceRefresh = forceRefresh)
            }
        } else {
            if (forceRefresh || (state.nodes.isEmpty() && !state.nodesLoading)) {
                loadNodes(forceRefresh = forceRefresh)
            }
        }
    }

    fun refreshTopics() {
        if (!_uiState.value.isLoggedIn) return
        loadTopics(page = 1, forceRefresh = true)
    }

    fun loadMoreTopics() {
        val state = _uiState.value
        if (!state.isLoggedIn || !state.topicsHasMore || state.topicsLoading || state.topicsRefreshing || state.topicsLoadingMore) {
            return
        }
        loadTopics(page = state.topicsPage + 1, forceRefresh = false)
    }

    private fun loadTopics(page: Int, forceRefresh: Boolean) {
        viewModelScope.launch {
            val isFirstPage = page <= 1
            _uiState.update { state ->
                state.copy(
                    topicsLoading = isFirstPage && state.topics.isEmpty(),
                    topicsRefreshing = isFirstPage && forceRefresh && state.topics.isNotEmpty(),
                    topicsLoadingMore = !isFirstPage,
                    topicsError = if (isFirstPage) null else state.topicsError,
                    topicsLoadMoreError = if (!isFirstPage) null else state.topicsLoadMoreError,
                )
            }
            try {
                val result = feedRepository.getStarredTopics(page = page, forceRefresh = forceRefresh)
                _uiState.update { state ->
                    val merged = if (isFirstPage) {
                        result.items
                    } else {
                        val existingIds = state.topics.mapTo(HashSet()) { it.id }
                        state.topics + result.items.filterNot { it.id in existingIds }
                    }
                    state.copy(
                        topics = merged,
                        topicsPage = page,
                        topicsHasMore = result.hasMore,
                        topicsLoading = false,
                        topicsRefreshing = false,
                        topicsLoadingMore = false,
                        topicsError = null,
                        topicsLoadMoreError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update { state ->
                    state.copy(
                        topicsLoading = false,
                        topicsRefreshing = false,
                        topicsLoadingMore = false,
                        topicsError = if (isFirstPage) message else state.topicsError,
                        topicsLoadMoreError = if (!isFirstPage) message else null,
                    )
                }
            }
        }
    }

    fun refreshNodes() {
        if (!_uiState.value.isLoggedIn) return
        loadNodes(forceRefresh = true)
    }

    private fun loadNodes(forceRefresh: Boolean) {
        viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    nodesLoading = state.nodes.isEmpty(),
                    nodesRefreshing = forceRefresh && state.nodes.isNotEmpty(),
                    nodesError = null,
                )
            }
            try {
                val nodes = feedRepository.getStarredNodes(forceRefresh = forceRefresh)
                _uiState.update {
                    it.copy(
                        nodes = nodes,
                        nodesLoading = false,
                        nodesRefreshing = false,
                        nodesError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update {
                    it.copy(
                        nodesLoading = false,
                        nodesRefreshing = false,
                        nodesError = message,
                    )
                }
            }
        }
    }
}
