package me.ghui.v2er.v3.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.SearchRepository
import me.ghui.v2er.v3.core.model.SoV2exHit
import javax.inject.Inject

enum class SearchSortOrder(val apiValue: String, val label: String) {
    RELEVANCE("sumup", "综合排序"),
    CREATED("created", "最新发布"),
}

data class SearchUiState(
    val query: String = "",
    val submittedQuery: String = "",
    val sortOrder: SearchSortOrder = SearchSortOrder.RELEVANCE,
    val history: List<String> = emptyList(),
    val hits: List<SoV2exHit> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val loadMoreError: String? = null,
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val searchRepository: SearchRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    init {
        viewModelScope.launch {
            searchRepository.searchHistory.collect { history ->
                _uiState.update { it.copy(history = history) }
            }
        }
    }

    fun onQueryChange(newQuery: String) {
        _uiState.update { state ->
            if (newQuery.isEmpty() && state.submittedQuery.isNotEmpty()) {
                searchJob?.cancel()
                state.copy(
                    query = "",
                    submittedQuery = "",
                    hits = emptyList(),
                    total = 0,
                    hasMore = false,
                    isLoading = false,
                    isLoadingMore = false,
                    errorMessage = null,
                    loadMoreError = null,
                )
            } else {
                state.copy(query = newQuery)
            }
        }
    }

    fun submitSearch(rawQuery: String = _uiState.value.query) {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty()) return

        _uiState.update {
            it.copy(
                query = trimmed,
                submittedQuery = trimmed,
                hits = emptyList(),
                total = 0,
                hasMore = false,
                errorMessage = null,
                loadMoreError = null,
            )
        }

        viewModelScope.launch {
            runCatching { searchRepository.addHistory(trimmed) }
        }
        executeSearch(query = trimmed, from = 0, sort = _uiState.value.sortOrder)
    }

    fun selectHistory(query: String) {
        submitSearch(query)
    }

    fun removeHistory(query: String) {
        viewModelScope.launch {
            runCatching { searchRepository.removeHistory(query) }
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            runCatching { searchRepository.clearHistory() }
        }
    }

    fun setSortOrder(order: SearchSortOrder) {
        val state = _uiState.value
        if (state.sortOrder == order) return
        _uiState.update { it.copy(sortOrder = order) }
        if (state.submittedQuery.isNotBlank()) {
            _uiState.update {
                it.copy(
                    hits = emptyList(),
                    total = 0,
                    hasMore = false,
                    errorMessage = null,
                    loadMoreError = null,
                )
            }
            executeSearch(query = state.submittedQuery, from = 0, sort = order)
        }
    }

    fun retry() {
        val state = _uiState.value
        if (state.submittedQuery.isBlank()) return
        if (state.hits.isEmpty()) {
            executeSearch(query = state.submittedQuery, from = 0, sort = state.sortOrder)
        } else {
            loadMore()
        }
    }

    fun loadMore() {
        val state = _uiState.value
        if (state.submittedQuery.isBlank()) return
        if (!state.hasMore || state.isLoading || state.isLoadingMore) return
        executeSearch(
            query = state.submittedQuery,
            from = state.hits.size,
            sort = state.sortOrder,
        )
    }

    private fun executeSearch(query: String, from: Int, sort: SearchSortOrder) {
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            val isFirstPage = from <= 0
            _uiState.update { state ->
                state.copy(
                    isLoading = isFirstPage,
                    isLoadingMore = !isFirstPage,
                    errorMessage = if (isFirstPage) null else state.errorMessage,
                    loadMoreError = if (!isFirstPage) null else state.loadMoreError,
                )
            }

            try {
                val result = searchRepository.search(
                    query = query,
                    from = from,
                    sort = sort.apiValue,
                )
                _uiState.update { state ->
                    val merged = if (isFirstPage) {
                        result.hits
                    } else {
                        val existingIds = state.hits.mapTo(HashSet()) { it.id }
                        state.hits + result.hits.filterNot { it.id in existingIds }
                    }
                    val hasMore = result.hits.isNotEmpty() && merged.size < result.total
                    state.copy(
                        hits = merged,
                        total = result.total,
                        hasMore = hasMore,
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = null,
                        loadMoreError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "搜索失败，请重试"
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        isLoadingMore = false,
                        errorMessage = if (isFirstPage) message else state.errorMessage,
                        loadMoreError = if (!isFirstPage) message else null,
                    )
                }
            }
        }
    }
}
