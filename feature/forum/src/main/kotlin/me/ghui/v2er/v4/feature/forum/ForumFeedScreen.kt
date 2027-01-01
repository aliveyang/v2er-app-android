package me.ghui.v2er.v4.feature.forum

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v4.core.data.HomeNavTab
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.SiteId

internal val CompactBottomBarContentHeight = 54.dp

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

    val activeSiteName = state.activeSite?.displayName ?: "论坛"
    val activeForumSite = viewModel.activeForumSite()

    // 顶栏 + 频道 Tab 一体叠层平移折叠与紧凑底栏随滚自动隐藏：
    // - chromeScrollConnection 挂在各子 LazyColumn 上，完全隔离 PullToRefreshBox 下拉/取消消费
    // - 同步更新 mutableFloatStateOf 消除协程竞态，仅在 fling 吸合 / 回顶时做平滑动画
    // - 列表处于顶部附近时强制展开顶栏与底栏，杜绝顶部露出空白或半截悬停
    val density = LocalDensity.current
    val hideThresholdPx = with(density) { 28.dp.toPx() }
    val showThresholdPx = with(density) { 12.dp.toPx() }
    var headerHeightPx by rememberSaveable { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }
    var snapJob by remember { mutableStateOf<Job?>(null) }
    var bottomBarVisible by remember { mutableStateOf(true) }
    var verticalScrollAccumulator by remember { mutableFloatStateOf(0f) }
    var scrollToTopSignal by remember { mutableIntStateOf(0) }
    var isCurrentListNearTop by remember { mutableStateOf(true) }
    val paneStateHolder = rememberSaveableStateHolder()

    val allowChromeCollapse = when (state.selectedBottomTab) {
        HomeNavTab.PROFILE -> false
        HomeNavTab.FEED -> state.topics.isNotEmpty() && !state.isLoading && state.errorMessage == null
        else -> true
    }

    fun animateHeaderTo(target: Float) {
        snapJob?.cancel()
        val start = headerOffsetPx
        if (start == target) return
        snapJob = scope.launch {
            animate(
                initialValue = start,
                targetValue = target,
                animationSpec = tween(160),
            ) { value, _ ->
                headerOffsetPx = value
            }
        }
    }

    LaunchedEffect(state.selectedBottomTab, state.activeSiteId, state.selectedTabId, allowChromeCollapse) {
        snapJob?.cancel()
        headerOffsetPx = 0f
        bottomBarVisible = true
        verticalScrollAccumulator = 0f
        isCurrentListNearTop = true
    }

    LaunchedEffect(isCurrentListNearTop) {
        if (isCurrentListNearTop) {
            if (headerOffsetPx < 0f) {
                animateHeaderTo(0f)
            }
            bottomBarVisible = true
            verticalScrollAccumulator = 0f
        }
    }

    val listChromeScrollConnection = remember(allowChromeCollapse, hideThresholdPx, showThresholdPx) {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (!allowChromeCollapse) return Offset.Zero
                val dy = consumed.y
                if (dy == 0f) return Offset.Zero

                snapJob?.cancel()

                if ((dy < 0f && verticalScrollAccumulator > 0f) || (dy > 0f && verticalScrollAccumulator < 0f)) {
                    verticalScrollAccumulator = 0f
                }
                verticalScrollAccumulator += dy
                if (verticalScrollAccumulator < -hideThresholdPx && bottomBarVisible && !isCurrentListNearTop) {
                    bottomBarVisible = false
                    verticalScrollAccumulator = 0f
                } else if (verticalScrollAccumulator > showThresholdPx && !bottomBarVisible) {
                    bottomBarVisible = true
                    verticalScrollAccumulator = 0f
                }

                if (headerHeightPx > 0f) {
                    val nextOffset = (headerOffsetPx + dy).coerceIn(-headerHeightPx, 0f)
                    headerOffsetPx = if (isCurrentListNearTop && dy < 0f) {
                        headerOffsetPx
                    } else {
                        nextOffset
                    }
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (!allowChromeCollapse || headerHeightPx <= 0f) return Velocity.Zero
                val current = headerOffsetPx
                if (isCurrentListNearTop) {
                    if (current < 0f) animateHeaderTo(0f)
                    bottomBarVisible = true
                } else if (current < 0f && current > -headerHeightPx) {
                    val snapTarget = if (current < -headerHeightPx * 0.45f) -headerHeightPx else 0f
                    animateHeaderTo(snapTarget)
                }
                return Velocity.Zero
            }
        }
    }

    val triggerScrollToTop: () -> Unit = {
        animateHeaderTo(0f)
        bottomBarVisible = true
        verticalScrollAccumulator = 0f
        scrollToTopSignal++
    }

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
        val hasBottomBar = state.bottomTabs.size > 1
        val navBarBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val bottomContentInset = navBarBottomPadding + if (hasBottomBar) CompactBottomBarContentHeight + 12.dp else 10.dp
        val headerHeightDp = with(density) { headerHeightPx.toDp() }
        // 延迟在 PullToRefresh Indicator 的 graphicsLayer 阶段读取 headerOffsetPx，避免滚动时触发首页整屏逐帧重组。
        val indicatorOffsetPxProvider = remember(allowChromeCollapse) {
            {
                val effectiveOffset = if (allowChromeCollapse) {
                    headerOffsetPx.coerceIn(-headerHeightPx, 0f)
                } else {
                    0f
                }
                (headerHeightPx + effectiveOffset).coerceAtLeast(0f)
            }
        }

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .navigationBarsPadding()
                        .padding(bottom = if (hasBottomBar && bottomBarVisible) CompactBottomBarContentHeight else 0.dp),
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                // 状态栏安全区底色始终覆盖，确保滚上去的头部与列表不穿过系统图标
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(2f),
                ) {
                    Spacer(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding(),
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clipToBounds(),
                ) {
                    // 内容主区：通过 SaveableStateProvider 保持底栏与频道切换时的各列表滚动位置
                    paneStateHolder.SaveableStateProvider(
                        key = "${state.activeSiteId?.value.orEmpty()}:${state.selectedBottomTab.name}",
                    ) {
                        when (state.selectedBottomTab) {
                            HomeNavTab.FEED -> {
                                FeedTabContent(
                                    state = state,
                                    paneStateHolder = paneStateHolder,
                                    scrollToTopSignal = scrollToTopSignal,
                                    topContentPadding = headerHeightDp,
                                    indicatorOffsetPx = indicatorOffsetPxProvider,
                                    bottomContentPadding = bottomContentInset,
                                    listScrollConnection = listChromeScrollConnection,
                                    headerHeightPx = headerHeightPx,
                                    onNearTopChanged = { isCurrentListNearTop = it },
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
                                    scrollToTopSignal = scrollToTopSignal,
                                    topContentPadding = headerHeightDp,
                                    indicatorOffsetPx = indicatorOffsetPxProvider,
                                    bottomContentPadding = bottomContentInset,
                                    listScrollConnection = listChromeScrollConnection,
                                    headerHeightPx = headerHeightPx,
                                    onNearTopChanged = { isCurrentListNearTop = it },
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
                                    scrollToTopSignal = scrollToTopSignal,
                                    topContentPadding = headerHeightDp,
                                    indicatorOffsetPx = indicatorOffsetPxProvider,
                                    bottomContentPadding = bottomContentInset,
                                    listScrollConnection = listChromeScrollConnection,
                                    headerHeightPx = headerHeightPx,
                                    onNearTopChanged = { isCurrentListNearTop = it },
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
                                    scrollToTopSignal = scrollToTopSignal,
                                    topContentPadding = headerHeightDp,
                                    indicatorOffsetPx = indicatorOffsetPxProvider,
                                    bottomContentPadding = bottomContentInset,
                                    listScrollConnection = listChromeScrollConnection,
                                    headerHeightPx = headerHeightPx,
                                    onNearTopChanged = { isCurrentListNearTop = it },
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
                                    isLoggingOut = state.isLoggingOut,
                                    topContentPadding = headerHeightDp,
                                    bottomContentPadding = bottomContentInset,
                                    onLoginClick = onLoginClick,
                                    onOpenMember = onMemberClick,
                                    onOpenSiteSettings = onSiteSettingsClick,
                                    onOpenSettings = onSettingsClick,
                                    onLogout = viewModel::logoutActiveSite,
                                )
                            }
                        }
                    }

                    // 叠层平移折叠顶栏 + 频道 Tab（不改变列表尺寸，滚动零抖动）
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .zIndex(1f)
                            .onSizeChanged { size ->
                                val h = size.height.toFloat()
                                if (h > 0f && headerHeightPx != h) {
                                    headerHeightPx = h
                                    headerOffsetPx = headerOffsetPx.coerceIn(-h, 0f)
                                }
                            }
                            .graphicsLayer {
                                translationY = if (allowChromeCollapse) {
                                    headerOffsetPx.coerceIn(-headerHeightPx, 0f)
                                } else {
                                    0f
                                }
                            },
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            V2erTopBar(
                                windowInsets = WindowInsets(0, 0, 0, 0),
                                onDoubleTap = triggerScrollToTop,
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
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (state.sites.size > 1) {
                                                Icon(
                                                    imageVector = Icons.Rounded.ArrowDropDown,
                                                    contentDescription = "切换站点",
                                                    modifier = Modifier.size(20.dp),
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

                            if (state.selectedBottomTab == HomeNavTab.FEED && state.tabs.isNotEmpty()) {
                                CompactFeedTabStrip(
                                    tabs = state.tabs,
                                    selectedTabId = state.selectedTabId,
                                    isLoggedIn = state.account != null,
                                    onSelectTab = viewModel::selectTab,
                                )
                            } else {
                                V2erDivider()
                            }
                        }
                    }

                    // 紧凑随滚隐藏底部导航栏（贴底浮层，隐藏时 0 布局抖动）
                    if (hasBottomBar) {
                        androidx.compose.animation.AnimatedVisibility(
                            visible = bottomBarVisible || !allowChromeCollapse,
                            enter = slideInVertically(animationSpec = tween(180)) { it },
                            exit = slideOutVertically(animationSpec = tween(180)) { it },
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .zIndex(1f),
                        ) {
                            CompactForumBottomBar(
                                tabs = state.bottomTabs,
                                selectedTab = state.selectedBottomTab,
                                unreadNotificationCount = state.unreadNotificationCount,
                                onSelectTab = { tab ->
                                    if (tab == state.selectedBottomTab) {
                                        triggerScrollToTop()
                                    } else {
                                        viewModel.selectBottomTab(tab)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactFeedTabStrip(
    tabs: List<FeedTab>,
    selectedTabId: String?,
    isLoggedIn: Boolean,
    onSelectTab: (String) -> Unit,
) {
    val selectedIndex = tabs.indexOfFirst { it.id == selectedTabId }.coerceAtLeast(0)
    val rowState = rememberLazyListState()

    LaunchedEffect(selectedIndex, tabs.size) {
        if (selectedIndex in tabs.indices) {
            rowState.animateScrollToItem(
                index = (selectedIndex - 1).coerceAtLeast(0),
            )
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            state = rowState,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp),
            contentPadding = PaddingValues(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            itemsIndexed(
                items = tabs,
                key = { _, tab -> tab.id },
            ) { index, tab ->
                val selected = index == selectedIndex
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onSelectTab(tab.id) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (tab.requiresAuth && !isLoggedIn) {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = "需要登录",
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.onSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(11.dp),
                            )
                        }
                        Text(
                            text = tab.title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onSurface
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Box(
                        modifier = Modifier
                            .width(16.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(
                                if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                                },
                            ),
                    )
                }
            }
        }
        V2erDivider()
    }
}

@Composable
private fun CompactForumBottomBar(
    tabs: List<HomeNavTab>,
    selectedTab: HomeNavTab,
    unreadNotificationCount: Int,
    onSelectTab: (HomeNavTab) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surface.copy(alpha = 0.97f),
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            V2erDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(CompactBottomBarContentHeight),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEach { tab ->
                    val selected = tab == selectedTab
                    val tint = if (selected) colors.onSurface else colors.onSurfaceVariant.copy(alpha = 0.78f)
                    val iconVector = when (tab) {
                        HomeNavTab.FEED -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
                        HomeNavTab.BOARDS -> if (selected) Icons.Rounded.Explore else Icons.Outlined.Explore
                        HomeNavTab.NOTIFICATIONS -> if (selected) Icons.Rounded.Notifications else Icons.Outlined.Notifications
                        HomeNavTab.BOOKMARKS -> if (selected) Icons.Rounded.Bookmark else Icons.Outlined.BookmarkBorder
                        HomeNavTab.PROFILE -> if (selected) Icons.Rounded.Person else Icons.Outlined.PersonOutline
                    }
                    val interactionSource = remember { MutableInteractionSource() }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .height(CompactBottomBarContentHeight)
                            .clickable(
                                interactionSource = interactionSource,
                                indication = null,
                                onClick = { onSelectTab(tab) },
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        if (tab == HomeNavTab.NOTIFICATIONS && unreadNotificationCount > 0) {
                            BadgedBox(
                                badge = {
                                    Badge {
                                        Text(
                                            text = if (unreadNotificationCount > 99) "99+" else unreadNotificationCount.toString(),
                                            fontSize = 9.sp,
                                        )
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = iconVector,
                                    contentDescription = tab.label,
                                    tint = tint,
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        } else {
                            Icon(
                                imageVector = iconVector,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = tint,
                            maxLines = 1,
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
    paneStateHolder: androidx.compose.runtime.saveable.SaveableStateHolder,
    scrollToTopSignal: Int,
    topContentPadding: Dp,
    indicatorOffsetPx: () -> Float,
    bottomContentPadding: Dp,
    listScrollConnection: NestedScrollConnection,
    headerHeightPx: Float,
    onNearTopChanged: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onTopicClick: (SiteId, String) -> Unit,
    onMemberClick: (SiteId, String) -> Unit,
    onBoardClick: (SiteId, String, String) -> Unit,
) {
    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        state = refreshState,
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = state.isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer { translationY = indicatorOffsetPx() },
            )
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        when {
            state.isLoading && state.topics.isEmpty() -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumListSkeleton(modifier = Modifier.padding(top = topContentPadding))
            }
            state.errorMessage != null && state.topics.isEmpty() -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumErrorState(
                    message = state.errorMessage.orEmpty(),
                    onRetry = onRefresh,
                    modifier = Modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
                )
            }
            state.topics.isEmpty() && state.loaded -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumEmptyState(
                    message = "暂无内容",
                    modifier = Modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
                )
            }
            else -> {
                val feedListKey = "feed:${state.activeSiteId?.value.orEmpty()}:${state.selectedTabId}"
                paneStateHolder.SaveableStateProvider(key = feedListKey) {
                    val listState = rememberLazyListState()
                    val topicsCount = state.topics.size
                    val nearTop by remember(listState, headerHeightPx) {
                        derivedStateOf {
                            listState.firstVisibleItemIndex == 0 &&
                                listState.firstVisibleItemScrollOffset <= headerHeightPx.toInt().coerceAtLeast(1)
                        }
                    }
                    LaunchedEffect(nearTop) {
                        onNearTopChanged(nearTop)
                    }
                    val shouldLoadMore by remember(topicsCount, listState) {
                        derivedStateOf {
                            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                            topicsCount > 0 && lastVisible >= topicsCount - 3
                        }
                    }
                    LaunchedEffect(shouldLoadMore, state.nextCursor, topicsCount) {
                        if (shouldLoadMore && state.nextCursor != null) {
                            onLoadMore()
                        }
                    }
                    var handledScrollToTop by remember { mutableIntStateOf(scrollToTopSignal) }
                    LaunchedEffect(scrollToTopSignal) {
                        if (scrollToTopSignal > handledScrollToTop && topicsCount > 0) {
                            handledScrollToTop = scrollToTopSignal
                            listState.animateScrollToItem(0)
                        } else {
                            handledScrollToTop = scrollToTopSignal
                        }
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .fillMaxSize()
                            .nestedScroll(listScrollConnection),
                        contentPadding = PaddingValues(
                            top = topContentPadding,
                            bottom = bottomContentPadding,
                        ),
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
                            V2erDivider()
                        }

                        if (state.topics.isNotEmpty()) {
                            item(key = "feed_footer") {
                                ForumLoadMoreFooter(
                                    isLoading = state.isLoadingMore,
                                    hasMore = state.nextCursor != null,
                                    onLoadMore = onLoadMore,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
