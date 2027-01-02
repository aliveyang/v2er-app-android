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
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

/**
 * 全原生话题详情 ViewModel：加载主帖与楼层、页码/楼层切片分页、收藏、点赞与回复。
 *
 * - 首次加载（非指定楼层）采用并行 SWR：fresh 缓存 0 网络请求；stale/磁盘快照与网络回源并行执行；
 * - 任何用户写操作（收藏/点赞/回复/翻页）都会递增 [mutationVersion] 并取消进行中的后台 SWR 刷新，
 *   防止迟到的旧首屏响应覆盖用户操作结果；
 * - 收藏/主帖点赞/回帖点赞各自持有独立锁，互不阻塞；
 * - 回复弹层开合与错误状态由 ViewModel 托管，与通用 Snackbar 通知解耦，杜绝通知劫持。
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

    val siteId: SiteId = savedStateHandle.resolveSiteId(ARG_SITE_ID, siteRegistry)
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
        val isBookmarking: Boolean = false,
        val isLikingTopic: Boolean = false,
        val likingPostIds: Set<String> = emptySet(),
        val isSubmittingReply: Boolean = false,
        val isReplySheetOpen: Boolean = false,
        val replyErrorMessage: String? = null,
        val errorMessage: String? = null,
        val noticeMessage: String? = null,
        val isBookmarked: Boolean = false,
        val isTopicLiked: Boolean = false,
        val isLoggedIn: Boolean = false,
        val replyText: String = "",
        val replyTarget: PostItem? = null,
    ) {
        val isActionInProgress: Boolean
            get() = isBookmarking || isLikingTopic || likingPostIds.isNotEmpty()
    }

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
    private val activeMutationJobs = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    private var loadSeq: Long = 0L
    private var loadMoreSeq: Long = 0L
    private var accountEpoch: Long = 0L
    private var mutationVersion: Long = 0L
    private var isBackgroundRevalidating: Boolean = false

    init {
        viewModelScope.launch {
            var initialized = false
            var previousAccount: UserAccount? = null
            preferencesStore.observeAccount(siteId).collect { account ->
                val accountChanged = initialized && (
                    previousAccount?.username != account?.username ||
                        previousAccount?.userId != account?.userId
                    )
                val loggedOutOrSwitched = accountChanged && (account == null || previousAccount != null)
                initialized = true
                previousAccount = account
                _state.update { current ->
                    if (account == null || loggedOutOrSwitched) {
                        current.copy(
                            isLoggedIn = account != null,
                            isReplySheetOpen = false,
                            replyErrorMessage = null,
                            replyText = if (loggedOutOrSwitched) "" else current.replyText,
                            replyTarget = if (loggedOutOrSwitched) null else current.replyTarget,
                        )
                    } else {
                        current.copy(isLoggedIn = true)
                    }
                }
                // 登录态切换（登出/换号/登录后）取消旧账号在途写操作并刷新帖子交互状态，避免残留旧账号的收藏/点赞/回复态。
                if (accountChanged) {
                    accountEpoch++
                    activeMutationJobs.toList().forEach { it.cancel() }
                    activeMutationJobs.clear()
                    load()
                }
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
        val mySeq = ++loadSeq
        loadMoreSeq++
        val startMutationVersion = mutationVersion
        isBackgroundRevalidating = false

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
            isBackgroundRevalidating = true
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
            var diskJob: Job? = null
            try {
                if (allowCache && cachedStale == null) {
                    val coordinator = cacheCoordinator!!
                    // 磁盘快照读取与网络回源并行，避免磁盘 I/O 阻塞网络发包。
                    diskJob = launch {
                        val diskSnapshot = suspendRunCatching {
                            coordinator.diskCache.getTopic(siteId, topicId)
                        }.getOrNull() ?: return@launch
                        if (loadSeq != mySeq ||
                            mutationVersion != startMutationVersion ||
                            epochFor(siteId) != epoch ||
                            _state.value.detail != null
                        ) {
                            return@launch
                        }
                        isBackgroundRevalidating = true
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
                diskJob?.cancel()
                if (loadSeq != mySeq ||
                    mutationVersion != startMutationVersion ||
                    epochFor(siteId) != epoch
                ) {
                    if (loadSeq == mySeq) {
                        isBackgroundRevalidating = false
                        _state.update { if (it.isLoading) it.copy(isLoading = false) else it }
                    }
                    return@launch
                }
                isBackgroundRevalidating = false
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
                diskJob?.cancel()
                throw cancel
            } catch (error: Throwable) {
                diskJob?.cancel()
                if (loadSeq != mySeq || epochFor(siteId) != epoch) {
                    if (loadSeq == mySeq) {
                        isBackgroundRevalidating = false
                        _state.update { if (it.isLoading) it.copy(isLoading = false) else it }
                    }
                    return@launch
                }
                val wasBackground = isBackgroundRevalidating
                isBackgroundRevalidating = false
                val message = error.toUserMessage()
                _state.update { current ->
                    if (current.detail != null) {
                        current.copy(
                            isLoading = false,
                            errorMessage = null,
                            noticeMessage = if (wasBackground) current.noticeMessage else message,
                        )
                    } else {
                        current.copy(isLoading = false, errorMessage = message)
                    }
                }
            }
        }
    }

    private fun cancelBackgroundRevalidationForUserAction() {
        mutationVersion++
        if (isBackgroundRevalidating) {
            isBackgroundRevalidating = false
            loadSeq++
            loadJob?.cancel()
            loadJob = null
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
        cancelBackgroundRevalidationForUserAction()
        loadMoreJob?.cancel()
        val myMoreSeq = ++loadMoreSeq
        _state.update { it.copy(isLoadingMore = true, loadMoreFailed = false) }
        loadMoreJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.topic.getMorePosts(topicId, cursor)
                }
                _state.update { state ->
                    if (loadMoreSeq != myMoreSeq || state.nextCursor != cursor) {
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
                    if (loadMoreSeq != myMoreSeq || state.nextCursor != cursor) {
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
        if (current.isBookmarking) return
        val site = siteRegistry.find(siteId) ?: return
        val target = !current.isBookmarked
        cancelBackgroundRevalidationForUserAction()
        runTopicMutation(
            onStart = { it.copy(isBookmarking = true) },
            onFinish = { it.copy(isBookmarking = false) },
            execute = { site.topic.setBookmarked(topicId, target) },
            defaultSuccessMessage = if (target) "已收藏" else "已取消收藏",
            onSuccessState = { state ->
                state.copy(
                    isBookmarked = target,
                    detail = state.detail?.let { detail ->
                        detail.copy(interaction = detail.interaction.copy(isBookmarked = target))
                    },
                )
            },
            onSuccessInvalidate = { cacheCoordinator?.onBookmarkToggled(siteId, topicId) },
        )
    }

    fun toggleTopicLike() {
        val current = _state.value
        if (current.isLikingTopic) return
        if (current.isTopicLiked) {
            _state.update { it.copy(noticeMessage = "已经赞过了") }
            return
        }
        val site = siteRegistry.find(siteId) ?: return
        cancelBackgroundRevalidationForUserAction()
        runTopicMutation(
            onStart = { it.copy(isLikingTopic = true) },
            onFinish = { it.copy(isLikingTopic = false) },
            execute = { site.topic.likeTopic(topicId) },
            defaultSuccessMessage = "已点赞",
            onSuccessState = { state ->
                state.copy(
                    isTopicLiked = true,
                    detail = state.detail?.let { detail ->
                        detail.copy(
                            likeCount = detail.likeCount + 1,
                            interaction = detail.interaction.copy(isLiked = true),
                        )
                    },
                )
            },
            onSuccessInvalidate = { cacheCoordinator?.onTopicLiked(siteId, topicId) },
        )
    }

    fun likePost(postId: String) {
        val current = _state.value
        if (postId in current.likingPostIds) return
        val target = current.posts.firstOrNull { it.id == postId } ?: return
        if (target.isLiked) {
            _state.update { it.copy(noticeMessage = "已经赞过了") }
            return
        }
        val site = siteRegistry.find(siteId) ?: return
        cancelBackgroundRevalidationForUserAction()
        runTopicMutation(
            onStart = { it.copy(likingPostIds = it.likingPostIds + postId) },
            onFinish = { it.copy(likingPostIds = it.likingPostIds - postId) },
            execute = { site.topic.likePost(topicId, postId) },
            defaultSuccessMessage = "已点赞",
            onSuccessState = { state ->
                state.copy(
                    posts = state.posts.map { post ->
                        if (post.id == postId) {
                            post.copy(isLiked = true, likeCount = post.likeCount + 1)
                        } else {
                            post
                        }
                    },
                )
            },
            onSuccessInvalidate = { cacheCoordinator?.onTopicLiked(siteId, topicId) },
        )
    }

    private fun runTopicMutation(
        onStart: (UiState) -> UiState,
        onFinish: (UiState) -> UiState,
        execute: suspend () -> ActionFeedback,
        defaultSuccessMessage: String,
        onSuccessState: (UiState) -> UiState,
        onSuccessInvalidate: suspend () -> Unit,
    ) {
        val startAccountEpoch = accountEpoch
        _state.update(onStart)
        val job = viewModelScope.launch {
            try {
                val feedback = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    execute()
                }
                if (accountEpoch != startAccountEpoch) {
                    _state.update(onFinish)
                    return@launch
                }
                _state.update { state ->
                    val cleared = onFinish(state)
                    if (feedback.success) {
                        onSuccessState(cleared).copy(
                            noticeMessage = feedback.message.ifBlank { defaultSuccessMessage },
                        )
                    } else {
                        cleared.copy(
                            noticeMessage = feedback.message.ifBlank { "操作失败" },
                        )
                    }
                }
                if (feedback.success) {
                    safelyInvalidate(onSuccessInvalidate)
                }
            } catch (cancel: CancellationException) {
                _state.update(onFinish)
                throw cancel
            } catch (error: Throwable) {
                if (accountEpoch != startAccountEpoch) {
                    _state.update(onFinish)
                } else {
                    _state.update { onFinish(it).copy(noticeMessage = error.toUserMessage()) }
                }
            }
        }
        activeMutationJobs += job
        job.invokeOnCompletion { activeMutationJobs.remove(job) }
    }

    fun openReplyComposer(target: PostItem? = null) {
        _state.update {
            it.copy(
                isReplySheetOpen = true,
                replyErrorMessage = null,
                replyTarget = target ?: it.replyTarget,
            )
        }
    }

    fun closeReplyComposer() {
        _state.update { it.copy(isReplySheetOpen = false, replyErrorMessage = null) }
    }

    fun onReplyTextChange(text: String) {
        _state.update { it.copy(replyText = text, replyErrorMessage = null) }
    }

    fun startReply(post: PostItem) {
        _state.update {
            it.copy(
                replyTarget = post,
                isReplySheetOpen = true,
                replyErrorMessage = null,
            )
        }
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
        val startAccountEpoch = accountEpoch
        cancelBackgroundRevalidationForUserAction()
        _state.update { it.copy(isSubmittingReply = true, replyErrorMessage = null) }
        val job = viewModelScope.launch {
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
                if (accountEpoch != startAccountEpoch) {
                    _state.update { it.copy(isSubmittingReply = false) }
                    return@launch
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
                        isReplySheetOpen = false,
                        replyErrorMessage = null,
                        detail = state.detail?.let { detail ->
                            detail.copy(replyCount = detail.replyCount + 1)
                        },
                        noticeMessage = if (isLastPage) "回复成功" else "回复成功，已发布到末尾",
                    )
                }
                safelyInvalidate { cacheCoordinator?.onTopicReplied(siteId, topicId) }
            } catch (cancel: CancellationException) {
                _state.update { it.copy(isSubmittingReply = false) }
                throw cancel
            } catch (error: Throwable) {
                if (accountEpoch != startAccountEpoch) {
                    _state.update { it.copy(isSubmittingReply = false) }
                } else {
                    val message = error.toUserMessage()
                    _state.update { state ->
                        state.copy(
                            isSubmittingReply = false,
                            replyErrorMessage = if (state.isReplySheetOpen) message else null,
                            noticeMessage = if (state.isReplySheetOpen) state.noticeMessage else message,
                        )
                    }
                }
            }
        }
        activeMutationJobs += job
        job.invokeOnCompletion { activeMutationJobs.remove(job) }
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
