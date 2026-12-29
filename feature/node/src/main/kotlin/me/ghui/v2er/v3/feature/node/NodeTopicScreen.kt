package me.ghui.v2er.v3.feature.node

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.NodeDetail
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadMoreFooter
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.TopicListItem
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v3.core.ui.html.ReplyRichText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NodeTopicScreen(
    nodeName: String,
    initialPage: Int = 1,
    onBack: () -> Unit,
    onTopicClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    onCreateTopicInNode: (String) -> Unit,
    onLoginClick: () -> Unit,
    viewModel: NodeTopicViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var showOverflowMenu by remember { mutableStateOf(false) }

    LaunchedEffect(nodeName, initialPage) {
        viewModel.load(nodeName = nodeName, initialPage = initialPage)
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is NodeTopicEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                NodeTopicEvent.RequireLogin -> onLoginClick()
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

    val topBarTitle = uiState.nodeDetail?.title?.ifBlank { nodeName } ?: nodeName

    Scaffold(
        topBar = {
            V2erTopBar(
                title = topBarTitle,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.toggleStar() },
                        enabled = !uiState.isMutating,
                    ) {
                        Icon(
                            imageVector = if (uiState.isStarred) {
                                Icons.Rounded.Star
                            } else {
                                Icons.Outlined.StarBorder
                            },
                            contentDescription = if (uiState.isStarred) "取消收藏" else "收藏节点",
                            tint = if (uiState.isStarred) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                    Box {
                        IconButton(onClick = { showOverflowMenu = true }) {
                            Icon(
                                imageVector = Icons.Rounded.MoreVert,
                                contentDescription = "更多操作",
                            )
                        }
                        DropdownMenu(
                            expanded = showOverflowMenu,
                            onDismissRequest = { showOverflowMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = {
                                    Text(if (uiState.isIgnored) "取消忽略节点" else "忽略节点")
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (uiState.isIgnored) {
                                            Icons.Outlined.Visibility
                                        } else {
                                            Icons.Outlined.VisibilityOff
                                        },
                                        contentDescription = null,
                                    )
                                },
                                enabled = !uiState.isMutating,
                                onClick = {
                                    showOverflowMenu = false
                                    viewModel.toggleIgnore()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("刷新") },
                                onClick = {
                                    showOverflowMenu = false
                                    viewModel.refresh()
                                },
                            )
                        }
                    }
                },
                onDoubleTap = {
                    scope.launch {
                        listState.animateScrollToItem(0)
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (uiState.isLoggedIn) {
                        onCreateTopicInNode(nodeName)
                    } else {
                        onLoginClick()
                    }
                },
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = "在当前节点发帖",
                )
            }
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                uiState.isInitialLoading && uiState.topics.isEmpty() -> {
                    LoadingState(message = "正在加载节点...")
                }

                uiState.errorMessage != null && uiState.topics.isEmpty() -> {
                    ErrorState(
                        message = uiState.errorMessage.orEmpty(),
                        onRetry = { viewModel.load(nodeName = nodeName, initialPage = initialPage, force = true) },
                    )
                }

                else -> {
                    PullToRefreshBox(
                        isRefreshing = uiState.isRefreshing,
                        onRefresh = { viewModel.refresh() },
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp),
                        ) {
                            item(key = "node_header") {
                                NodeHeaderSection(
                                    nodeName = nodeName,
                                    nodeDetail = uiState.nodeDetail,
                                    totalTopics = uiState.totalTopics,
                                    isStarred = uiState.isStarred,
                                    isIgnored = uiState.isIgnored,
                                    isMutating = uiState.isMutating,
                                    onToggleStar = { viewModel.toggleStar() },
                                    onToggleIgnore = { viewModel.toggleIgnore() },
                                    onMemberClick = onMemberClick,
                                )
                            }

                            if (uiState.topics.isEmpty()) {
                                item(key = "node_empty") {
                                    EmptyState(
                                        message = "该节点暂无主题",
                                        actionLabel = "刷新",
                                        onAction = { viewModel.refresh() },
                                        modifier = Modifier.height(280.dp),
                                    )
                                }
                            } else {
                                items(
                                    items = uiState.topics,
                                    key = { it.id },
                                ) { topic ->
                                    TopicListItem(
                                        topic = topic,
                                        onClick = { onTopicClick(topic.id) },
                                        titleOverview = uiState.titleOverviewTwoLines,
                                        highlightCommentNum = uiState.highlightCommentCount,
                                        onAvatarClick = {
                                            if (topic.authorName.isNotBlank()) {
                                                onMemberClick(topic.authorName)
                                            }
                                        },
                                    )
                                }

                                item(key = "node_load_more") {
                                    LoadMoreFooter(
                                        isLoading = uiState.isLoadingMore,
                                        hasMore = uiState.hasMore,
                                        errorMessage = uiState.loadMoreErrorMessage,
                                        onRetry = { viewModel.loadMore() },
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

@Composable
private fun NodeHeaderSection(
    nodeName: String,
    nodeDetail: NodeDetail?,
    totalTopics: Int,
    isStarred: Boolean,
    isIgnored: Boolean,
    isMutating: Boolean,
    onToggleStar: () -> Unit,
    onToggleIgnore: () -> Unit,
    onMemberClick: (String) -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                UserAvatar(
                    avatarUrl = nodeDetail?.avatar.orEmpty(),
                    contentDescription = nodeDetail?.title?.ifBlank { nodeName } ?: nodeName,
                    size = 52.dp,
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = nodeDetail?.title?.ifBlank { nodeName } ?: nodeName,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "/go/$nodeName",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (totalTopics > 0) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            ) {
                                Text(
                                    text = "$totalTopics 主题",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                        val stars = nodeDetail?.starsCount ?: 0
                        if (stars > 0) {
                            Text(
                                text = "$stars 收藏",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            val summaryHtml = nodeDetail?.header.orEmpty().trim()
            if (summaryHtml.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                ReplyRichText(
                    html = summaryHtml,
                    onMemberClick = onMemberClick,
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (isStarred) {
                    FilledTonalButton(
                        onClick = onToggleStar,
                        enabled = !isMutating,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Star,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "已收藏")
                    }
                } else {
                    OutlinedButton(
                        onClick = onToggleStar,
                        enabled = !isMutating,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.StarBorder,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "收藏节点")
                    }
                }

                OutlinedButton(
                    onClick = onToggleIgnore,
                    enabled = !isMutating,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = if (isIgnored) {
                            Icons.Outlined.Visibility
                        } else {
                            Icons.Outlined.VisibilityOff
                        },
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = if (isIgnored) "取消忽略" else "忽略节点")
                }
            }
        }
    }
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}
