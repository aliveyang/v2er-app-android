package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.ghui.v2er.v4.core.forum.SiteId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumFeedScreen(
    onTopicClick: (siteId: SiteId, topicId: String) -> Unit,
    onBoardsClick: (siteId: SiteId) -> Unit,
    onBoardClick: (siteId: SiteId, boardId: String, boardName: String) -> Unit,
    onMemberClick: (siteId: SiteId, username: String) -> Unit,
    onSearchClick: (siteId: SiteId) -> Unit,
    onNotificationsClick: (siteId: SiteId) -> Unit,
    onLoginClick: (siteId: SiteId) -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForumFeedViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showSiteSheet by remember { mutableStateOf(false) }
    var showAccountMenu by remember { mutableStateOf(false) }

    LaunchedEffect(state.notice) {
        val notice = state.notice ?: return@LaunchedEffect
        val result = snackbarHostState.showSnackbar(
            message = notice.message,
            actionLabel = "去登录".takeIf { notice.requireLogin },
        )
        viewModel.consumeNotice()
        if (result == SnackbarResult.ActionPerformed) {
            (notice.actionSiteId ?: state.activeSiteId)?.let(onLoginClick)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    TextButton(
                        onClick = { showSiteSheet = true },
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) {
                        Text(
                            text = state.activeSite?.displayName ?: "论坛",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Icon(
                            imageVector = Icons.Outlined.ArrowDropDown,
                            contentDescription = "切换站点",
                            modifier = Modifier.size(20.dp),
                        )
                    }
                },
                actions = {
                    val activeSite = state.activeSite
                    val siteId = state.activeSiteId
                    if (activeSite != null && siteId != null) {
                        if (state.supportsSearch) {
                            IconButton(onClick = { onSearchClick(siteId) }) {
                                Icon(Icons.Outlined.Search, contentDescription = "搜索")
                            }
                        }
                        if (state.supportsNotifications) {
                            IconButton(onClick = { onNotificationsClick(siteId) }) {
                                Icon(Icons.Outlined.Notifications, contentDescription = "通知")
                            }
                        }
                        IconButton(onClick = { onBoardsClick(siteId) }) {
                            Icon(Icons.Outlined.GridView, contentDescription = "版块")
                        }
                        Box {
                            IconButton(
                                onClick = {
                                    if (state.account != null) {
                                        showAccountMenu = true
                                    } else {
                                        onLoginClick(siteId)
                                    }
                                },
                            ) {
                                Icon(Icons.Outlined.AccountCircle, contentDescription = "账号")
                            }
                            DropdownMenu(
                                expanded = showAccountMenu,
                                onDismissRequest = { showAccountMenu = false },
                            ) {
                                state.account?.let { account ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    text = account.displayName.ifBlank { account.username },
                                                    style = MaterialTheme.typography.bodyMedium,
                                                )
                                                Text(
                                                    text = "@${account.username}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        onClick = {
                                            showAccountMenu = false
                                            if (state.supportsMembers) {
                                                state.activeSiteId?.let { activeId ->
                                                    onMemberClick(activeId, account.username)
                                                }
                                            }
                                        },
                                    )
                                    HorizontalDivider()
                                }
                                DropdownMenuItem(
                                    text = { Text("退出登录") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Logout, contentDescription = null)
                                    },
                                    onClick = {
                                        showAccountMenu = false
                                        viewModel.logoutActiveSite()
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = onSettingsClick) {
                        Icon(Icons.Outlined.Settings, contentDescription = "设置")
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
            if (state.tabs.isNotEmpty()) {
                val selectedIndex = state.tabs
                    .indexOfFirst { it.id == state.selectedTabId }
                    .coerceAtLeast(0)
                ScrollableTabRow(
                    selectedTabIndex = selectedIndex,
                    edgePadding = 8.dp,
                    containerColor = MaterialTheme.colorScheme.surface,
                ) {
                    state.tabs.forEachIndexed { index, tab ->
                        Tab(
                            selected = index == selectedIndex,
                            onClick = { viewModel.selectTab(tab.id) },
                            text = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    if (tab.requiresAuth && state.account == null) {
                                        Icon(
                                            imageVector = Icons.Outlined.Lock,
                                            contentDescription = "需要登录",
                                            modifier = Modifier.size(12.dp),
                                        )
                                    }
                                    Text(text = tab.title, maxLines = 1)
                                }
                            },
                        )
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = viewModel::refresh,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when {
                    state.isLoading && state.topics.isEmpty() -> ForumLoading()
                    state.errorMessage != null && state.topics.isEmpty() -> {
                        ForumErrorState(
                            message = state.errorMessage.orEmpty(),
                            onRetry = viewModel::refresh,
                        )
                    }
                    state.topics.isEmpty() && state.loaded -> {
                        ForumEmptyState(message = "暂无内容")
                    }
                    else -> {
                        key(state.activeSiteId, state.selectedTabId) {
                            val listState = rememberLazyListState()
                            val topicsCount = state.topics.size
                            val shouldLoadMore by remember(topicsCount, listState) {
                                derivedStateOf {
                                    val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                                    topicsCount > 0 && lastVisible >= topicsCount - 2
                                }
                            }
                            LaunchedEffect(shouldLoadMore, state.nextCursor, topicsCount) {
                                if (shouldLoadMore && state.nextCursor != null) {
                                    viewModel.loadMore()
                                }
                            }
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(
                                    count = state.topics.size,
                                    key = { index -> "${state.topics[index].id}-$index" },
                                ) { index ->
                                    val card = state.topics[index]
                                    TopicCardItem(
                                        card = card,
                                        isRead = card.id in state.readTopicIds,
                                        supportsTags = state.activeSite?.capabilities?.supportsTags == true,
                                        onClick = {
                                            viewModel.markTopicRead(card.id)
                                            state.activeSiteId?.let { siteId ->
                                                onTopicClick(siteId, card.id)
                                            }
                                        },
                                        onAuthorClick = if (state.supportsMembers) {
                                            {
                                                state.activeSiteId?.let { siteId ->
                                                    onMemberClick(siteId, card.author.username.ifBlank { card.author.id })
                                                }
                                            }
                                        } else {
                                            null
                                        },
                                        onBoardClick = card.board?.let { board ->
                                            {
                                                state.activeSiteId?.let { siteId ->
                                                    onBoardClick(siteId, board.id, board.name)
                                                }
                                            }
                                        },
                                    )
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                    )
                                }

                                item(key = "feed_footer") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        when {
                                            state.isLoadingMore -> CircularProgressIndicator(strokeWidth = 2.dp)
                                            state.nextCursor != null -> TextButton(onClick = viewModel::loadMore) {
                                                Text("加载更多")
                                            }
                                            state.topics.isNotEmpty() -> Text(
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

    if (showSiteSheet) {
        ModalBottomSheet(onDismissRequest = { showSiteSheet = false }) {
            Column(modifier = Modifier.padding(bottom = 24.dp)) {
                Text(
                    text = "选择站点",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                )
                state.sites.forEach { option ->
                    val isActive = option.descriptor.id == state.activeSiteId
                    ListItem(
                        headlineContent = {
                            Text(
                                text = option.descriptor.displayName,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        supportingContent = {
                            Text(
                                text = option.account?.let { account ->
                                    "已登录：${account.displayName.ifBlank { account.username }}"
                                } ?: "未登录",
                            )
                        },
                        leadingContent = {
                            Box(
                                modifier = Modifier.size(36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = option.descriptor.displayName.take(1).uppercase(),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        },
                        trailingContent = if (isActive) {
                            {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = "当前站点",
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .clickable {
                                showSiteSheet = false
                                viewModel.switchSite(option.descriptor.id)
                            }
                            .padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }
}
