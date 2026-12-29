package me.ghui.v2er.v3.feature.notification

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.NotificationItem
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadMoreFooter
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.core.ui.html.ReplyRichText

private val TOPIC_URL_REGEX = Regex("""(?:https?://[^/]+)?/t/(\d+)""")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationScreen(
    showTopBar: Boolean = false,
    onTopicClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    onLoginClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
    viewModel: NotificationViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        viewModel.onTabVisible()
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is NotificationEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
            }
        }
    }

    val shouldLoadMore by remember {
        derivedStateOf {
            val totalItems = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 3
        }
    }

    LaunchedEffect(shouldLoadMore, uiState.hasMore, uiState.isLoadingMore) {
        if (shouldLoadMore && uiState.hasMore && !uiState.isLoadingMore) {
            viewModel.loadMore()
        }
    }

    if (showTopBar) {
        Scaffold(
            topBar = {
                V2erTopBar(
                    title = "消息提醒",
                    onDoubleTap = {
                        scope.launch {
                            listState.animateScrollToItem(0)
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        ) { innerPadding ->
            NotificationBody(
                uiState = uiState,
                listState = listState,
                onRefresh = { viewModel.refresh() },
                onLoadMore = { viewModel.loadMore() },
                onTopicClick = onTopicClick,
                onMemberClick = onMemberClick,
                onLoginClick = onLoginClick,
                onOpenUrl = onOpenUrl,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            )
        }
    } else {
        Box(modifier = Modifier.fillMaxSize()) {
            NotificationBody(
                uiState = uiState,
                listState = listState,
                onRefresh = { viewModel.refresh() },
                onLoadMore = { viewModel.loadMore() },
                onTopicClick = onTopicClick,
                onMemberClick = onMemberClick,
                onLoginClick = onLoginClick,
                onOpenUrl = onOpenUrl,
                modifier = Modifier.fillMaxSize(),
            )
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NotificationBody(
    uiState: NotificationUiState,
    listState: LazyListState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onTopicClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    onLoginClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        when {
            !uiState.isAuthChecked -> {
                LoadingState()
            }

            !uiState.isLoggedIn -> {
                LoginRequiredPrompt(onLoginClick = onLoginClick)
            }

            uiState.isInitialLoading && uiState.items.isEmpty() -> {
                LoadingState(message = "正在加载消息提醒...")
            }

            uiState.errorMessage != null && uiState.items.isEmpty() -> {
                ErrorState(
                    message = uiState.errorMessage,
                    onRetry = onRefresh,
                )
            }

            uiState.items.isEmpty() -> {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    EmptyState(
                        message = "暂无消息提醒",
                        actionLabel = "刷新",
                        onAction = onRefresh,
                    )
                }
            }

            else -> {
                PullToRefreshBox(
                    isRefreshing = uiState.isRefreshing,
                    onRefresh = onRefresh,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        items(
                            items = uiState.items,
                            key = { item ->
                                item.id.ifBlank { "${item.senderName}_${item.topicId}_${item.time}_${item.title}" }
                            },
                        ) { item ->
                            NotificationItemRow(
                                item = item,
                                onTopicClick = onTopicClick,
                                onMemberClick = onMemberClick,
                                onOpenUrl = onOpenUrl,
                            )
                        }

                        item(key = "notification_load_more") {
                            LoadMoreFooter(
                                isLoading = uiState.isLoadingMore,
                                hasMore = uiState.hasMore,
                                errorMessage = uiState.loadMoreErrorMessage,
                                onRetry = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginRequiredPrompt(
    onLoginClick: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.padding(24.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.NotificationsNone,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(48.dp),
            )
            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "登录后查看你的 V2EX 消息提醒",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
            FilledTonalButton(onClick = onLoginClick) {
                Text(text = "去登录")
            }
        }
    }
}

@Composable
private fun NotificationItemRow(
    item: NotificationItem,
    onTopicClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val openNotificationTarget: () -> Unit = {
        when {
            item.topicId.isNotBlank() -> onTopicClick(item.topicId)
            item.topicLink.isNotBlank() -> {
                val extractedId = extractTopicId(item.topicLink)
                if (extractedId != null) {
                    onTopicClick(extractedId)
                } else {
                    onOpenUrl(item.topicLink)
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = openNotificationTarget),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                UserAvatar(
                    avatarUrl = item.senderAvatar,
                    contentDescription = item.senderName,
                    size = 36.dp,
                    onClick = if (item.senderName.isNotBlank()) {
                        { onMemberClick(item.senderName) }
                    } else {
                        null
                    },
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (item.senderName.isNotBlank()) {
                            Text(
                                text = item.senderName,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable { onMemberClick(item.senderName) },
                            )
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        if (item.time.isNotBlank()) {
                            Text(
                                text = item.time,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (item.title.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (item.contentHtml.isNotBlank()) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    ReplyRichText(
                        html = item.contentHtml,
                        onMemberClick = onMemberClick,
                        onLinkClick = { url ->
                            val topicId = extractTopicId(url)
                            if (topicId != null) {
                                onTopicClick(topicId)
                            } else {
                                onOpenUrl(url)
                            }
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

private fun extractTopicId(url: String): String? =
    TOPIC_URL_REGEX.find(url)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
