package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v3.core.ui.component.V2erDivider
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.NotificationItem
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForumBoardsPane(
    site: ForumSite?,
    challengeBridge: ChallengeBridge,
    onBoardClick: (SiteId, BoardRef) -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopSignal: Int = 0,
    topContentPadding: Dp = 0.dp,
    indicatorTopPadding: Dp = topContentPadding,
    bottomContentPadding: Dp = 12.dp,
    listScrollConnection: NestedScrollConnection? = null,
    headerHeightPx: Float = 0f,
    onNearTopChanged: (Boolean) -> Unit = {},
    feedViewModel: ForumFeedViewModel = hiltViewModel(),
) {
    val siteId = site?.descriptor?.id
    val sessionGeneration = feedViewModel.sessionGeneration
    val scope = rememberCoroutineScope()
    var groups by remember(siteId) { mutableStateOf<List<BoardGroup>>(emptyList()) }
    var isLoading by remember(siteId) { mutableStateOf(false) }
    var isRefreshing by remember(siteId) { mutableStateOf(false) }
    var errorMessage by remember(siteId) { mutableStateOf<String?>(null) }
    var loadJob by remember(siteId) { mutableStateOf<Job?>(null) }

    DisposableEffect(siteId) {
        onDispose { loadJob?.cancel() }
    }

    fun load(forceRefresh: Boolean) {
        if (site == null) return
        loadJob?.cancel()
        loadJob = scope.launch {
            if (forceRefresh) isRefreshing = true else isLoading = true
            errorMessage = null
            try {
                groups = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.boards.getBoardGroups(forceRefresh)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                errorMessage = error.toUserMessage()
            } finally {
                isLoading = false
                isRefreshing = false
            }
        }
    }

    LaunchedEffect(siteId) {
        if (siteId != null) load(forceRefresh = false)
    }

    if (site == null || siteId == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumLoading(modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding))
        return
    }

    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        state = refreshState,
        isRefreshing = isRefreshing,
        onRefresh = { load(forceRefresh = true) },
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = indicatorTopPadding),
            )
        },
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            isLoading && groups.isEmpty() -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumLoading(modifier = Modifier.padding(top = topContentPadding, bottom = bottomContentPadding))
            }
            errorMessage != null && groups.isEmpty() -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumErrorState(
                    message = errorMessage.orEmpty(),
                    onRetry = { load(forceRefresh = true) },
                    modifier = Modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
                )
            }
            groups.isEmpty() -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumEmptyState(
                    message = "暂无版块",
                    modifier = Modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
                )
            }
            else -> {
                val listState = rememberLazyListState()
                val nearTop by remember(listState, headerHeightPx) {
                    derivedStateOf {
                        listState.firstVisibleItemIndex == 0 &&
                            listState.firstVisibleItemScrollOffset <= headerHeightPx.toInt().coerceAtLeast(1)
                    }
                }
                LaunchedEffect(nearTop) {
                    onNearTopChanged(nearTop)
                }
                LaunchedEffect(scrollToTopSignal) {
                    if (scrollToTopSignal > 0 && groups.isNotEmpty()) {
                        listState.animateScrollToItem(0)
                    }
                }
                ForumBoardGroupsContent(
                    siteId = siteId,
                    groups = groups,
                    onBoardClick = onBoardClick,
                    listState = listState,
                    modifier = if (listScrollConnection != null) {
                        Modifier.nestedScroll(listScrollConnection)
                    } else {
                        Modifier
                    },
                    contentPadding = PaddingValues(
                        start = 14.dp,
                        end = 14.dp,
                        top = topContentPadding + 10.dp,
                        bottom = bottomContentPadding,
                    ),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForumNotificationsPane(
    site: ForumSite?,
    account: UserAccount?,
    challengeBridge: ChallengeBridge,
    onUnreadCountChanged: (SiteId, Int) -> Unit,
    onOpenTopic: (SiteId, String, Int?) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoginClick: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
    scrollToTopSignal: Int = 0,
    topContentPadding: Dp = 0.dp,
    indicatorTopPadding: Dp = topContentPadding,
    bottomContentPadding: Dp = 12.dp,
    listScrollConnection: NestedScrollConnection? = null,
    headerHeightPx: Float = 0f,
    onNearTopChanged: (Boolean) -> Unit = {},
    feedViewModel: ForumFeedViewModel = hiltViewModel(),
) {
    val siteId = site?.descriptor?.id
    val notificationSource = site?.notifications
    val sessionGeneration = feedViewModel.sessionGeneration
    val scope = rememberCoroutineScope()

    var items by remember(siteId) { mutableStateOf<List<NotificationItem>>(emptyList()) }
    var nextCursor by remember(siteId) { mutableStateOf<PageCursor?>(null) }
    var isLoading by remember(siteId) { mutableStateOf(false) }
    var isRefreshing by remember(siteId) { mutableStateOf(false) }
    var isLoadingMore by remember(siteId) { mutableStateOf(false) }
    var loaded by remember(siteId) { mutableStateOf(false) }
    var errorMessage by remember(siteId) { mutableStateOf<String?>(null) }
    var requiresLogin by remember(siteId) { mutableStateOf(false) }
    var loadJob by remember(siteId) { mutableStateOf<Job?>(null) }
    var loadMoreJob by remember(siteId) { mutableStateOf<Job?>(null) }

    DisposableEffect(siteId, account?.username) {
        onDispose {
            loadJob?.cancel()
            loadMoreJob?.cancel()
        }
    }

    fun load(forceRefresh: Boolean) {
        if (site == null || siteId == null || notificationSource == null) return
        loadJob?.cancel()
        loadMoreJob?.cancel()
        isLoadingMore = false
        if (account == null) {
            requiresLogin = true
            loaded = true
            items = emptyList()
            nextCursor = null
            errorMessage = null
            return
        }
        loadJob = scope.launch {
            if (forceRefresh) isRefreshing = true else isLoading = true
            errorMessage = null
            requiresLogin = false
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    notificationSource.getNotifications(PageCursor.Initial)
                }
                val unread = suspendRunCatching { notificationSource.getUnreadCount() }
                    .getOrElse { page.items.count { !it.isRead } }
                items = page.items
                nextCursor = page.nextCursor
                loaded = true
                onUnreadCountChanged(siteId, unread)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (error is ForumError.AuthRequired) {
                    requiresLogin = true
                    items = emptyList()
                    nextCursor = null
                } else {
                    errorMessage = error.toUserMessage()
                }
                loaded = true
            } finally {
                isLoading = false
                isRefreshing = false
            }
        }
    }

    fun loadMore() {
        val cursor = nextCursor ?: return
        if (notificationSource == null || isLoadingMore || isLoading || isRefreshing) return
        loadMoreJob?.cancel()
        loadMoreJob = scope.launch {
            isLoadingMore = true
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    notificationSource.getNotifications(cursor)
                }
                if (nextCursor == cursor) {
                    val seen = items.mapTo(HashSet()) { it.id }
                    items = items + page.items.filter { seen.add(it.id) }
                    nextCursor = page.nextCursor
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Throwable) {
                // Keep existing items on pagination failure.
            } finally {
                isLoadingMore = false
            }
        }
    }

    LaunchedEffect(siteId, account?.username) {
        if (siteId != null) load(forceRefresh = false)
    }

    if (site == null || siteId == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumLoading(modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding))
        return
    }
    if (notificationSource == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumEmptyState(
            message = "${site.descriptor.displayName} 暂不支持通知",
            modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
        )
        return
    }
    if (requiresLogin || account == null) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumEmptyState(
            message = "登录 ${site.descriptor.displayName} 后查看消息通知",
            actionLabel = "去登录",
            onAction = { onLoginClick(siteId) },
            modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
        )
        return
    }

    val refreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        state = refreshState,
        isRefreshing = isRefreshing,
        onRefresh = { load(forceRefresh = true) },
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = indicatorTopPadding),
            )
        },
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            isLoading && items.isEmpty() -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumListSkeleton(modifier = Modifier.padding(top = topContentPadding))
            }
            errorMessage != null && items.isEmpty() -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumErrorState(
                    message = errorMessage.orEmpty(),
                    onRetry = { load(forceRefresh = true) },
                    modifier = Modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
                )
            }
            items.isEmpty() && loaded -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumEmptyState(
                    message = "暂无新通知",
                    modifier = Modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
                )
            }
            else -> {
                val listState = rememberLazyListState()
                val nearTop by remember(listState, headerHeightPx) {
                    derivedStateOf {
                        listState.firstVisibleItemIndex == 0 &&
                            listState.firstVisibleItemScrollOffset <= headerHeightPx.toInt().coerceAtLeast(1)
                    }
                }
                LaunchedEffect(nearTop) {
                    onNearTopChanged(nearTop)
                }
                val shouldLoadMore by remember(items.size, listState) {
                    derivedStateOf {
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                        items.isNotEmpty() && lastVisible >= items.size - 2
                    }
                }
                LaunchedEffect(shouldLoadMore, nextCursor, items.size) {
                    if (shouldLoadMore && nextCursor != null) {
                        loadMore()
                    }
                }
                LaunchedEffect(scrollToTopSignal) {
                    if (scrollToTopSignal > 0 && items.isNotEmpty()) {
                        listState.animateScrollToItem(0)
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (listScrollConnection != null) {
                                Modifier.nestedScroll(listScrollConnection)
                            } else {
                                Modifier
                            },
                        ),
                    contentPadding = PaddingValues(
                        top = topContentPadding,
                        bottom = bottomContentPadding,
                    ),
                ) {
                    items(
                        count = items.size,
                        key = { index -> "${siteId.value}-notif-${items[index].id}-$index" },
                    ) { index ->
                        val item = items[index]
                        ForumNotificationRow(
                            item = item,
                            onClick = {
                                when {
                                    !item.targetTopicId.isNullOrBlank() -> onOpenTopic(siteId, item.targetTopicId!!, item.targetFloor)
                                    item.webUrl.isNotBlank() -> onOpenUrl(item.webUrl)
                                }
                            },
                        )
                        V2erDivider()
                    }

                    if (items.isNotEmpty()) {
                        item(key = "notif_footer") {
                            ForumLoadMoreFooter(
                                isLoading = isLoadingMore,
                                hasMore = nextCursor != null,
                                onLoadMore = { loadMore() },
                            )
                        }
                    }
                }
            }
        }
    }
}
