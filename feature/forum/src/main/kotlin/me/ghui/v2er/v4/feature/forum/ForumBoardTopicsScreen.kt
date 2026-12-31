package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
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
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

@HiltViewModel
class ForumBoardTopicsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
    private val sessionGeneration: SiteSessionGeneration? = null,
) : ViewModel() {

    val siteId: SiteId = savedStateHandle.resolveSiteId(ARG_SITE_ID, siteRegistry)

    val boardId: String = savedStateHandle.get<String>(ARG_BOARD_ID).orEmpty()

    val boardName: String = savedStateHandle.get<String>(ARG_BOARD_NAME)
        ?.takeIf { it.isNotBlank() }
        ?: boardId

    data class UiState(
        val siteId: SiteId,
        val boardId: String,
        val boardName: String = "",
        val supportsTags: Boolean = false,
        val supportsMembers: Boolean = false,
        val readTopicIds: Set<String> = emptySet(),
        val topics: List<TopicCard> = emptyList(),
        val nextCursor: PageCursor? = null,
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loaded: Boolean = false,
        val errorMessage: String? = null,
        val noticeMessage: String? = null,
    )

    private val _state = MutableStateFlow(
        UiState(
            siteId = siteId,
            boardId = boardId,
            boardName = boardName,
            supportsTags = siteRegistry.find(siteId)?.descriptor?.capabilities?.supportsTags == true,
            supportsMembers = siteRegistry.find(siteId)?.members != null,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var loadSeq: Long = 0L
    private var loadMoreSeq: Long = 0L

    init {
        viewModelScope.launch {
            preferencesStore.observeReadTopicIds(siteId).collect { ids ->
                _state.update { it.copy(readTopicIds = ids) }
            }
        }
        load(forceRefresh = false)
    }

    fun load(forceRefresh: Boolean) {
        val site = siteRegistry.find(siteId)
        if (site == null) {
            _state.update { it.copy(isLoading = false, isRefreshing = false, errorMessage = "站点未注册") }
            return
        }
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null
        val mySeq = ++loadSeq
        loadMoreSeq++
        _state.update {
            if (forceRefresh && it.topics.isNotEmpty()) {
                it.copy(isLoading = false, isRefreshing = true, isLoadingMore = false, errorMessage = null)
            } else {
                it.copy(isLoading = true, isRefreshing = false, isLoadingMore = false, errorMessage = null)
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.boards.getBoardTopics(boardId, PageCursor.Initial, forceRefresh)
                }
                if (loadSeq != mySeq) return@launch
                _state.update {
                    it.copy(
                        topics = page.items,
                        nextCursor = page.nextCursor,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        loaded = true,
                        errorMessage = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (loadSeq != mySeq) return@launch
                val message = error.toUserMessage()
                _state.update { state ->
                    if (state.topics.isNotEmpty()) {
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            loaded = true,
                            errorMessage = null,
                            noticeMessage = message,
                        )
                    } else {
                        state.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            loaded = true,
                            errorMessage = message,
                        )
                    }
                }
            }
        }
    }

    fun refresh() = load(forceRefresh = true)

    fun loadMore() {
        val site = siteRegistry.find(siteId) ?: return
        val current = _state.value
        val cursor = current.nextCursor ?: return
        if (current.isLoadingMore || current.isLoading || current.isRefreshing) return
        loadMoreJob?.cancel()
        val myLoadSeq = loadSeq
        val myMoreSeq = ++loadMoreSeq
        _state.update { it.copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.boards.getBoardTopics(boardId, cursor, false)
                }
                _state.update { state ->
                    if (loadSeq != myLoadSeq || loadMoreSeq != myMoreSeq || state.nextCursor != cursor) {
                        state
                    } else {
                        val seen = state.topics.mapTo(HashSet()) { card -> card.id }
                        val merged = state.topics + page.items.filter { card -> seen.add(card.id) }
                        state.copy(
                            topics = merged,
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
                    if (loadSeq != myLoadSeq || loadMoreSeq != myMoreSeq || state.nextCursor != cursor) {
                        state
                    } else if (state.topics.isNotEmpty()) {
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
        const val ARG_BOARD_ID = "boardId"
        const val ARG_BOARD_NAME = "boardName"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumBoardTopicsScreen(
    onBack: () -> Unit,
    onTopicClick: (SiteId, String) -> Unit,
    onMemberClick: (SiteId, String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForumBoardTopicsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val scope = rememberCoroutineScope()
    val topicsCount = state.topics.size
    val shouldLoadMore by remember(topicsCount, listState) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            topicsCount > 0 && lastVisible >= topicsCount - 3
        }
    }
    LaunchedEffect(shouldLoadMore, state.nextCursor, topicsCount) {
        if (shouldLoadMore && state.nextCursor != null) {
            viewModel.loadMore()
        }
    }
    LaunchedEffect(state.noticeMessage) {
        val message = state.noticeMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = message)
        viewModel.consumeNotice()
    }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.navigationBarsPadding(),
            )
        },
        topBar = {
            V2erTopBar(
                title = state.boardName.ifBlank { "版块" },
                scrollBehavior = scrollBehavior,
                onDoubleTap = { scope.launch { listState.animateScrollToItem(0) } },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                state.isLoading && state.topics.isEmpty() -> ForumListSkeleton()
                state.errorMessage != null && state.topics.isEmpty() -> {
                    ForumErrorState(
                        message = state.errorMessage.orEmpty(),
                        onRetry = { viewModel.load(forceRefresh = false) },
                    )
                }
                state.topics.isEmpty() && state.loaded -> ForumEmptyState(message = "该版块暂无帖子")
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = navBarBottom + 8.dp),
                    ) {
                        items(
                            count = state.topics.size,
                            key = { index -> "${state.topics[index].id}-$index" },
                        ) { index ->
                            val card = state.topics[index]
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
                            V2erDivider()
                        }
                        if (state.topics.isNotEmpty()) {
                            item(key = "board_footer") {
                                ForumLoadMoreFooter(
                                    isLoading = state.isLoadingMore,
                                    hasMore = state.nextCursor != null,
                                    onLoadMore = viewModel::loadMore,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
