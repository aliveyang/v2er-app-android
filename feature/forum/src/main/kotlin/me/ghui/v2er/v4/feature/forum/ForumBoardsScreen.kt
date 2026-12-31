package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

@HiltViewModel
class ForumBoardsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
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
        val groups: List<BoardGroup> = emptyList(),
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val errorMessage: String? = null,
    )

    private val _state = MutableStateFlow(
        UiState(
            siteId = siteId,
            siteName = siteRegistry.find(siteId)?.descriptor?.displayName.orEmpty(),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    init {
        load(forceRefresh = false)
    }

    fun load(forceRefresh: Boolean) {
        val site = siteRegistry.find(siteId)
        if (site == null) {
            _state.update { it.copy(isLoading = false, isRefreshing = false, errorMessage = "站点未注册") }
            return
        }
        loadJob?.cancel()
        _state.update {
            if (forceRefresh) it.copy(isRefreshing = true, errorMessage = null)
            else it.copy(isLoading = true, errorMessage = null)
        }
        loadJob = viewModelScope.launch {
            try {
                val groups = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.boards.getBoardGroups(forceRefresh)
                }
                _state.update {
                    it.copy(
                        groups = groups,
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = error.toUserMessage(),
                    )
                }
            }
        }
    }

    fun refresh() = load(forceRefresh = true)

    companion object {
        const val ARG_SITE_ID = "siteId"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumBoardsScreen(
    onBack: () -> Unit,
    onBoardClick: (SiteId, BoardRef) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForumBoardsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            V2erTopBar(
                title = "版块 · ${state.siteName}".trimEnd(' ', '·'),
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
                state.isLoading && state.groups.isEmpty() -> ForumLoading()
                state.errorMessage != null && state.groups.isEmpty() -> {
                    ForumErrorState(
                        message = state.errorMessage.orEmpty(),
                        onRetry = { viewModel.load(forceRefresh = false) },
                    )
                }
                state.groups.isEmpty() -> ForumEmptyState(message = "暂无版块")
                else -> {
                    ForumBoardGroupsContent(
                        siteId = state.siteId,
                        groups = state.groups,
                        onBoardClick = onBoardClick,
                        listState = listState,
                        contentPadding = PaddingValues(
                            start = 14.dp,
                            end = 14.dp,
                            top = 10.dp,
                            bottom = navBarBottom + 10.dp,
                        ),
                    )
                }
            }
        }
    }
}
