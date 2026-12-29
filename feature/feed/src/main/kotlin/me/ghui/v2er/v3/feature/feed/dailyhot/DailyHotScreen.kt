package me.ghui.v2er.v3.feature.feed.dailyhot

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.DailyHotItem
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.feature.feed.home.TopicFeedListContent

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyHotScreen(
    onBackClick: () -> Unit,
    onTopicClick: (String) -> Unit,
    onNodeClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: DailyHotViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    val summaries = remember(uiState.items) {
        uiState.items.map { it.toTopicSummary() }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            V2erTopBar(
                title = "每日热议",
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
                    scope.launch { listState.animateScrollToItem(0) }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            TopicFeedListContent(
                items = summaries,
                listState = listState,
                isLoading = uiState.isLoading,
                isRefreshing = uiState.isRefreshing,
                isLoadingMore = false,
                hasMore = false,
                errorMessage = uiState.errorMessage,
                loadMoreError = null,
                titleOverview = uiState.settings.titleOverviewTwoLines,
                highlightCommentNum = uiState.settings.highlightCommentCount,
                emptyMessage = "暂无每日热议",
                onRefresh = viewModel::refresh,
                onLoadMore = {},
                onTopicClick = onTopicClick,
                onNodeClick = onNodeClick,
                onMemberClick = onMemberClick,
                showFooter = false,
            )
        }
    }
}

private fun DailyHotItem.toTopicSummary(): TopicSummary = TopicSummary(
    id = id,
    title = title,
    authorName = authorName,
    authorAvatar = authorAvatar,
    nodeName = nodeName,
    nodeTitle = nodeTitle,
    replyCount = replyCount,
    topicUrl = url,
)
