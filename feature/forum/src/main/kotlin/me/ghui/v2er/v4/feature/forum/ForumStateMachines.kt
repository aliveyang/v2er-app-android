package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.UserAccount

/** 刷新子状态：与首次加载严格互斥，杜绝 isLoading && isRefreshing 同时为真。 */
enum class RefreshPhase {
    Idle,
    Pulling,
    BackgroundRevalidating,
}

/** 分页子状态：显式区分空闲、加载中与失败。 */
sealed interface PaginationPhase {
    data object Idle : PaginationPhase
    data object Loading : PaginationPhase
    data class Failed(val message: String) : PaginationPhase
}

/** 通用分页内容状态机：消除 1 帧空态闪烁、错误覆盖已有内容与互斥布尔冲突。 */
sealed interface PagedContentPhase<out T> {
    data object LoadingInitial : PagedContentPhase<Nothing>
    data object AuthRequired : PagedContentPhase<Nothing>
    data class Error(val message: String) : PagedContentPhase<Nothing>
    data class Ready<T>(
        val items: List<T>,
        val nextCursor: PageCursor? = null,
        val refreshPhase: RefreshPhase = RefreshPhase.Idle,
        val paginationPhase: PaginationPhase = PaginationPhase.Idle,
    ) : PagedContentPhase<T>
}

/** 嵌入式面板缓存作用域键：按 `(siteId, accountKey)` 隔离，杜绝跨账号数据串用与切 Tab 丢状态。 */
internal data class PaneScopeKey(
    val siteId: SiteId,
    val accountKey: String = "",
) {
    companion object {
        fun forAccount(siteId: SiteId, account: UserAccount?): PaneScopeKey =
            PaneScopeKey(
                siteId = siteId,
                accountKey = if (account == null) "" else "${account.userId}:${account.username}",
            )
    }
}

/**
 * ViewModel 托管的分页列表状态机控制器：
 * - 单调递增 [loadSeq] / [loadMoreSeq] 守卫，被取消的协程绝不干扰新请求的加载态；
 * - 刷新/分页失败时保留已有列表并通过 [onNotice] 提示，而非静默吞错或覆写全屏错误；
 * - 随 ViewModel 生命周期持久化，切底栏 Tab 返回后零闪烁、免重复拉取。
 */
internal class PagedListController<T>(
    private val scope: CoroutineScope,
    private val itemKey: (T) -> String,
    private val fetchPage: suspend (cursor: PageCursor, forceRefresh: Boolean) -> PagedResult<T>,
    private val onNotice: (String, Boolean) -> Unit = { _, _ -> },
    initialPhase: PagedContentPhase<T> = PagedContentPhase.LoadingInitial,
) {
    private val _phase = MutableStateFlow(initialPhase)
    val phase: StateFlow<PagedContentPhase<T>> = _phase.asStateFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null
    private var loadSeq: Long = 0L
    private var loadMoreSeq: Long = 0L
    private var hasStarted: Boolean = false

    fun ensureLoaded() {
        if (hasStarted && _phase.value !is PagedContentPhase.Error) return
        load(forceRefresh = false)
    }

    fun load(forceRefresh: Boolean) {
        hasStarted = true
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null
        val mySeq = ++loadSeq
        loadMoreSeq++

        val current = _phase.value
        if (forceRefresh && current is PagedContentPhase.Ready) {
            _phase.value = current.copy(
                refreshPhase = RefreshPhase.Pulling,
                paginationPhase = PaginationPhase.Idle,
            )
        } else {
            _phase.value = PagedContentPhase.LoadingInitial
        }

        loadJob = scope.launch {
            try {
                val page = fetchPage(PageCursor.Initial, forceRefresh)
                if (loadSeq != mySeq) return@launch
                _phase.value = PagedContentPhase.Ready(
                    items = page.items,
                    nextCursor = page.nextCursor,
                    refreshPhase = RefreshPhase.Idle,
                    paginationPhase = PaginationPhase.Idle,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (loadSeq != mySeq) return@launch
                val message = error.toUserMessage()
                if (error is ForumError.AuthRequired) {
                    _phase.value = PagedContentPhase.AuthRequired
                } else {
                    val existing = _phase.value
                    if (existing is PagedContentPhase.Ready && existing.items.isNotEmpty()) {
                        _phase.value = existing.copy(refreshPhase = RefreshPhase.Idle)
                        onNotice(message, false)
                    } else {
                        _phase.value = PagedContentPhase.Error(message)
                    }
                }
            }
        }
    }

    fun loadMore() {
        val current = _phase.value as? PagedContentPhase.Ready ?: return
        val cursor = current.nextCursor ?: return
        if (current.refreshPhase == RefreshPhase.Pulling ||
            current.paginationPhase is PaginationPhase.Loading
        ) {
            return
        }
        loadMoreJob?.cancel()
        val myLoadSeq = loadSeq
        val myMoreSeq = ++loadMoreSeq
        _phase.value = current.copy(paginationPhase = PaginationPhase.Loading)
        loadMoreJob = scope.launch {
            try {
                val page = fetchPage(cursor, false)
                if (loadSeq != myLoadSeq || loadMoreSeq != myMoreSeq) return@launch
                val latest = _phase.value as? PagedContentPhase.Ready ?: return@launch
                if (latest.nextCursor != cursor) return@launch
                val seen = latest.items.mapTo(HashSet()) { itemKey(it) }
                val merged = latest.items + page.items.filter { seen.add(itemKey(it)) }
                _phase.value = latest.copy(
                    items = merged,
                    nextCursor = page.nextCursor,
                    paginationPhase = PaginationPhase.Idle,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (loadSeq != myLoadSeq || loadMoreSeq != myMoreSeq) return@launch
                val latest = _phase.value as? PagedContentPhase.Ready ?: return@launch
                if (latest.nextCursor != cursor) return@launch
                val message = error.toUserMessage()
                if (error is ForumError.AuthRequired) {
                    _phase.value = PagedContentPhase.AuthRequired
                } else {
                    _phase.value = latest.copy(paginationPhase = PaginationPhase.Failed(message))
                    onNotice(message, false)
                }
            }
        }
    }

    fun invalidateAndReload() {
        if (!hasStarted || _phase.value is PagedContentPhase.AuthRequired) return
        load(forceRefresh = true)
    }

    fun cancelAll() {
        loadSeq++
        loadMoreSeq++
        loadJob?.cancel()
        loadJob = null
        loadMoreJob?.cancel()
        loadMoreJob = null
    }
}

internal fun SavedStateHandle.resolveSiteId(
    key: String,
    siteRegistry: SiteRegistry,
): SiteId = get<String>(key)
    ?.takeIf { it.isNotBlank() }
    ?.let { raw -> runCatching { SiteId(raw) }.getOrNull() }
    ?: siteRegistry.sites.firstOrNull()?.descriptor?.id
    ?: SiteId.V2EX

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> ForumEmbeddedPagedPane(
    paneKey: Any,
    phase: PagedContentPhase<T>,
    emptyMessage: String,
    onRefresh: () -> Unit,
    onLoadMore: (() -> Unit)? = null,
    onLoginClick: (() -> Unit)? = null,
    loginPromptMessage: String = "请先登录后查看",
    useListSkeleton: Boolean = true,
    scrollToTopSignal: Int = 0,
    topContentPadding: Dp = 0.dp,
    indicatorOffsetPx: () -> Float = { 0f },
    bottomContentPadding: Dp = 12.dp,
    listScrollConnection: NestedScrollConnection? = null,
    headerHeightPx: Float = 0f,
    onNearTopChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    readyContent: (@Composable (PagedContentPhase.Ready<T>, LazyListState) -> Unit)? = null,
    listContent: (LazyListScope.(PagedContentPhase.Ready<T>) -> Unit)? = null,
) {
    if (phase is PagedContentPhase.AuthRequired) {
        LaunchedEffect(Unit) { onNearTopChanged(true) }
        ForumEmptyState(
            message = loginPromptMessage,
            actionLabel = "去登录".takeIf { onLoginClick != null },
            onAction = onLoginClick,
            modifier = modifier.padding(top = topContentPadding, bottom = bottomContentPadding),
        )
        return
    }

    val isRefreshing = (phase as? PagedContentPhase.Ready)?.refreshPhase == RefreshPhase.Pulling
    val refreshState = rememberPullToRefreshState()

    PullToRefreshBox(
        state = refreshState,
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = refreshState,
                isRefreshing = isRefreshing,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .graphicsLayer { translationY = indicatorOffsetPx() },
            )
        },
        modifier = modifier.fillMaxSize(),
    ) {
        when (phase) {
            PagedContentPhase.LoadingInitial -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                if (useListSkeleton) {
                    ForumListSkeleton(modifier = Modifier.padding(top = topContentPadding))
                } else {
                    ForumLoading(
                        modifier = Modifier.padding(
                            top = topContentPadding,
                            bottom = bottomContentPadding,
                        ),
                    )
                }
            }

            PagedContentPhase.AuthRequired -> Unit

            is PagedContentPhase.Error -> {
                LaunchedEffect(Unit) { onNearTopChanged(true) }
                ForumErrorState(
                    message = phase.message,
                    onRetry = onRefresh,
                    modifier = Modifier.padding(
                        top = topContentPadding,
                        bottom = bottomContentPadding,
                    ),
                )
            }

            is PagedContentPhase.Ready -> {
                if (phase.items.isEmpty()) {
                    LaunchedEffect(Unit) { onNearTopChanged(true) }
                    ForumEmptyState(
                        message = emptyMessage,
                        modifier = Modifier.padding(
                            top = topContentPadding,
                            bottom = bottomContentPadding,
                        ),
                    )
                } else {
                    key(paneKey) {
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
                        var handledScrollToTop by remember { mutableIntStateOf(scrollToTopSignal) }
                        LaunchedEffect(scrollToTopSignal) {
                            if (scrollToTopSignal > handledScrollToTop && phase.items.isNotEmpty()) {
                                handledScrollToTop = scrollToTopSignal
                                listState.animateScrollToItem(0)
                            } else {
                                handledScrollToTop = scrollToTopSignal
                            }
                        }
                        if (onLoadMore != null) {
                            val itemsCount = phase.items.size
                            val shouldLoadMore by remember(itemsCount, listState) {
                                derivedStateOf {
                                    val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                                    itemsCount > 0 && lastVisible >= itemsCount - 2
                                }
                            }
                            LaunchedEffect(shouldLoadMore, phase.nextCursor, itemsCount) {
                                if (shouldLoadMore && phase.nextCursor != null) {
                                    onLoadMore()
                                }
                            }
                        }

                        if (readyContent != null) {
                            readyContent(phase, listState)
                        } else if (listContent != null) {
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
                                listContent(phase)
                                if (onLoadMore != null && phase.items.isNotEmpty()) {
                                    item(key = "embedded_paged_footer") {
                                        val loadMoreError = (phase.paginationPhase as? PaginationPhase.Failed)?.message
                                        ForumLoadMoreFooter(
                                            isLoading = phase.paginationPhase is PaginationPhase.Loading,
                                            hasMore = phase.nextCursor != null,
                                            errorMessage = loadMoreError,
                                            onRetry = onLoadMore,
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
    }
}
