package me.ghui.v2er.v3.feature.node

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.NodeRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.NodeDetail
import me.ghui.v2er.v3.core.model.TopicSummary
import javax.inject.Inject

data class NodeTopicUiState(
    val nodeName: String = "",
    val nodeDetail: NodeDetail? = null,
    val topics: List<TopicSummary> = emptyList(),
    val totalTopics: Int = 0,
    val currentPage: Int = 1,
    val hasMore: Boolean = false,
    val isStarred: Boolean = false,
    val isIgnored: Boolean = false,
    val favoriteUrl: String? = null,
    val once: String? = null,
    val isLoggedIn: Boolean = false,
    val isInitialLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isMutating: Boolean = false,
    val errorMessage: String? = null,
    val loadMoreErrorMessage: String? = null,
    val titleOverviewTwoLines: Boolean = true,
    val highlightCommentCount: Boolean = false,
)

sealed interface NodeTopicEvent {
    data class ShowMessage(val message: String) : NodeTopicEvent
    data object RequireLogin : NodeTopicEvent
}

@HiltViewModel
class NodeTopicViewModel @Inject constructor(
    private val nodeRepository: NodeRepository,
    private val authRepository: AuthRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NodeTopicUiState())
    val uiState: StateFlow<NodeTopicUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<NodeTopicEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<NodeTopicEvent> = _events.asSharedFlow()

    private var loadedNodeKey: String? = null

    init {
        viewModelScope.launch {
            authRepository.session.collectLatest { session ->
                _uiState.update { it.copy(isLoggedIn = session?.isLoggedIn == true) }
            }
        }
        viewModelScope.launch {
            settingsRepository.settings.collectLatest { settings ->
                _uiState.update {
                    it.copy(
                        titleOverviewTwoLines = settings.titleOverviewTwoLines,
                        highlightCommentCount = settings.highlightCommentCount,
                    )
                }
            }
        }
    }

    fun load(nodeName: String, initialPage: Int = 1, force: Boolean = false) {
        val normalizedName = nodeName.trim()
        if (normalizedName.isEmpty()) return
        val safePage = initialPage.coerceAtLeast(1)
        val key = "$normalizedName#$safePage"
        if (!force && loadedNodeKey == key) return
        loadedNodeKey = key

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    nodeName = normalizedName,
                    isInitialLoading = it.topics.isEmpty() || it.nodeName != normalizedName,
                    isRefreshing = it.topics.isNotEmpty() && it.nodeName == normalizedName,
                    errorMessage = null,
                    loadMoreErrorMessage = null,
                )
            }
            fetchNodeAndTopics(nodeName = normalizedName, page = safePage, isRefresh = false)
        }
    }

    fun refresh() {
        val nodeName = _uiState.value.nodeName
        if (nodeName.isBlank()) return
        if (_uiState.value.isRefreshing) return

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshing = true,
                    errorMessage = null,
                    loadMoreErrorMessage = null,
                )
            }
            fetchNodeAndTopics(nodeName = nodeName, page = 1, isRefresh = true)
        }
    }

    fun loadMore() {
        val current = _uiState.value
        if (current.nodeName.isBlank() ||
            current.isInitialLoading ||
            current.isRefreshing ||
            current.isLoadingMore ||
            !current.hasMore
        ) {
            return
        }

        val nextPage = current.currentPage + 1
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true, loadMoreErrorMessage = null) }
            try {
                val pageResult = nodeRepository.getNodeTopics(current.nodeName, nextPage)
                val nodeTitle = _uiState.value.nodeDetail?.title.orEmpty()
                val enriched = enrichTopics(pageResult.items, nodeTitle)
                _uiState.update { state ->
                    val merged = (state.topics + enriched).distinctBy { it.id }
                    state.copy(
                        topics = merged,
                        totalTopics = pageResult.totalTopics.takeIf { it > 0 } ?: state.totalTopics,
                        currentPage = pageResult.page.coerceAtLeast(nextPage),
                        hasMore = pageResult.hasMore && enriched.isNotEmpty(),
                        favoriteUrl = pageResult.favoriteUrl ?: state.favoriteUrl,
                        once = pageResult.once ?: state.once,
                        isLoadingMore = false,
                        loadMoreErrorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingMore = false,
                        loadMoreErrorMessage = e.message?.ifBlank { null } ?: "加载更多失败",
                    )
                }
            }
        }
    }

    fun toggleStar() {
        val current = _uiState.value
        if (!current.isLoggedIn) {
            _events.tryEmit(NodeTopicEvent.RequireLogin)
            return
        }
        if (current.isMutating) return
        val favoriteUrl = current.favoriteUrl
        if (favoriteUrl.isNullOrBlank()) {
            _events.tryEmit(NodeTopicEvent.ShowMessage("当前无法操作收藏，请下拉刷新重试"))
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true) }
            try {
                val wasStarred = current.isStarred
                val ok = nodeRepository.starNode(
                    url = favoriteUrl,
                    referer = "https://www.v2ex.com/go/${current.nodeName}",
                )
                if (ok) {
                    val toggledUrl = flipFavoriteUrl(favoriteUrl)
                    _uiState.update {
                        it.copy(
                            isStarred = !wasStarred,
                            favoriteUrl = toggledUrl,
                            isMutating = false,
                        )
                    }
                    _events.tryEmit(
                        NodeTopicEvent.ShowMessage(if (!wasStarred) "已收藏节点" else "已取消收藏"),
                    )
                    // Quietly refresh page 1 to keep favoriteUrl & once accurate
                    runCatching { nodeRepository.getNodeTopics(current.nodeName, 1) }
                        .onSuccess { refreshed ->
                            _uiState.update { state ->
                                state.copy(
                                    isStarred = refreshed.isStarred,
                                    favoriteUrl = refreshed.favoriteUrl ?: state.favoriteUrl,
                                    once = refreshed.once ?: state.once,
                                )
                            }
                        }
                } else {
                    _uiState.update { it.copy(isMutating = false) }
                    _events.tryEmit(NodeTopicEvent.ShowMessage("操作失败，请稍后重试"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isMutating = false) }
                _events.tryEmit(
                    NodeTopicEvent.ShowMessage(e.message?.ifBlank { null } ?: "操作失败，请稍后重试"),
                )
            }
        }
    }

    fun toggleIgnore() {
        val current = _uiState.value
        if (!current.isLoggedIn) {
            _events.tryEmit(NodeTopicEvent.RequireLogin)
            return
        }
        if (current.isMutating) return

        val nodeId = current.nodeDetail?.id?.takeIf { it > 0 }?.toString()
        val once = current.once?.takeIf { it.isNotBlank() }
        if (nodeId == null || once == null) {
            _events.tryEmit(NodeTopicEvent.ShowMessage("缺少节点操作凭证，请下拉刷新重试"))
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isMutating = true) }
            try {
                val wasIgnored = current.isIgnored
                val resultPage = if (wasIgnored) {
                    nodeRepository.unignoreNode(
                        nodeId = nodeId,
                        once = once,
                        nodeName = current.nodeName,
                    )
                } else {
                    nodeRepository.ignoreNode(
                        nodeId = nodeId,
                        once = once,
                        nodeName = current.nodeName,
                    )
                }
                _uiState.update { state ->
                    state.copy(
                        isIgnored = !wasIgnored,
                        once = resultPage.once ?: state.once,
                        favoriteUrl = resultPage.favoriteUrl ?: state.favoriteUrl,
                        isMutating = false,
                    )
                }
                _events.tryEmit(
                    NodeTopicEvent.ShowMessage(if (!wasIgnored) "已忽略该节点" else "已取消忽略该节点"),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isMutating = false) }
                _events.tryEmit(
                    NodeTopicEvent.ShowMessage(e.message?.ifBlank { null } ?: "忽略操作失败"),
                )
            }
        }
    }

    private suspend fun fetchNodeAndTopics(
        nodeName: String,
        page: Int,
        isRefresh: Boolean,
    ) {
        try {
            val (detail, topicPage) = coroutineScope {
                val detailDeferred = async {
                    runCatching { nodeRepository.getNodeDetail(nodeName) }.getOrNull()
                }
                val topicsDeferred = async {
                    nodeRepository.getNodeTopics(nodeName, page)
                }
                detailDeferred.await() to topicsDeferred.await()
            }

            val resolvedDetail = detail ?: _uiState.value.nodeDetail
            val nodeTitle = resolvedDetail?.title.orEmpty()
            val enrichedTopics = enrichTopics(topicPage.items, nodeTitle)

            _uiState.update { state ->
                state.copy(
                    nodeName = nodeName,
                    nodeDetail = resolvedDetail,
                    topics = enrichedTopics,
                    totalTopics = topicPage.totalTopics.takeIf { it > 0 }
                        ?: resolvedDetail?.topicsCount
                        ?: state.totalTopics,
                    currentPage = topicPage.page.coerceAtLeast(page),
                    hasMore = topicPage.hasMore,
                    isStarred = topicPage.isStarred,
                    favoriteUrl = topicPage.favoriteUrl,
                    once = topicPage.once,
                    isInitialLoading = false,
                    isRefreshing = false,
                    errorMessage = null,
                    loadMoreErrorMessage = null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = e.message?.ifBlank { null } ?: "加载节点失败，请稍后重试"
            val hasExisting = _uiState.value.topics.isNotEmpty()
            _uiState.update { state ->
                state.copy(
                    isInitialLoading = false,
                    isRefreshing = false,
                    errorMessage = if (isRefresh && hasExisting) null else message,
                )
            }
            if (isRefresh && hasExisting) {
                _events.tryEmit(NodeTopicEvent.ShowMessage(message))
            }
        }
    }

    private fun enrichTopics(
        items: List<TopicSummary>,
        nodeTitle: String,
    ): List<TopicSummary> {
        if (nodeTitle.isBlank()) return items
        return items.map { topic ->
            if (topic.nodeTitle.isBlank() || topic.nodeTitle == topic.nodeName) {
                topic.copy(nodeTitle = nodeTitle)
            } else {
                topic
            }
        }
    }

    private fun flipFavoriteUrl(url: String): String = when {
        url.contains("/unfavorite/node/") -> url.replace("/unfavorite/node/", "/favorite/node/")
        url.contains("/favorite/node/") -> url.replace("/favorite/node/", "/unfavorite/node/")
        else -> url
    }
}
