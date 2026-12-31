package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ForumBookmarksPane(
    site: ForumSite?,
    account: UserAccount?,
    readTopicIds: Set<String>,
    challengeBridge: ChallengeBridge,
    onTopicClick: (SiteId, String) -> Unit,
    onAuthorClick: ((SiteId, String) -> Unit)?,
    onBoardClick: (SiteId, String, String) -> Unit,
    onLoginClick: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
    feedViewModel: ForumFeedViewModel = hiltViewModel(),
) {
    val siteId = site?.descriptor?.id
    val bookmarkSource = site?.bookmarks
    val sessionGeneration = feedViewModel.sessionGeneration
    val scope = rememberCoroutineScope()

    var topics by remember(siteId) { mutableStateOf<List<TopicCard>>(emptyList()) }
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
        if (site == null || bookmarkSource == null) return
        loadJob?.cancel()
        loadMoreJob?.cancel()
        isLoadingMore = false
        if (account == null) {
            requiresLogin = true
            loaded = true
            topics = emptyList()
            nextCursor = null
            errorMessage = null
            return
        }
        loadJob = scope.launch {
            if (forceRefresh) {
                isRefreshing = true
            } else {
                isLoading = true
            }
            errorMessage = null
            requiresLogin = false
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    bookmarkSource.getBookmarkedTopics(PageCursor.Initial, forceRefresh = forceRefresh)
                }
                topics = page.items
                nextCursor = page.nextCursor
                loaded = true
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (error is ForumError.AuthRequired) {
                    requiresLogin = true
                    topics = emptyList()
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
        if (bookmarkSource == null || isLoadingMore || isLoading || isRefreshing) return
        loadMoreJob?.cancel()
        loadMoreJob = scope.launch {
            isLoadingMore = true
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    bookmarkSource.getBookmarkedTopics(cursor, forceRefresh = false)
                }
                if (nextCursor == cursor) {
                    val seen = topics.mapTo(HashSet()) { it.id }
                    topics = topics + page.items.filter { seen.add(it.id) }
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
        if (siteId != null) {
            load(forceRefresh = false)
        }
    }

    if (site == null || siteId == null) {
        ForumLoading(modifier = modifier)
        return
    }
    if (bookmarkSource == null) {
        ForumEmptyState(
            message = "${site.descriptor.displayName} 暂不支持收藏列表",
            modifier = modifier,
        )
        return
    }
    if (requiresLogin || account == null) {
        ForumEmptyState(
            message = "登录 ${site.descriptor.displayName} 后查看收藏的帖子",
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
            isLoading && topics.isEmpty() -> ForumListSkeleton()
            errorMessage != null && topics.isEmpty() -> {
                ForumErrorState(
                    message = errorMessage.orEmpty(),
                    onRetry = { load(forceRefresh = true) },
                )
            }
            topics.isEmpty() && loaded -> {
                ForumEmptyState(message = "还没有收藏任何帖子")
            }
            else -> {
                val listState = rememberLazyListState()
                val shouldLoadMore by remember(topics.size, listState) {
                    derivedStateOf {
                        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                        topics.isNotEmpty() && lastVisible >= topics.size - 2
                    }
                }
                LaunchedEffect(shouldLoadMore, nextCursor, topics.size) {
                    if (shouldLoadMore && nextCursor != null) {
                        loadMore()
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(
                        count = topics.size,
                        key = { index -> "${siteId.value}-bm-${topics[index].id}-$index" },
                    ) { index ->
                        val card = topics[index]
                        TopicCardItem(
                            card = card,
                            isRead = card.id in readTopicIds,
                            supportsTags = site.descriptor.capabilities.supportsTags,
                            onClick = { onTopicClick(siteId, card.id) },
                            onAuthorClick = onAuthorClick?.let { cb ->
                                { cb(siteId, card.author.username.ifBlank { card.author.id }) }
                            },
                            onBoardClick = card.board?.let { board ->
                                { onBoardClick(siteId, board.id, board.name) }
                            },
                        )
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                    }

                    item(key = "bookmarks_footer") {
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
                                topics.isNotEmpty() -> Text(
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
