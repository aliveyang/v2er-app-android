package me.ghui.v2er.v3.feature.feed.star

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.feature.feed.home.StarredNodesGridContent
import me.ghui.v2er.v3.feature.feed.home.TopicFeedListContent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarScreen(
    onBackClick: () -> Unit,
    onTopicClick: (String) -> Unit,
    onNodeClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    onLoginClick: () -> Unit,
    modifier: Modifier = Modifier,
    initialTab: Int = 0,
    viewModel: StarViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val topicsListState = rememberLazyListState()
    val nodesGridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    LaunchedEffect(initialTab) {
        viewModel.applyInitialTab(initialTab)
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            V2erTopBar(
                title = "我的收藏",
                navigationIcon = {
                    IconButton(onClick = onBackClick) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
                onDoubleTap = {
                    scope.launch {
                        if (uiState.selectedTab == 0) {
                            topicsListState.animateScrollToItem(0)
                        } else {
                            nodesGridState.animateScrollToItem(0)
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (!uiState.isLoggedIn) {
                EmptyState(
                    message = "登录后查看收藏的主题与节点",
                    actionLabel = "去登录",
                    onAction = onLoginClick,
                )
            } else {
                Column(modifier = Modifier.fillMaxSize()) {
                    PrimaryTabRow(selectedTabIndex = uiState.selectedTab) {
                        Tab(
                            selected = uiState.selectedTab == 0,
                            onClick = { viewModel.selectTab(0) },
                            text = { Text(text = "收藏主题") },
                        )
                        Tab(
                            selected = uiState.selectedTab == 1,
                            onClick = { viewModel.selectTab(1) },
                            text = { Text(text = "收藏节点") },
                        )
                    }

                    if (uiState.selectedTab == 0) {
                        TopicFeedListContent(
                            items = uiState.topics,
                            listState = topicsListState,
                            isLoading = uiState.topicsLoading,
                            isRefreshing = uiState.topicsRefreshing,
                            isLoadingMore = uiState.topicsLoadingMore,
                            hasMore = uiState.topicsHasMore,
                            errorMessage = uiState.topicsError,
                            loadMoreError = uiState.topicsLoadMoreError,
                            titleOverview = uiState.settings.titleOverviewTwoLines,
                            highlightCommentNum = uiState.settings.highlightCommentCount,
                            emptyMessage = "还没有收藏的主题",
                            onRefresh = viewModel::refreshTopics,
                            onLoadMore = viewModel::loadMoreTopics,
                            onTopicClick = onTopicClick,
                            onNodeClick = onNodeClick,
                            onMemberClick = onMemberClick,
                        )
                    } else {
                        StarredNodesGridContent(
                            nodes = uiState.nodes,
                            gridState = nodesGridState,
                            isLoading = uiState.nodesLoading,
                            isRefreshing = uiState.nodesRefreshing,
                            errorMessage = uiState.nodesError,
                            onRefresh = viewModel::refreshNodes,
                            onNodeClick = onNodeClick,
                        )
                    }
                }
            }
        }
    }
}
