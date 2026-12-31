package me.ghui.v2er.v4.feature.forum

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

/**
 * 全原生话题详情 ViewModel：加载主帖与楼层、页码/楼层切片分页、收藏、点赞与回复。
 *
 * 首次加载（非指定楼层）接入 SWR：fresh 缓存直接渲染 0 网络请求；stale/磁盘快照先渲染再
 * 后台静默刷新；回复/收藏/点赞成功后通过 [MultiSiteCacheCoordinator] 失效相关缓存。
 */
@HiltViewModel
class ForumTopicViewModel private constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
    private val cacheCoordinator: MultiSiteCacheCoordinator?,
    private val sessionGeneration: SiteSessionGeneration?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        siteRegistry: SiteRegistry,
        preferencesStore: MultiSitePreferencesStore,
        challengeBridge: ChallengeBridge,
        cacheCoordinator: MultiSiteCacheCoordinator,
        sessionGeneration: SiteSessionGeneration,
    ) : this(
        savedStateHandle = savedStateHandle,
        siteRegistry = siteRegistry,
        preferencesStore = preferencesStore,
        challengeBridge = challengeBridge,
        cacheCoordinator = cacheCoordinator,
        sessionGeneration = sessionGeneration,
        marker = Unit,
    )

    /** 单测用：可显式传入缓存协调器/会话代际（可为 null）。 */
    internal constructor(
        savedStateHandle: SavedStateHandle,
        siteRegistry: SiteRegistry,
        preferencesStore: MultiSitePreferencesStore,
        challengeBridge: ChallengeBridge,
        cacheCoordinator: MultiSiteCacheCoordinator?,
        sessionGeneration: SiteSessionGeneration?,
        @Suppress("UNUSED_PARAMETER") testMarker: Int = 0,
    ) : this(
        savedStateHandle = savedStateHandle,
        siteRegistry = siteRegistry,
        preferencesStore = preferencesStore,
        challengeBridge = challengeBridge,
        cacheCoordinator = cacheCoordinator,
        sessionGeneration = sessionGeneration,
        marker = Unit,
    )

    /** 兼容既有单测/调用方的无缓存构造。 */
    constructor(
        savedStateHandle: SavedStateHandle,
        siteRegistry: SiteRegistry,
        preferencesStore: MultiSitePreferencesStore,
        challengeBridge: ChallengeBridge,
    ) : this(
        savedStateHandle = savedStateHandle,
        siteRegistry = siteRegistry,
        preferencesStore = preferencesStore,
        challengeBridge = challengeBridge,
        cacheCoordinator = null,
        sessionGeneration = null,
        marker = Unit,
    )

    val siteId: SiteId = savedStateHandle.get<String>(ARG_SITE_ID)
        ?.takeIf { it.isNotBlank() }
        ?.let { raw -> runCatching { SiteId(raw) }.getOrNull() }
        ?: siteRegistry.sites.firstOrNull()?.descriptor?.id
        ?: SiteId.V2EX

    val topicId: String = savedStateHandle.get<String>(ARG_TOPIC_ID).orEmpty()

    val initialFloor: Int? = savedStateHandle.get<Int>(ARG_INITIAL_FLOOR)

    data class UiState(
        val siteId: SiteId,
        val topicId: String,
        val siteName: String = "",
        val capabilities: SiteCapabilities = SiteCapabilities(),
        val supportsMembers: Boolean = false,
        val detail: TopicDetail? = null,
        val posts: List<PostItem> = emptyList(),
        val nextCursor: PageCursor? = null,
        val totalFloors: Int? = null,
        val isLoading: Boolean = true,
        val isLoadingMore: Boolean = false,
        val loadMoreFailed: Boolean = false,
        val isActionInProgress: Boolean = false,
        val isSubmittingReply: Boolean = false,
        val errorMessage: String? = null,
        val noticeMessage: String? = null,
        val isBookmarked: Boolean = false,
        val isTopicLiked: Boolean = false,
        val isLoggedIn: Boolean = false,
        val replyText: String = "",
        val replyTarget: PostItem? = null,
    )

    private val _state = MutableStateFlow(
        UiState(
            siteId = siteId,
            topicId = topicId,
            siteName = siteRegistry.find(siteId)?.descriptor?.displayName.orEmpty(),
            capabilities = siteRegistry.find(siteId)?.descriptor?.capabilities ?: SiteCapabilities(),
            supportsMembers = siteRegistry.find(siteId)?.members != null,
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        viewModelScope.launch {
            preferencesStore.observeAccount(siteId).collect { account ->
                _state.update { it.copy(isLoggedIn = account != null) }
            }
        }
        load()
    }

    fun load() {
        val site = siteRegistry.find(siteId)
        if (site == null) {
            _state.update { it.copy(isLoading = false, errorMessage = "站点未注册") }
            return
        }
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null

        val allowCache = initialFloor == null && cacheCoordinator != null
        val cachedFresh = if (allowCache) {
            cacheCoordinator?.topicCache?.getFresh(siteId, topicId)
        } else {
            null
        }
        if (cachedFresh != null) {
            applyTopicPage(cachedFresh, isLoading = false)
            viewModelScope.launch {
                suspendRunCatching { preferencesStore.markTopicRead(siteId, topicId) }
            }
            return
        }
        val cachedStale = if (allowCache) {
            cacheCoordinator?.topicCache?.getStale(siteId, topicId)
        } else {
            null
        }
        if (cachedStale != null) {
            applyTopicPage(cachedStale, isLoading = false)
        }
        _state.update {
            it.copy(
                isLoading = cachedStale == null,
                isLoadingMore = false,
                loadMoreFailed = false,
                errorMessage = null,
            )
        }
        loadJob = viewModelScope.launch {
            val epoch = epochFor(siteId)
            try {
                if (allowCache && cachedStale == null) {
                    val diskSnapshot = cacheCoordinator?.diskCache?.getTopic(siteId, topicId)
                    if (diskSnapshot != null && epochFor(siteId) == epoch) {
                        applyTopicPage(diskSnapshot, isLoading = false)
                    }
                }
                val request: suspend () -> TopicDetailPage = {
                    runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                        site.topic.getTopicDetail(topicId, initialFloor)
                    }
                }
                val page = if (allowCache) {
                    cacheCoordinator?.deduplicator?.execute(
                        siteId = siteId,
                        epoch = epoch,
                        key = "topic:$topicId",
                        block = request,
                    ) ?: request()
                } else {
                    request()
                }
                if (epochFor(siteId) != epoch) return@launch
                applyTopicPage(page, isLoading = false)
                if (allowCache) {
                    cacheCoordinator?.let { coordinator ->
                        coordinator.topicCache.put(
                            siteId = siteId,
                            topicId = topicId,
                            page = page,
                            expectedEpoch = epoch,
                        )
                        viewModelScope.launch {
                            if (coordinator.epochManager.currentEpoch(siteId) != epoch) return@launch
                            suspendRunCatching {
                                coordinator.diskCache.putTopic(
                                    siteId = siteId,
                                    topicId = topicId,
                                    page = page,
                                    expectedEpoch = epoch,
                                    epochManager = coordinator.epochManager,
                                )
                            }
                        }
                    }
                }
                suspendRunCatching { preferencesStore.markTopicRead(siteId, topicId) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (epochFor(siteId) != epoch) return@launch
                _state.update {
                    it.copy(isLoading = false, errorMessage = error.toUserMessage())
                }
            }
        }
    }

    private fun epochFor(siteId: SiteId): Long =
        cacheCoordinator?.epochManager?.currentEpoch(siteId) ?: 0L

    private fun applyTopicPage(page: TopicDetailPage, isLoading: Boolean) {
        val detail = page.detail
        _state.update { current ->
            current.copy(
                detail = detail,
                posts = page.posts.items,
                nextCursor = page.posts.nextCursor,
                totalFloors = page.totalFloors,
                isBookmarked = detail.interaction.isBookmarked,
                isTopicLiked = detail.interaction.isLiked,
                isLoading = isLoading,
                isLoadingMore = false,
                loadMoreFailed = false,
                errorMessage = null,
            )
        }
    }

    fun loadMorePosts() {
        val site = siteRegistry.find(siteId) ?: return
        val current = _state.value
        val cursor = current.nextCursor ?: return
        if (current.isLoadingMore || current.isLoading) return
        loadMoreJob?.cancel()
        _state.update { it.copy(isLoadingMore = true, loadMoreFailed = false) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.topic.getMorePosts(topicId, cursor)
                }
                _state.update { state ->
                    if (state.nextCursor != cursor) {
                        state
                    } else {
                        val seen = state.posts.mapTo(HashSet()) { post -> post.id }
                        val merged = state.posts + page.items.filter { post -> seen.add(post.id) }
                        state.copy(
                            posts = merged,
                            nextCursor = page.nextCursor,
                            isLoadingMore = false,
                            loadMoreFailed = false,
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
                    } else {
                        state.copy(
                            isLoadingMore = false,
                            loadMoreFailed = true,
                            noticeMessage = message,
                        )
                    }
                }
            }
        }
    }

    fun toggleBookmark() {
        val current = _state.value
        if (current.isActionInProgress) return
        val site = siteRegistry.find(siteId) ?: return
        val target = !current.isBookmarked
        _state.update { it.copy(isActionInProgress = true) }
        viewModelScope.launch {
            try {
                val feedback = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.topic.setBookmarked(topicId, target)
                }
                _state.update { state ->
                    if (feedback.success) {
                        state.copy(
                            isBookmarked = target,
                            isActionInProgress = false,
                            detail = state.detail?.let { detail ->
                                detail.copy(interaction = detail.interaction.copy(isBookmarked = target))
                            },
                            noticeMessage = feedback.message.ifBlank {
                                if (target) "已收藏" else "已取消收藏"
                            },
                        )
                    } else {
                        state.copy(
                            isActionInProgress = false,
                            noticeMessage = feedback.message.ifBlank { "操作失败" },
                        )
                    }
                }
                if (feedback.success) {
                    safelyInvalidate { cacheCoordinator?.onBookmarkToggled(siteId, topicId) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(isActionInProgress = false, noticeMessage = error.toUserMessage())
                }
            }
        }
    }

    fun toggleTopicLike() {
        val current = _state.value
        if (current.isActionInProgress) return
        if (current.isTopicLiked) {
            _state.update { it.copy(noticeMessage = "已经赞过了") }
            return
        }
        val site = siteRegistry.find(siteId) ?: return
        _state.update { it.copy(isActionInProgress = true) }
        viewModelScope.launch {
            try {
                val feedback = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.topic.likeTopic(topicId)
                }
                _state.update { state ->
                    if (feedback.success) {
                        state.copy(
                            isTopicLiked = true,
                            isActionInProgress = false,
                            detail = state.detail?.let { detail ->
                                detail.copy(
                                    likeCount = detail.likeCount + 1,
                                    interaction = detail.interaction.copy(isLiked = true),
                                )
                            },
                            noticeMessage = feedback.message.ifBlank { "已点赞" },
                        )
                    } else {
                        state.copy(
                            isActionInProgress = false,
                            noticeMessage = feedback.message.ifBlank { "操作失败" },
                        )
                    }
                }
                if (feedback.success) {
                    safelyInvalidate { cacheCoordinator?.onTopicLiked(siteId, topicId) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(isActionInProgress = false, noticeMessage = error.toUserMessage())
                }
            }
        }
    }

    fun likePost(postId: String) {
        val current = _state.value
        if (current.isActionInProgress) return
        val target = current.posts.firstOrNull { it.id == postId } ?: return
        if (target.isLiked) {
            _state.update { it.copy(noticeMessage = "已经赞过了") }
            return
        }
        val site = siteRegistry.find(siteId) ?: return
        _state.update { it.copy(isActionInProgress = true) }
        viewModelScope.launch {
            try {
                val feedback = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.topic.likePost(topicId, postId)
                }
                _state.update { state ->
                    if (feedback.success) {
                        state.copy(
                            isActionInProgress = false,
                            posts = state.posts.map { post ->
                                if (post.id == postId) {
                                    post.copy(isLiked = true, likeCount = post.likeCount + 1)
                                } else {
                                    post
                                }
                            },
                            noticeMessage = feedback.message.ifBlank { "已点赞" },
                        )
                    } else {
                        state.copy(
                            isActionInProgress = false,
                            noticeMessage = feedback.message.ifBlank { "操作失败" },
                        )
                    }
                }
                if (feedback.success) {
                    safelyInvalidate { cacheCoordinator?.onTopicLiked(siteId, topicId) }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(isActionInProgress = false, noticeMessage = error.toUserMessage())
                }
            }
        }
    }

    fun onReplyTextChange(text: String) {
        _state.update { it.copy(replyText = text) }
    }

    fun startReply(post: PostItem) {
        _state.update { it.copy(replyTarget = post) }
    }

    fun clearReplyTarget() {
        _state.update { it.copy(replyTarget = null) }
    }

    fun submitReply() {
        val current = _state.value
        val content = current.replyText.trim()
        if (content.isEmpty() || current.isSubmittingReply) return
        val site = siteRegistry.find(siteId) ?: return
        val target = current.replyTarget
        _state.update { it.copy(isSubmittingReply = true) }
        viewModelScope.launch {
            try {
                val draft = ReplyDraft(
                    topicId = topicId,
                    content = content,
                    replyToPostId = target?.id,
                    replyToFloor = target?.floor,
                )
                val post = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.topic.reply(draft)
                }
                _state.update { state ->
                    val isLastPage = state.nextCursor == null
                    val updatedPosts = if (isLastPage) {
                        state.posts.filterNot { it.id == post.id } + post
                    } else {
                        state.posts
                    }
                    state.copy(
                        posts = updatedPosts,
                        replyText = "",
                        replyTarget = null,
                        isSubmittingReply = false,
                        detail = state.detail?.let { detail ->
                            detail.copy(replyCount = detail.replyCount + 1)
                        },
                        noticeMessage = if (isLastPage) "回复成功" else "回复成功，已发布到末尾",
                    )
                }
                safelyInvalidate { cacheCoordinator?.onTopicReplied(siteId, topicId) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(isSubmittingReply = false, noticeMessage = error.toUserMessage())
                }
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(noticeMessage = null) }
    }

    private suspend fun safelyInvalidate(block: suspend () -> Unit) {
        try {
            block()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // 缓存失效失败不应覆盖主操作成功反馈。
        }
    }

    companion object {
        const val ARG_SITE_ID = "siteId"
        const val ARG_TOPIC_ID = "topicId"
        const val ARG_INITIAL_FLOOR = "initialFloor"
    }
}
