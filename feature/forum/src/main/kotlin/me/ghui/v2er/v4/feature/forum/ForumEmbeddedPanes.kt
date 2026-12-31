package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.NotificationItem
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ForumBoardsPane(
    site: ForumSite?,
    challengeBridge: ChallengeBridge,
    onBoardClick: (SiteId, BoardRef) -> Unit,
    modifier: Modifier = Modifier,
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
        ForumLoading(modifier = modifier)
        return
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = { load(forceRefresh = true) },
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            isLoading && groups.isEmpty() -> ForumLoading()
            errorMessage != null && groups.isEmpty() -> {
                ForumErrorState(
                    message = errorMessage.orEmpty(),
                    onRetry = { load(forceRefresh = true) },
                )
            }
            groups.isEmpty() -> ForumEmptyState(message = "暂无版块")
            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    items(groups, key = { it.title }) { group ->
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = group.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                group.boards.forEach { board ->
                                    Surface(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { onBoardClick(siteId, board) },
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        shape = RoundedCornerShape(8.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            board.colorHex?.let { hex ->
                                                Box(
                                                    modifier = Modifier
                                                        .size(6.dp)
                                                        .clip(CircleShape)
                                                        .background(Color(hex).copy(alpha = 0.85f)),
                                                )
                                            }
                                            Text(
                                                text = board.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outlineVariant,
                                modifier = Modifier.padding(top = 4.dp),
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
internal fun ForumNotificationsPane(
    site: ForumSite?,
    account: UserAccount?,
    challengeBridge: ChallengeBridge,
    onUnreadCountChanged: (SiteId, Int) -> Unit,
    onOpenTopic: (SiteId, String, Int?) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoginClick: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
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
        ForumLoading(modifier = modifier)
        return
    }
    if (notificationSource == null) {
        ForumEmptyState(
            message = "${site.descriptor.displayName} 暂不支持通知",
            modifier = modifier,
        )
        return
    }
    if (requiresLogin || account == null) {
        ForumEmptyState(
            message = "登录 ${site.descriptor.displayName} 后查看消息通知",
            actionLabel = "去登录",
            onAction = { onLoginClick(siteId) },
            modifier = modifier,
        )
        return
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = { load(forceRefresh = true) },
        modifier = modifier.fillMaxSize(),
    ) {
        when {
            isLoading && items.isEmpty() -> ForumListSkeleton()
            errorMessage != null && items.isEmpty() -> {
                ForumErrorState(
                    message = errorMessage.orEmpty(),
                    onRetry = { load(forceRefresh = true) },
                )
            }
            items.isEmpty() && loaded -> ForumEmptyState(message = "暂无新通知")
            else -> {
                val listState = rememberLazyListState()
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
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        count = items.size,
                        key = { index -> "${siteId.value}-notif-${items[index].id}-$index" },
                    ) { index ->
                        val item = items[index]
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    when {
                                        !item.targetTopicId.isNullOrBlank() -> onOpenTopic(siteId, item.targetTopicId!!, item.targetFloor)
                                        item.webUrl.isNotBlank() -> onOpenUrl(item.webUrl)
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (item.actorName.isNotBlank() || item.actorAvatarUrl.isNotBlank()) {
                                    ForumAvatar(
                                        author = AuthorSummary(
                                            id = item.actorName,
                                            username = item.actorName,
                                            displayName = item.actorName.ifBlank { "?" },
                                            avatarUrl = item.actorAvatarUrl,
                                        ),
                                        size = 32.dp,
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (!item.isRead) {
                                            Box(
                                                modifier = Modifier
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary),
                                            )
                                        }
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (!item.isRead) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (item.createdLabel.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = item.createdLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            if (item.excerpt.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = item.excerpt,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }

                    item(key = "notif_footer") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            when {
                                isLoadingMore -> CircularProgressIndicator(strokeWidth = 2.dp)
                                nextCursor != null -> TextButton(onClick = { loadMore() }) {
                                    Text("加载更多")
                                }
                                items.isNotEmpty() -> Text(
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
