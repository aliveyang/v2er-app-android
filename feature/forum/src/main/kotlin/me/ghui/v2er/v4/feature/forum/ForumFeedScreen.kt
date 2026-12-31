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
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v4.core.data.HomeNavTab
import me.ghui.v2er.v4.core.forum.SiteId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumFeedScreen(
    isDarkTheme: Boolean,
    onToggleDarkMode: () -> Unit,
    onTopicClick: (siteId: SiteId, topicId: String) -> Unit,
    onTopicFloorClick: (siteId: SiteId, topicId: String, floor: Int?) -> Unit,
    onBoardClick: (siteId: SiteId, boardId: String, boardName: String) -> Unit,
    onMemberClick: (siteId: SiteId, username: String) -> Unit,
    onSearchClick: (siteId: SiteId) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoginClick: (siteId: SiteId) -> Unit,
    onSiteSettingsClick: (SiteId) -> Unit,
    onSettingsClick: () -> Unit,
    onFaqClick: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ForumFeedViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showSiteDropdown by remember { mutableStateOf(false) }

    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    val activeSiteName = state.activeSite?.displayName ?: "论坛"
    val activeForumSite = viewModel.activeForumSite()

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

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier.fillMaxSize(),
        drawerContent = {
            ForumDrawer(
                activeSiteId = state.activeSiteId,
                activeSiteName = activeSiteName,
                account = state.account,
                sites = state.sites,
                isDarkTheme = isDarkTheme,
                onSwitchSite = { siteId ->
                    scope.launch { drawerState.close() }
                    viewModel.switchSite(siteId)
                },
                onAccountClick = {
                    scope.launch { drawerState.close() }
                    val siteId = state.activeSiteId ?: return@ForumDrawer
                    val account = state.account
                    if (account != null && state.supportsMembers) {
                        onMemberClick(siteId, account.username)
                    } else if (account == null) {
                        onLoginClick(siteId)
                    }
                },
                onToggleDarkMode = onToggleDarkMode,
                onOpenActiveSiteSettings = { siteId ->
                    scope.launch { drawerState.close() }
                    onSiteSettingsClick(siteId)
                },
                onOpenSettings = {
                    scope.launch { drawerState.close() }
                    onSettingsClick()
                },
                onOpenFaq = {
                    scope.launch { drawerState.close() }
                    onFaqClick()
                },
            )
        },
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                V2erTopBar(
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = "打开菜单",
                            )
                        }
                    },
                    title = {
                        Box {
                            Row(
                                modifier = Modifier
                                    .clickable(enabled = state.sites.size > 1) {
                                        showSiteDropdown = true
                                    }
                                    .padding(vertical = 4.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (state.selectedBottomTab == HomeNavTab.FEED) {
                                        activeSiteName
                                    } else {
                                        "$activeSiteName · ${state.selectedBottomTab.label}"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (state.sites.size > 1) {
                                    Icon(
                                        imageVector = Icons.Rounded.ArrowDropDown,
                                        contentDescription = "切换站点",
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                            DropdownMenu(
                                expanded = showSiteDropdown,
                                onDismissRequest = { showSiteDropdown = false },
                            ) {
                                state.sites.forEach { option ->
                                    val isActive = option.descriptor.id == state.activeSiteId
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    text = option.descriptor.displayName,
                                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                                )
                                                Text(
                                                    text = option.account?.let {
                                                        "已登录 · ${it.displayName.ifBlank { it.username }}"
                                                    } ?: "未登录",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        trailingIcon = if (isActive) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            showSiteDropdown = false
                                            viewModel.switchSite(option.descriptor.id)
                                        },
                                    )
                                }
                            }
                        }
                    },
                    actions = {
                        val siteId = state.activeSiteId
                        if (siteId != null && state.supportsSearch) {
                            IconButton(onClick = { onSearchClick(siteId) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "搜索",
                                )
                            }
                        }
                    },
                )
            },
            bottomBar = {
                if (state.bottomTabs.size > 1) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                    ) {
                        state.bottomTabs.forEach { tab ->
                            val selected = tab == state.selectedBottomTab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectBottomTab(tab) },
                                icon = {
                                    val iconVector = when (tab) {
                                        HomeNavTab.FEED -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
                                        HomeNavTab.BOARDS -> if (selected) Icons.Rounded.Explore else Icons.Outlined.Explore
                                        HomeNavTab.NOTIFICATIONS -> if (selected) Icons.Rounded.Notifications else Icons.Outlined.Notifications
                                        HomeNavTab.BOOKMARKS -> if (selected) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder
                                        HomeNavTab.PROFILE -> if (selected) Icons.Rounded.Person else Icons.Outlined.PersonOutline
                                    }
                                    if (tab == HomeNavTab.NOTIFICATIONS && state.unreadNotificationCount > 0) {
                                        BadgedBox(
                                            badge = {
                                                Badge {
                                                    val badgeText = if (state.unreadNotificationCount > 99) {
                                                        "99+"
                                                    } else {
                                                        state.unreadNotificationCount.toString()
                                                    }
                                                    Text(badgeText)
                                                }
                                            },
                                        ) {
                                            Icon(iconVector, contentDescription = tab.label)
                                        }
                                    } else {
                                        Icon(iconVector, contentDescription = tab.label)
                                    }
                                },
                                label = { Text(text = tab.label, maxLines = 1) },
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                when (state.selectedBottomTab) {
                    HomeNavTab.FEED -> {
                        FeedTabContent(
                            state = state,
                            onSelectTab = viewModel::selectTab,
                            onRefresh = viewModel::refresh,
                            onLoadMore = viewModel::loadMore,
                            onTopicClick = { siteId, topicId ->
                                viewModel.markTopicRead(topicId)
                                onTopicClick(siteId, topicId)
                            },
                            onMemberClick = onMemberClick,
                            onBoardClick = onBoardClick,
                        )
                    }

                    HomeNavTab.BOARDS -> {
                        ForumBoardsPane(
                            site = activeForumSite,
                            challengeBridge = viewModel.activeChallengeBridge,
                            onBoardClick = { siteId, board ->
                                onBoardClick(siteId, board.id, board.name)
                            },
                        )
                    }

                    HomeNavTab.NOTIFICATIONS -> {
                        ForumNotificationsPane(
                            site = activeForumSite,
                            account = state.account,
                            challengeBridge = viewModel.activeChallengeBridge,
                            onUnreadCountChanged = viewModel::updateUnreadCount,
                            onOpenTopic = onTopicFloorClick,
                            onOpenUrl = onOpenUrl,
                            onLoginClick = onLoginClick,
                        )
                    }

                    HomeNavTab.BOOKMARKS -> {
                        ForumBookmarksPane(
                            site = activeForumSite,
                            account = state.account,
                            readTopicIds = state.readTopicIds,
                            challengeBridge = viewModel.activeChallengeBridge,
                            onTopicClick = { siteId, topicId ->
                                viewModel.markTopicRead(topicId)
                                onTopicClick(siteId, topicId)
                            },
                            onAuthorClick = if (state.supportsMembers) onMemberClick else null,
                            onBoardClick = onBoardClick,
                            onLoginClick = onLoginClick,
                        )
                    }

                    HomeNavTab.PROFILE -> {
                        ForumProfilePane(
                            site = state.activeSite,
                            account = state.account,
                            supportsMembers = state.supportsMembers,
                            onLoginClick = onLoginClick,
                            onOpenMember = onMemberClick,
                            onOpenSiteSettings = onSiteSettingsClick,
                            onOpenSettings = onSettingsClick,
                            onLogout = viewModel::logoutActiveSite,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedTabContent(
    state: ForumFeedViewModel.UiState,
    onSelectTab: (String) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onTopicClick: (SiteId, String) -> Unit,
    onMemberClick: (SiteId, String) -> Unit,
    onBoardClick: (SiteId, String, String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (state.tabs.isNotEmpty()) {
            val selectedIndex = state.tabs
                .indexOfFirst { it.id == state.selectedTabId }
                .coerceAtLeast(0)
            ScrollableTabRow(
                selectedTabIndex = selectedIndex,
                edgePadding = 12.dp,
                containerColor = MaterialTheme.colorScheme.surface,
                divider = {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                },
            ) {
                state.tabs.forEachIndexed { index, tab ->
                    Tab(
                        selected = index == selectedIndex,
                        onClick = { onSelectTab(tab.id) },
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
            onRefresh = onRefresh,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
        ) {
            when {
                state.isLoading && state.topics.isEmpty() -> ForumListSkeleton()
                state.errorMessage != null && state.topics.isEmpty() -> {
                    ForumErrorState(
                        message = state.errorMessage.orEmpty(),
                        onRetry = onRefresh,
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
                                onLoadMore()
                            }
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 8.dp),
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
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant,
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
                                        state.nextCursor != null -> TextButton(onClick = onLoadMore) {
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
