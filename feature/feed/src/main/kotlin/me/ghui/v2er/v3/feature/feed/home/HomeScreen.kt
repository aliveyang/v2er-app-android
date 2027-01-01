package me.ghui.v2er.v3.feature.feed.home

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bookmark
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.model.XnaItem
import me.ghui.v2er.v3.core.ui.component.EmptyState
import me.ghui.v2er.v3.core.ui.component.ErrorState
import me.ghui.v2er.v3.core.ui.component.LoadMoreFooter
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.TopicListItem
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.component.V2erTopBar

/** Saves each News tab's scroll position so Navigation restores it on back. */
private val NewsListStateMapSaver: Saver<MutableMap<HomeTab, LazyListState>, Any> = Saver(
    save = { states ->
        states.entries
            .filter { it.value.firstVisibleItemIndex > 0 || it.value.firstVisibleItemScrollOffset > 0 }
            .associate { entry ->
                entry.key.tabKey to listOf(
                    entry.value.firstVisibleItemIndex,
                    entry.value.firstVisibleItemScrollOffset,
                )
            }
            .toMutableMap()
    },
    restore = { restored ->
        @Suppress("UNCHECKED_CAST")
        (restored as Map<String, List<Int>>).mapNotNull { (tabKey, value) ->
            if (value.size < 2) return@mapNotNull null
            val tab = HomeTab.entries.firstOrNull { it.tabKey == tabKey } ?: return@mapNotNull null
            tab to LazyListState(firstVisibleItemIndex = value[0], firstVisibleItemScrollOffset = value[1])
        }.toMap().toMutableMap()
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    notificationsContent: @Composable () -> Unit,
    onTopicClick: (String) -> Unit,
    onNodeClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    onSearchClick: () -> Unit,
    onLoginClick: () -> Unit,
    onDailyHotClick: () -> Unit,
    onSpecialCareClick: () -> Unit,
    onStarClick: (Int) -> Unit,
    onCreateTopicClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onFaqClick: () -> Unit,
    onVshareClick: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // Keep each News tab's scroll position during navigation; rememberSaveable so
    // Navigation's SaveableStateHolder restores the position when Home is re-composed
    // after the user pops back from a topic page.
    val newsListStates = rememberSaveable(
        saver = NewsListStateMapSaver,
        init = {
            mutableMapOf<HomeTab, LazyListState>().apply {
                getOrPut(uiState.newsState.selectedTab) { LazyListState() }
            }
        },
    )
    val activeNewsListState = newsListStates.getOrPut(uiState.newsState.selectedTab) {
        LazyListState()
    }
    val xnaListState = rememberLazyListState()
    val nodesNavListState = rememberLazyListState()
    val starTopicsListState = rememberLazyListState()
    val starNodesGridState = rememberLazyGridState()

    val scrollBehavior = if (uiState.settings.scrollToCollapseTopBar) {
        TopAppBarDefaults.enterAlwaysScrollBehavior()
    } else {
        TopAppBarDefaults.pinnedScrollBehavior()
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    fun scrollActiveListToTop() {
        scope.launch {
            when (uiState.selectedBottomTab) {
                HomeBottomTab.NEWS -> activeNewsListState.animateScrollToItem(0)
                HomeBottomTab.MESSAGES -> Unit
                HomeBottomTab.DISCOVER -> {
                    if (uiState.discoverState.subTab == 0) {
                        xnaListState.animateScrollToItem(0)
                    } else {
                        nodesNavListState.animateScrollToItem(0)
                    }
                }
                HomeBottomTab.STAR -> {
                    if (uiState.starState.subTab == 0) {
                        starTopicsListState.animateScrollToItem(0)
                    } else {
                        starNodesGridState.animateScrollToItem(0)
                    }
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        modifier = modifier,
        drawerContent = {
            HomeDrawerContent(
                uiState = uiState,
                onCloseDrawer = { scope.launch { drawerState.close() } },
                onLoginClick = onLoginClick,
                onMemberClick = onMemberClick,
                onLogoutConfirm = viewModel::logout,
                onCheckInClick = { viewModel.performCheckIn(isAuto = false) },
                onDailyHotClick = onDailyHotClick,
                onSpecialCareClick = onSpecialCareClick,
                onStarClick = onStarClick,
                onCreateTopicClick = onCreateTopicClick,
                onSettingsClick = onSettingsClick,
                onFaqClick = onFaqClick,
                onVshareClick = onVshareClick,
                onToggleDarkMode = viewModel::toggleDarkMode,
            )
        },
    ) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                HomeTopBar(
                    selectedBottomTab = uiState.selectedBottomTab,
                    selectedHomeTab = uiState.newsState.selectedTab,
                    onMenuClick = { scope.launch { drawerState.open() } },
                    onHomeTabSelected = { tab ->
                        if (tab == uiState.newsState.selectedTab) {
                            scope.launch { activeNewsListState.animateScrollToItem(0) }
                        } else {
                            viewModel.selectHomeTab(tab)
                        }
                    },
                    onSearchClick = onSearchClick,
                    onDoubleTap = ::scrollActiveListToTop,
                    scrollBehavior = scrollBehavior,
                )
            },
            bottomBar = {
                HomeBottomBar(
                    selectedTab = uiState.selectedBottomTab,
                    unreadCount = uiState.unreadCount,
                    onTabSelected = { tab ->
                        if (tab == uiState.selectedBottomTab) {
                            scrollActiveListToTop()
                        } else {
                            viewModel.selectBottomTab(tab)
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
                when (uiState.selectedBottomTab) {
                    HomeBottomTab.NEWS -> {
                        NewsTabContent(
                            state = uiState.newsState,
                            listState = activeNewsListState,
                            readTopicIds = uiState.readTopicIds,
                            titleOverview = uiState.settings.titleOverviewTwoLines,
                            highlightCommentNum = uiState.settings.highlightCommentCount,
                            onRefresh = viewModel::refreshNews,
                            onLoadMore = viewModel::loadMoreNews,
                            onTopicClick = onTopicClick,
                            onNodeClick = onNodeClick,
                            onMemberClick = onMemberClick,
                        )
                    }
                    HomeBottomTab.MESSAGES -> {
                        notificationsContent()
                    }
                    HomeBottomTab.DISCOVER -> {
                        DiscoverTabContent(
                            state = uiState.discoverState,
                            xnaListState = xnaListState,
                            nodesNavListState = nodesNavListState,
                            onSelectSubTab = viewModel::selectDiscoverSubTab,
                            onRefreshXna = viewModel::refreshXna,
                            onLoadMoreXna = viewModel::loadMoreXna,
                            onRefreshNodesNav = viewModel::refreshNodesNav,
                            onOpenUrl = onOpenUrl,
                            onNodeClick = onNodeClick,
                        )
                    }
                    HomeBottomTab.STAR -> {
                        if (!uiState.isLoggedIn) {
                            EmptyState(
                                message = "登录后查看收藏的主题与节点",
                                actionLabel = "去登录",
                                onAction = onLoginClick,
                            )
                        } else {
                            StarTabContent(
                                state = uiState.starState,
                                topicsListState = starTopicsListState,
                                nodesGridState = starNodesGridState,
                                titleOverview = uiState.settings.titleOverviewTwoLines,
                                highlightCommentNum = uiState.settings.highlightCommentCount,
                                onSelectSubTab = viewModel::selectStarSubTab,
                                onRefreshTopics = viewModel::refreshStarredTopics,
                                onLoadMoreTopics = viewModel::loadMoreStarredTopics,
                                onRefreshNodes = viewModel::refreshStarredNodes,
                                onTopicClick = onTopicClick,
                                onNodeClick = onNodeClick,
                                onMemberClick = onMemberClick,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTopBar(
    selectedBottomTab: HomeBottomTab,
    selectedHomeTab: HomeTab,
    onMenuClick: () -> Unit,
    onHomeTabSelected: (HomeTab) -> Unit,
    onSearchClick: () -> Unit,
    onDoubleTap: () -> Unit,
    scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior,
) {
    var tabMenuExpanded by remember { mutableStateOf(false) }

    V2erTopBar(
        title = {
            if (selectedBottomTab == HomeBottomTab.NEWS) {
                Box {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { tabMenuExpanded = true }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = selectedHomeTab.displayName,
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Icon(
                            imageVector = Icons.Rounded.ArrowDropDown,
                            contentDescription = "切换分类",
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = tabMenuExpanded,
                        onDismissRequest = { tabMenuExpanded = false },
                    ) {
                        HomeTab.entries.forEach { tab ->
                            val isSelected = tab == selectedHomeTab
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = tab.displayName,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                },
                                trailingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                } else {
                                    null
                                },
                                onClick = {
                                    tabMenuExpanded = false
                                    onHomeTabSelected(tab)
                                },
                            )
                        }
                    }
                }
            } else {
                Text(
                    text = selectedBottomTab.label,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onMenuClick) {
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "打开菜单",
                )
            }
        },
        actions = {
            IconButton(onClick = onSearchClick) {
                Icon(
                    imageVector = Icons.Rounded.Search,
                    contentDescription = "搜索",
                )
            }
        },
        scrollBehavior = scrollBehavior,
        onDoubleTap = onDoubleTap,
    )
}

@Composable
private fun HomeBottomBar(
    selectedTab: HomeBottomTab,
    unreadCount: Int,
    onTabSelected: (HomeBottomTab) -> Unit,
) {
    NavigationBar {
        HomeBottomTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            NavigationBarItem(
                selected = selected,
                onClick = { onTabSelected(tab) },
                label = { Text(text = tab.label) },
                icon = {
                    val iconVector = when (tab) {
                        HomeBottomTab.NEWS -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
                        HomeBottomTab.MESSAGES -> if (selected) Icons.Rounded.Notifications else Icons.Outlined.Notifications
                        HomeBottomTab.DISCOVER -> if (selected) Icons.Rounded.Explore else Icons.Outlined.Explore
                        HomeBottomTab.STAR -> if (selected) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder
                    }
                    if (tab == HomeBottomTab.MESSAGES && unreadCount > 0) {
                        BadgedBox(
                            badge = {
                                Badge {
                                    Text(
                                        text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                    )
                                }
                            },
                        ) {
                            Icon(imageVector = iconVector, contentDescription = tab.label)
                        }
                    } else {
                        Icon(imageVector = iconVector, contentDescription = tab.label)
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsTabContent(
    state: NewsTabState,
    listState: LazyListState,
    readTopicIds: Set<String>,
    titleOverview: Boolean,
    highlightCommentNum: Boolean,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onTopicClick: (String) -> Unit,
    onNodeClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
) {
    TopicFeedListContent(
        items = state.items,
        listState = listState,
        isLoading = state.isLoading,
        isRefreshing = state.isRefreshing,
        isLoadingMore = state.isLoadingMore,
        hasMore = state.hasMore,
        errorMessage = state.errorMessage,
        loadMoreError = state.loadMoreError,
        titleOverview = titleOverview,
        highlightCommentNum = highlightCommentNum,
        emptyMessage = "暂无主题",
        onRefresh = onRefresh,
        onLoadMore = onLoadMore,
        onTopicClick = onTopicClick,
        onNodeClick = onNodeClick,
        onMemberClick = onMemberClick,
        readTopicIds = readTopicIds,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoverTabContent(
    state: DiscoverTabState,
    xnaListState: LazyListState,
    nodesNavListState: LazyListState,
    onSelectSubTab: (Int) -> Unit,
    onRefreshXna: () -> Unit,
    onLoadMoreXna: () -> Unit,
    onRefreshNodesNav: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onNodeClick: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = state.subTab) {
            Tab(
                selected = state.subTab == 0,
                onClick = { onSelectSubTab(0) },
                text = { Text(text = "VXNA") },
            )
            Tab(
                selected = state.subTab == 1,
                onClick = { onSelectSubTab(1) },
                text = { Text(text = "节点导航") },
            )
        }

        if (state.subTab == 0) {
            XnaListContent(
                state = state,
                listState = xnaListState,
                onRefresh = onRefreshXna,
                onLoadMore = onLoadMoreXna,
                onOpenUrl = onOpenUrl,
            )
        } else {
            NodesNavContent(
                groups = state.nodeNavGroups,
                listState = nodesNavListState,
                isLoading = state.nodeNavLoading,
                isRefreshing = state.nodeNavRefreshing,
                errorMessage = state.nodeNavError,
                onRefresh = onRefreshNodesNav,
                onNodeClick = onNodeClick,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun XnaListContent(
    state: DiscoverTabState,
    listState: LazyListState,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val shouldLoadMore by remember(listState, state.xnaItems.size, state.xnaHasMore, state.xnaLoadingMore) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4 && state.xnaHasMore && !state.xnaLoadingMore
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }

    when {
        state.xnaLoading && state.xnaItems.isEmpty() -> LoadingState()
        state.xnaError != null && state.xnaItems.isEmpty() -> ErrorState(
            message = state.xnaError,
            onRetry = onRefresh,
        )
        state.xnaItems.isEmpty() -> EmptyState(
            message = "暂无 VXNA 内容",
            actionLabel = "刷新",
            onAction = onRefresh,
        )
        else -> {
            PullToRefreshBox(
                isRefreshing = state.xnaRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        items = state.xnaItems,
                        key = { "${it.link}_${it.title}" },
                    ) { item ->
                        XnaListItem(
                            item = item,
                            onClick = { onOpenUrl(item.link) },
                        )
                    }
                    item(key = "xna_footer") {
                        LoadMoreFooter(
                            isLoading = state.xnaLoadingMore,
                            hasMore = state.xnaHasMore,
                            errorMessage = state.xnaLoadMoreError,
                            onRetry = onLoadMore,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun XnaListItem(
    item: XnaItem,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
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
                    avatarUrl = item.avatar,
                    contentDescription = item.author.ifBlank { item.source },
                    size = 32.dp,
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.author.ifBlank { item.source.ifBlank { "VXNA" } },
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        item.source.takeIf { it.isNotBlank() && it != item.author },
                        item.time.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun NodesNavContent(
    groups: List<NodeNavGroup>,
    listState: LazyListState,
    isLoading: Boolean,
    isRefreshing: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onNodeClick: (String) -> Unit,
) {
    when {
        isLoading && groups.isEmpty() -> LoadingState()
        errorMessage != null && groups.isEmpty() -> ErrorState(
            message = errorMessage,
            onRetry = onRefresh,
        )
        groups.isEmpty() -> EmptyState(
            message = "暂无节点导航",
            actionLabel = "刷新",
            onAction = onRefresh,
        )
        else -> {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        items = groups,
                        key = { it.category },
                    ) { group ->
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = group.category,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(bottom = 8.dp),
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                group.nodes.forEach { node ->
                                    SuggestionChip(
                                        onClick = { onNodeClick(node.name) },
                                        label = {
                                            Text(
                                                text = node.title.ifBlank { node.name },
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                        },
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StarTabContent(
    state: StarTabState,
    topicsListState: LazyListState,
    nodesGridState: LazyGridState,
    titleOverview: Boolean,
    highlightCommentNum: Boolean,
    onSelectSubTab: (Int) -> Unit,
    onRefreshTopics: () -> Unit,
    onLoadMoreTopics: () -> Unit,
    onRefreshNodes: () -> Unit,
    onTopicClick: (String) -> Unit,
    onNodeClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = state.subTab) {
            Tab(
                selected = state.subTab == 0,
                onClick = { onSelectSubTab(0) },
                text = { Text(text = "收藏主题") },
            )
            Tab(
                selected = state.subTab == 1,
                onClick = { onSelectSubTab(1) },
                text = { Text(text = "收藏节点") },
            )
        }

        if (state.subTab == 0) {
            TopicFeedListContent(
                items = state.topics,
                listState = topicsListState,
                isLoading = state.topicsLoading,
                isRefreshing = state.topicsRefreshing,
                isLoadingMore = state.topicsLoadingMore,
                hasMore = state.topicsHasMore,
                errorMessage = state.topicsError,
                loadMoreError = state.topicsLoadMoreError,
                titleOverview = titleOverview,
                highlightCommentNum = highlightCommentNum,
                emptyMessage = "还没有收藏的主题",
                onRefresh = onRefreshTopics,
                onLoadMore = onLoadMoreTopics,
                onTopicClick = onTopicClick,
                onNodeClick = onNodeClick,
                onMemberClick = onMemberClick,
            )
        } else {
            StarredNodesGridContent(
                nodes = state.nodes,
                gridState = nodesGridState,
                isLoading = state.nodesLoading,
                isRefreshing = state.nodesRefreshing,
                errorMessage = state.nodesError,
                onRefresh = onRefreshNodes,
                onNodeClick = onNodeClick,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicFeedListContent(
    items: List<TopicSummary>,
    listState: LazyListState,
    isLoading: Boolean,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    hasMore: Boolean,
    errorMessage: String?,
    loadMoreError: String?,
    titleOverview: Boolean,
    highlightCommentNum: Boolean,
    emptyMessage: String,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onTopicClick: (String) -> Unit,
    onNodeClick: (String) -> Unit,
    onMemberClick: (String) -> Unit,
    readTopicIds: Set<String> = emptySet(),
    showFooter: Boolean = true,
) {
    val shouldLoadMore by remember(listState, items.size, hasMore, isLoadingMore) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4 && hasMore && !isLoadingMore
        }
    }

    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) {
            onLoadMore()
        }
    }

    when {
        isLoading && items.isEmpty() -> me.ghui.v2er.v3.core.ui.component.TopicListSkeleton()
        errorMessage != null && items.isEmpty() -> ErrorState(
            message = errorMessage,
            onRetry = onRefresh,
        )
        items.isEmpty() -> EmptyState(
            message = emptyMessage,
            actionLabel = "刷新",
            onAction = onRefresh,
        )
        else -> {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        items = items,
                        key = { it.id },
                        contentType = { "topic_summary" },
                    ) { topic ->
                        TopicListItem(
                            topic = topic,
                            titleOverview = titleOverview,
                            highlightCommentNum = highlightCommentNum,
                            isRead = topic.id in readTopicIds,
                            onClick = { onTopicClick(topic.id) },
                            onAvatarClick = if (topic.authorName.isNotBlank()) {
                                { onMemberClick(topic.authorName) }
                            } else {
                                null
                            },
                            onNodeClick = if (topic.nodeName.isNotBlank()) {
                                { onNodeClick(topic.nodeName) }
                            } else {
                                null
                            },
                        )
                    }
                    if (showFooter) {
                        item(key = "topic_footer", contentType = "load_more_footer") {
                            LoadMoreFooter(
                                isLoading = isLoadingMore,
                                hasMore = hasMore,
                                errorMessage = loadMoreError,
                                onRetry = onLoadMore,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StarredNodesGridContent(
    nodes: List<StarredNodeItem>,
    gridState: LazyGridState,
    isLoading: Boolean,
    isRefreshing: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onNodeClick: (String) -> Unit,
) {
    when {
        isLoading && nodes.isEmpty() -> LoadingState()
        errorMessage != null && nodes.isEmpty() -> ErrorState(
            message = errorMessage,
            onRetry = onRefresh,
        )
        nodes.isEmpty() -> EmptyState(
            message = "还没有收藏的节点",
            actionLabel = "刷新",
            onAction = onRefresh,
        )
        else -> {
            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    state = gridState,
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        items = nodes,
                        key = { it.name },
                    ) { node ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            tonalElevation = 1.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onNodeClick(node.name) },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.padding(12.dp),
                            ) {
                                UserAvatar(
                                    avatarUrl = node.avatar,
                                    contentDescription = node.title.ifBlank { node.name },
                                    size = 36.dp,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = node.title.ifBlank { node.name },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Medium,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (node.topicCount > 0) {
                                        Text(
                                            text = "${node.topicCount} 主题",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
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
