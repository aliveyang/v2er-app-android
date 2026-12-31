package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SearchQuery
import me.ghui.v2er.v4.core.forum.SearchSort
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

@HiltViewModel
class ForumSearchViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
    private val sessionGeneration: SiteSessionGeneration? = null,
) : ViewModel() {

    val siteId: SiteId = savedStateHandle.get<String>(ARG_SITE_ID)
        ?.takeIf { it.isNotBlank() }
        ?.let { raw -> runCatching { SiteId(raw) }.getOrNull() }
        ?: siteRegistry.sites.firstOrNull()?.descriptor?.id
        ?: SiteId.V2EX

    data class UiState(
        val siteId: SiteId,
        val siteName: String = "",
        val supportsSearch: Boolean = true,
        val supportsTags: Boolean = false,
        val supportsMembers: Boolean = false,
        val readTopicIds: Set<String> = emptySet(),
        val query: String = "",
        val sort: SearchSort = SearchSort.RELEVANCE,
        val submittedQuery: String = "",
        val submittedSort: SearchSort = SearchSort.RELEVANCE,
        val results: List<TopicCard> = emptyList(),
        val nextCursor: PageCursor? = null,
        val isSearching: Boolean = false,
        val isLoadingMore: Boolean = false,
        val hasSearched: Boolean = false,
        val errorMessage: String? = null,
        val noticeMessage: String? = null,
    )

    private val _state = MutableStateFlow(
        UiState(
            siteId = siteId,
            siteName = siteRegistry.find(siteId)?.descriptor?.displayName.orEmpty(),
            supportsSearch = siteRegistry.find(siteId)?.let { site ->
                site.descriptor.capabilities.supportsSearch && site.search != null
            } == true,
            supportsTags = siteRegistry.find(siteId)?.descriptor?.capabilities?.supportsTags == true,
            supportsMembers = siteRegistry.find(siteId)?.members != null,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        viewModelScope.launch {
            preferencesStore.observeReadTopicIds(siteId).collect { ids ->
                _state.update { it.copy(readTopicIds = ids) }
            }
        }
    }

    fun onQueryChange(query: String) {
        _state.update { it.copy(query = query) }
    }

    fun onSortChange(sort: SearchSort) {
        if (_state.value.sort == sort) return
        _state.update { it.copy(sort = sort) }
        if (_state.value.hasSearched && _state.value.query.isNotBlank()) {
            search()
        }
    }

    fun search() {
        val current = _state.value
        val site = siteRegistry.find(siteId)
        val keyword = current.query.trim()
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null
        if (keyword.isEmpty()) {
            _state.update { it.copy(isSearching = false, isLoadingMore = false) }
            return
        }
        val searchSource = site?.search
        if (searchSource == null) {
            _state.update {
                it.copy(
                    isSearching = false,
                    isLoadingMore = false,
                    hasSearched = true,
                    results = emptyList(),
                    nextCursor = null,
                    errorMessage = "当前站点暂不支持搜索",
                    noticeMessage = null,
                )
            }
            return
        }
        val sort = current.sort
        _state.update {
            it.copy(
                isSearching = true,
                isLoadingMore = false,
                hasSearched = true,
                submittedQuery = keyword,
                submittedSort = sort,
                results = emptyList(),
                nextCursor = null,
                errorMessage = null,
                noticeMessage = null,
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    searchSource.search(
                        query = SearchQuery(keyword = keyword, sort = sort),
                        cursor = PageCursor.Initial,
                    )
                }
                _state.update { state ->
                    if (state.submittedQuery != keyword || state.submittedSort != sort) {
                        state
                    } else {
                        state.copy(
                            results = page.items,
                            nextCursor = page.nextCursor,
                            isSearching = false,
                            errorMessage = null,
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                val message = error.toUserMessage()
                _state.update { state ->
                    if (state.submittedQuery != keyword || state.submittedSort != sort) {
                        state
                    } else {
                        state.copy(
                            isSearching = false,
                            errorMessage = message,
                        )
                    }
                }
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val site = siteRegistry.find(siteId) ?: return
        val searchSource = site.search ?: return
        val cursor = current.nextCursor ?: return
        val keyword = current.submittedQuery.ifBlank { current.query }.trim()
        val sort = current.submittedSort
        if (keyword.isEmpty() || current.isLoadingMore || current.isSearching) return
        loadMoreJob?.cancel()
        _state.update { it.copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    searchSource.search(
                        query = SearchQuery(keyword = keyword, sort = sort),
                        cursor = cursor,
                    )
                }
                _state.update { state ->
                    if (state.submittedQuery != keyword ||
                        state.submittedSort != sort ||
                        state.nextCursor != cursor
                    ) {
                        state
                    } else {
                        val seen = state.results.mapTo(HashSet()) { card -> card.id }
                        val merged = state.results + page.items.filter { card -> seen.add(card.id) }
                        state.copy(
                            results = merged,
                            nextCursor = page.nextCursor,
                            isLoadingMore = false,
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                val message = error.toUserMessage()
                _state.update { state ->
                    if (state.submittedQuery != keyword ||
                        state.submittedSort != sort ||
                        state.nextCursor != cursor
                    ) {
                        state
                    } else if (state.results.isNotEmpty()) {
                        state.copy(isLoadingMore = false, noticeMessage = message)
                    } else {
                        state.copy(isLoadingMore = false, errorMessage = message)
                    }
                }
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(noticeMessage = null) }
    }

    companion object {
        const val ARG_SITE_ID = "siteId"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumSearchScreen(
    onBack: () -> Unit,
    onTopicClick: (SiteId, String) -> Unit,
    onMemberClick: (SiteId, String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForumSearchViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()

    val resultsCount = state.results.size
    val shouldLoadMore by remember(resultsCount, listState) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            resultsCount > 0 && lastVisible >= resultsCount - 2
        }
    }
    LaunchedEffect(shouldLoadMore, state.nextCursor, resultsCount) {
        if (shouldLoadMore && state.nextCursor != null) {
            viewModel.loadMore()
        }
    }
    LaunchedEffect(state.noticeMessage) {
        val message = state.noticeMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = message)
        viewModel.consumeNotice()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = {
                    Text(
                        text = "搜索 · ${state.siteName}".trimEnd(' ', '·'),
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            OutlinedTextField(
                value = state.query,
                onValueChange = viewModel::onQueryChange,
                enabled = state.supportsSearch,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text("搜索话题、关键词") },
                leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                trailingIcon = if (state.supportsSearch && state.query.isNotEmpty()) {
                    {
                        IconButton(onClick = { viewModel.onQueryChange("") }) {
                            Icon(Icons.Outlined.Close, contentDescription = "清空")
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (state.supportsSearch) {
                            focusManager.clearFocus()
                            viewModel.search()
                        }
                    },
                ),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilterChip(
                    selected = state.sort == SearchSort.RELEVANCE,
                    enabled = state.supportsSearch,
                    onClick = { viewModel.onSortChange(SearchSort.RELEVANCE) },
                    label = { Text("相关") },
                )
                FilterChip(
                    selected = state.sort == SearchSort.LATEST,
                    enabled = state.supportsSearch,
                    onClick = { viewModel.onSortChange(SearchSort.LATEST) },
                    label = { Text("最新") },
                )
                TextButton(
                    onClick = {
                        focusManager.clearFocus()
                        viewModel.search()
                    },
                    enabled = state.supportsSearch && state.query.isNotBlank() && !state.isSearching,
                ) {
                    Text("搜索")
                }
            }

            if (!state.supportsSearch) {
                ForumEmptyState(message = "当前站点暂不支持站内搜索")
            } else {
                when {
                    state.isSearching -> ForumLoading()
                    state.errorMessage != null && state.results.isEmpty() -> {
                        ForumErrorState(
                            message = state.errorMessage.orEmpty(),
                            onRetry = viewModel::search,
                        )
                    }
                    !state.hasSearched -> ForumEmptyState(message = "输入关键词开始搜索")
                    state.results.isEmpty() -> ForumEmptyState(message = "没有找到相关结果")
                    else -> {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(
                                count = state.results.size,
                                key = { index -> "${state.results[index].id}-$index" },
                            ) { index ->
                                val card = state.results[index]
                                TopicCardItem(
                                    card = card,
                                    isRead = card.id in state.readTopicIds,
                                    supportsTags = state.supportsTags,
                                    onClick = { onTopicClick(state.siteId, card.id) },
                                    onAuthorClick = if (state.supportsMembers) {
                                        {
                                            onMemberClick(
                                                state.siteId,
                                                card.author.username.ifBlank { card.author.id },
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                )
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                )
                            }
                            item(key = "search_footer") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    when {
                                        state.isLoadingMore -> CircularProgressIndicator(strokeWidth = 2.dp)
                                        state.nextCursor != null -> TextButton(onClick = viewModel::loadMore) {
                                            Text("加载更多")
                                        }
                                        state.results.isNotEmpty() -> Text(
                                            text = "已经到底了",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
