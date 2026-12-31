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
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.network.ChallengeBridge
import javax.inject.Inject

/**
 * 全原生话题详情 ViewModel：加载主帖与楼层、页码/楼层切片分页、收藏、点赞与回复。
 */
@HiltViewModel
class ForumTopicViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
) : ViewModel() {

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
        _state.update {
            it.copy(
                isLoading = true,
                isLoadingMore = false,
                loadMoreFailed = false,
                errorMessage = null,
            )
        }
        loadJob = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge) {
                    site.topic.getTopicDetail(topicId, initialFloor)
                }
                val detail = page.detail
                _state.update { current ->
                    current.copy(
                        detail = detail,
                        posts = page.posts.items,
                        nextCursor = page.posts.nextCursor,
                        totalFloors = page.totalFloors,
                        isBookmarked = detail.interaction.isBookmarked,
                        isTopicLiked = detail.interaction.isLiked,
                        isLoading = false,
                        loadMoreFailed = false,
                        errorMessage = null,
                    )
                }
                runCatching { preferencesStore.markTopicRead(siteId, topicId) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                _state.update {
                    it.copy(isLoading = false, errorMessage = error.toUserMessage())
                }
            }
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
                val page = runWithChallengeRetry(challengeBridge) {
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
                val feedback = runWithChallengeRetry(challengeBridge) {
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
                val feedback = runWithChallengeRetry(challengeBridge) {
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
                val feedback = runWithChallengeRetry(challengeBridge) {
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
                val post = runWithChallengeRetry(challengeBridge) {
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

    companion object {
        const val ARG_SITE_ID = "siteId"
        const val ARG_TOPIC_ID = "topicId"
        const val ARG_INITIAL_FLOOR = "initialFloor"
    }
}
