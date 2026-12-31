package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.NotificationItem
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

@HiltViewModel
class ForumNotificationViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
    private val sessionGeneration: SiteSessionGeneration? = null,
) : ViewModel() {

    val siteId: SiteId = savedStateHandle.get<String>(ARG_SITE_ID)
        ?.takeIf { it.isNotBlank() }
        ?.let { raw -> runCatching { SiteId(raw) }.getOrNull() }
        ?: siteRegistry.sites.firstOrNull()?.descriptor?.id
        ?: SiteId.V2EX

    data class UiState(
        val siteId: SiteId,
        val siteName: String = "",
        val items: List<NotificationItem> = emptyList(),
        val nextCursor: PageCursor? = null,
        val unreadCount: Int = 0,
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loaded: Boolean = false,
        val errorMessage: String? = null,
        val requiresLogin: Boolean = false,
        val noticeMessage: String? = null,
    )

    private val _state = MutableStateFlow(
        UiState(
            siteId = siteId,
            siteName = siteRegistry.find(siteId)?.descriptor?.displayName.orEmpty(),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var observedAccount: UserAccount? = null

    init {
        viewModelScope.launch {
            preferencesStore.observeAccount(siteId).collect { account ->
                val previous = observedAccount
                observedAccount = account
                if (previous == null && account != null && !_state.value.isLoading) {
                    load(forceRefresh = false)
                }
            }
        }
        load(forceRefresh = false)
    }

    fun load(forceRefresh: Boolean) {
        val site = siteRegistry.find(siteId)
        if (site == null) {
            _state.update { it.copy(isLoading = false, isRefreshing = false, errorMessage = "站点未注册") }
            return
        }
        val notificationSource = site.notifications
        if (notificationSource == null) {
            _state.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    loaded = true,
                    errorMessage = "当前站点暂不支持通知",
                )
            }
            return
        }
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null
        _state.update {
            if (forceRefresh) {
                it.copy(
                    isRefreshing = true,
                    isLoadingMore = false,
                    requiresLogin = false,
                    errorMessage = null,
                )
            } else {
                it.copy(
                    isLoading = true,
                    isLoadingMore = false,
                    requiresLogin = false,
                    errorMessage = null,
                )
            }
        }
        loadJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    notificationSource.getNotifications(PageCursor.Initial)
                }
                val unread = try {
                    notificationSource.getUnreadCount()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Throwable) {
                    0
                }
                _state.update {
                    it.copy(
                        items = page.items,
                        nextCursor = page.nextCursor,
                        unreadCount = unread,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        loaded = true,
                        errorMessage = null,
                        requiresLogin = false,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        loaded = true,
                        errorMessage = error.toUserMessage(),
                        requiresLogin = error is ForumError.AuthRequired,
                    )
                }
            }
        }
    }

    fun refresh() = load(forceRefresh = true)

    fun loadMore() {
        val site = siteRegistry.find(siteId) ?: return
        val notificationSource = site.notifications ?: return
        val current = _state.value
        val cursor = current.nextCursor ?: return
        if (current.isLoadingMore || current.isLoading || current.isRefreshing) return
        loadMoreJob?.cancel()
        _state.update { it.copy(isLoadingMore = true) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    notificationSource.getNotifications(cursor)
                }
                _state.update { state ->
                    if (state.nextCursor != cursor) {
                        state
                    } else {
                        val seen = state.items.mapTo(HashSet()) { item -> item.id }
                        val merged = state.items + page.items.filter { item -> seen.add(item.id) }
                        state.copy(
                            items = merged,
                            nextCursor = page.nextCursor,
                            isLoadingMore = false,
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                val message = error.toUserMessage()
                _state.update { state ->
                    if (state.nextCursor != cursor) {
                        state
                    } else if (state.items.isNotEmpty()) {
                        state.copy(isLoadingMore = false, noticeMessage = message)
                    } else {
                        state.copy(isLoadingMore = false, errorMessage = message)
                    }
                }
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(noticeMessage = null) }
    }

    companion object {
        const val ARG_SITE_ID = "siteId"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForumNotificationScreen(
    onBack: () -> Unit,
    onOpenTopic: (SiteId, String, Int?) -> Unit,
    onOpenUrl: (String) -> Unit,
    onLoginClick: (SiteId) -> Unit = {},
    modifier: Modifier = Modifier,
    viewModel: ForumNotificationViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val itemsCount = state.items.size
    val shouldLoadMore by remember(itemsCount, listState) {
        derivedStateOf {
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            itemsCount > 0 && lastVisible >= itemsCount - 2
        }
    }
    LaunchedEffect(shouldLoadMore, state.nextCursor, itemsCount) {
        if (shouldLoadMore && state.nextCursor != null) {
            viewModel.loadMore()
        }
    }
    LaunchedEffect(state.noticeMessage) {
        val message = state.noticeMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message = message)
        viewModel.consumeNotice()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = {
                    val title = "通知 · ${state.siteName}".trimEnd(' ', '·')
                    Text(
                        text = if (state.unreadCount > 0) "$title (${state.unreadCount})" else title,
                        style = MaterialTheme.typography.titleMedium,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { innerPadding ->
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = viewModel::refresh,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                state.isLoading && state.items.isEmpty() -> ForumLoading()
                state.errorMessage != null && state.items.isEmpty() -> {
                    ForumErrorState(
                        message = state.errorMessage.orEmpty(),
                        onRetry = { viewModel.load(forceRefresh = false) },
                        actionLabel = "去登录".takeIf { state.requiresLogin },
                        onAction = if (state.requiresLogin) {
                            { onLoginClick(state.siteId) }
                        } else {
                            null
                        },
                    )
                }
                state.items.isEmpty() && state.loaded -> ForumEmptyState(message = "暂无通知")
                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(
                            count = state.items.size,
                            key = { index -> "${state.items[index].id}-$index" },
                        ) { index ->
                            val item = state.items[index]
                            NotificationRow(
                                item = item,
                                onClick = {
                                    val topicId = item.targetTopicId
                                    if (!topicId.isNullOrBlank()) {
                                        onOpenTopic(state.siteId, topicId, item.targetFloor)
                                    } else if (item.webUrl.isNotBlank()) {
                                        onOpenUrl(item.webUrl)
                                    }
                                },
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                        }
                        item(key = "notification_footer") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                when {
                                    state.isLoadingMore -> CircularProgressIndicator(strokeWidth = 2.dp)
                                    state.nextCursor != null -> TextButton(onClick = viewModel::loadMore) {
                                        Text("加载更多")
                                    }
                                    state.items.isNotEmpty() -> Text(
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

@Composable
private fun NotificationRow(
    item: NotificationItem,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (item.actorAvatarUrl.isNotBlank()) {
            coil3.compose.AsyncImage(
                model = item.actorAvatarUrl,
                contentDescription = item.actorName,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(colors.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = item.actorName.trim().take(1).uppercase().ifEmpty { "•" },
                    style = typography.labelMedium,
                    color = colors.onSecondaryContainer,
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!item.isRead) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }
                Text(
                    text = item.title,
                    style = typography.bodyMedium,
                    fontWeight = if (item.isRead) FontWeight.Normal else FontWeight.SemiBold,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (item.excerpt.isNotBlank()) {
                Text(
                    text = item.excerpt,
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val meta = buildList {
                if (item.actorName.isNotBlank()) add(item.actorName)
                if (item.createdLabel.isNotBlank()) add(item.createdLabel)
            }.joinToString(" · ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}
