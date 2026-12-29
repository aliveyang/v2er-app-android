package me.ghui.v2er.v3.feature.topic

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.EditorRepository
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.data.repository.TopicRepository
import me.ghui.v2er.v3.core.model.ReplySortOrder
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.TopicReply
import javax.inject.Inject

@HiltViewModel
class TopicViewModel @Inject constructor(
    private val topicRepository: TopicRepository,
    private val editorRepository: EditorRepository,
    private val imgurRepository: ImgurRepository,
    private val settingsRepository: SettingsRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TopicUiState())
    val uiState: StateFlow<TopicUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<TopicUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<TopicUiEvent> = _events.asSharedFlow()

    private var loadedTopicId: String? = null
    private var fetchJob: Job? = null
    private var draftSaveJob: Job? = null

    init {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { state ->
                    state.copy(
                        settings = settings,
                        isScanInReverse = settings.reverseReplyOrder,
                    )
                }
            }
        }
        viewModelScope.launch {
            authRepository.session.collect { session ->
                _uiState.update { it.copy(isLoggedIn = session?.isLoggedIn == true) }
            }
        }
    }

    fun loadTopic(topicId: String, forceRefresh: Boolean = false) {
        val normalizedId = topicId.trim()
        if (normalizedId.isEmpty()) return
        if (!forceRefresh && loadedTopicId == normalizedId && _uiState.value.detail != null) {
            return
        }

        val isNewTopic = loadedTopicId != normalizedId
        loadedTopicId = normalizedId
        fetchJob?.cancel()

        if (isNewTopic) {
            restoreReplyDraft(normalizedId)
        }

        val cached = if (!forceRefresh) topicRepository.getCachedTopic(normalizedId, page = 1) else null
        if (cached != null) {
            _uiState.update { state ->
                val participants = collectParticipants(cached)
                state.copy(
                    topicId = normalizedId,
                    detail = cached.detail,
                    replies = cached.replies,
                    actionState = cached.actionState,
                    currentPage = cached.currentPage,
                    totalPages = cached.totalPages,
                    isLoading = false,
                    isRefreshing = false,
                    isShowingCachedTopic = true,
                    isSyncingFresh = true,
                    errorMessage = null,
                    loadMoreError = null,
                    mentionSuggestions = MentionAutocomplete.filterSuggestions(state.replyInput, participants),
                )
            }
        } else {
            _uiState.update { state ->
                state.copy(
                    topicId = normalizedId,
                    isLoading = state.detail == null,
                    isRefreshing = forceRefresh && state.detail != null,
                    isSyncingFresh = true,
                    errorMessage = null,
                    loadMoreError = null,
                )
            }
        }

        fetchJob = viewModelScope.launch {
            try {
                val fresh = topicRepository.fetchTopic(normalizedId, page = 1)
                applyFreshTopicPage(fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "加载主题失败"
                val hasContent = _uiState.value.detail != null
                _uiState.update { state ->
                    state.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isSyncingFresh = false,
                        errorMessage = if (hasContent) null else msg,
                    )
                }
                if (hasContent) {
                    emitSnackbar(msg)
                }
            }
        }
    }

    fun refresh() {
        val id = _uiState.value.topicId.ifBlank { loadedTopicId.orEmpty() }
        if (id.isNotBlank()) {
            loadTopic(id, forceRefresh = true)
        }
    }

    fun loadNextPage() {
        val state = _uiState.value
        if (state.topicId.isBlank() || state.isLoadingMore || !state.hasMorePages) return
        val nextPage = state.currentPage + 1
        _uiState.update { it.copy(isLoadingMore = true, loadMoreError = null) }

        viewModelScope.launch {
            try {
                val next = topicRepository.fetchTopic(state.topicId, page = nextPage)
                _uiState.update { current ->
                    val merged = mergeReplies(current.replies, next.replies)
                    val updated = current.copy(
                        detail = next.detail,
                        replies = merged,
                        actionState = next.actionState,
                        currentPage = next.currentPage,
                        totalPages = maxOf(current.totalPages, next.totalPages),
                        isLoadingMore = false,
                        loadMoreError = null,
                        isShowingCachedTopic = false,
                        isSyncingFresh = false,
                    )
                    updated.copy(
                        mentionSuggestions = MentionAutocomplete.filterSuggestions(
                            updated.replyInput,
                            updated.participants,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingMore = false,
                        loadMoreError = e.message?.takeIf { m -> m.isNotBlank() } ?: "加载更多失败",
                    )
                }
            }
        }
    }

    fun setReplySortOrder(order: ReplySortOrder) {
        _uiState.update { it.copy(replySortOrder = order) }
    }

    fun toggleScanInReverse() {
        val nextValue = !_uiState.value.isScanInReverse
        _uiState.update { it.copy(isScanInReverse = nextValue) }
        viewModelScope.launch {
            runCatching { settingsRepository.updateReverseReplyOrder(nextValue) }
        }
    }

    fun setReplyBarExpanded(expanded: Boolean) {
        _uiState.update { it.copy(isReplyBarExpanded = expanded) }
    }

    fun updateReplyInput(text: String) {
        _uiState.update { state ->
            state.copy(
                replyInput = text,
                mentionSuggestions = MentionAutocomplete.filterSuggestions(text, state.participants),
            )
        }
        scheduleDraftSave(text)
    }

    fun selectMentionSuggestion(username: String) {
        val current = _uiState.value.replyInput
        val nextText = MentionAutocomplete.applyMention(current, username)
        updateReplyInput(nextText)
    }

    fun mentionUserInReply(username: String) {
        val clean = username.trim()
        if (clean.isEmpty()) return
        val current = _uiState.value.replyInput
        val prefix = if (current.isNotEmpty() && !current.last().isWhitespace()) "$current " else current
        val nextText = "$prefix@$clean "
        _uiState.update {
            it.copy(
                isReplyBarExpanded = true,
                replyInput = nextText,
                mentionSuggestions = emptyList(),
            )
        }
        scheduleDraftSave(nextText)
    }

    fun openMentionedReplies(username: String) {
        val clean = username.trim()
        if (clean.isEmpty()) return
        _uiState.update { it.copy(mentionedSheetMember = clean) }
    }

    fun dismissMentionedReplies() {
        _uiState.update { it.copy(mentionedSheetMember = null) }
    }

    fun sendReply() {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = true)) return
        val content = state.replyInput.trim()
        if (content.isEmpty()) {
            emitSnackbar("回复内容不能为空")
            return
        }
        if (state.isSendingReply) return

        _uiState.update { it.copy(isSendingReply = true) }
        viewModelScope.launch {
            try {
                val updatedPage = topicRepository.replyTopic(
                    topicId = state.topicId,
                    content = content,
                    once = state.actionState.once,
                )
                if (updatedPage.detail.hasProblem) {
                    val problem = updatedPage.detail.problemTips.firstOrNull()
                        ?: updatedPage.detail.problemTitle.ifBlank { "回复失败" }
                    _uiState.update { it.copy(isSendingReply = false) }
                    emitSnackbar(problem)
                    return@launch
                }
                draftSaveJob?.cancel()
                runCatching { editorRepository.clearReplyDraft(state.topicId) }
                applyFreshTopicPage(
                    page = updatedPage,
                    clearReplyInput = true,
                )
                _uiState.update { it.copy(isSendingReply = false) }
                _events.tryEmit(TopicUiEvent.ReplySent)
                emitSnackbar("回复成功")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isSendingReply = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "回复失败")
            }
        }
    }

    fun uploadReplyImage(bytes: ByteArray, fileName: String, mimeType: String) {
        if (bytes.isEmpty()) {
            emitSnackbar("无法读取所选图片")
            return
        }
        if (bytes.size > MAX_IMAGE_BYTES) {
            emitSnackbar("图片不能超过 10MB")
            return
        }
        if (_uiState.value.isUploadingImage) return

        _uiState.update { it.copy(isUploadingImage = true) }
        viewModelScope.launch {
            try {
                val item = imgurRepository.uploadImage(
                    bytes = bytes,
                    fileName = fileName,
                    mimeType = mimeType,
                )
                val current = _uiState.value.replyInput
                val separator = if (current.isBlank() || current.endsWith("\n")) "" else "\n"
                val appended = "$current$separator${item.link}\n"
                _uiState.update {
                    it.copy(
                        isUploadingImage = false,
                        isReplyBarExpanded = true,
                        replyInput = appended,
                    )
                }
                scheduleDraftSave(appended)
                emitSnackbar("图片上传成功")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isUploadingImage = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "图片上传失败")
            }
        }
    }

    fun toggleStar() {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = true)) return
        if (state.isPerformingAction) return

        val wasStarred = state.actionState.isStarred
        _uiState.update { it.copy(isPerformingAction = true) }
        viewModelScope.launch {
            try {
                val updated = if (wasStarred) {
                    topicRepository.unstarTopic(state.topicId, state.actionState.once)
                } else {
                    topicRepository.starTopic(state.topicId, state.actionState.once)
                }
                applyFreshTopicPage(updated)
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar(if (wasStarred) "已取消收藏" else "已收藏主题")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "操作失败")
            }
        }
    }

    fun thankTopic() {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = true)) return
        if (state.actionState.isThanked) {
            emitSnackbar("已感谢过该主题")
            return
        }
        if (state.isPerformingAction) return

        _uiState.update { it.copy(isPerformingAction = true) }
        viewModelScope.launch {
            try {
                val result = topicRepository.thankTopic(state.topicId, state.actionState.once)
                _uiState.update { current ->
                    current.copy(
                        isPerformingAction = false,
                        actionState = if (result.success) {
                            current.actionState.copy(isThanked = true, canSendThanks = false)
                        } else {
                            current.actionState
                        },
                    )
                }
                emitSnackbar(
                    if (result.success) "感谢发送成功"
                    else result.message.ifBlank { "感谢失败" },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "感谢失败")
            }
        }
    }

    fun thankReply(reply: TopicReply) {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = true)) return
        if (reply.isThanked) {
            emitSnackbar("已感谢过该回复")
            return
        }

        viewModelScope.launch {
            try {
                val result = topicRepository.thankReply(
                    topicId = state.topicId,
                    replyId = reply.id,
                    once = state.actionState.once,
                )
                if (result.success) {
                    _uiState.update { current ->
                        current.copy(
                            replies = current.replies.map { item ->
                                if (item.id == reply.id) {
                                    item.copy(
                                        isThanked = true,
                                        thanksCount = item.thanksCount + 1,
                                    )
                                } else {
                                    item
                                }
                            },
                        )
                    }
                    emitSnackbar("已感谢 #${reply.floor} 楼")
                } else {
                    emitSnackbar(result.message.ifBlank { "感谢失败" })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "感谢失败")
            }
        }
    }

    fun ignoreTopic() {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = true)) return
        if (state.isPerformingAction) return

        _uiState.update { it.copy(isPerformingAction = true) }
        viewModelScope.launch {
            try {
                topicRepository.ignoreTopic(state.topicId, state.actionState.once)
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar("已忽略该主题")
                _events.tryEmit(TopicUiEvent.TopicIgnored)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "忽略主题失败")
            }
        }
    }

    fun ignoreReply(reply: TopicReply) {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = true)) return

        viewModelScope.launch {
            try {
                val ok = topicRepository.ignoreReply(
                    topicId = state.topicId,
                    replyId = reply.id,
                    once = state.actionState.once,
                )
                if (ok) {
                    _uiState.update { current ->
                        current.copy(replies = current.replies.filterNot { it.id == reply.id })
                    }
                    emitSnackbar("已忽略 #${reply.floor} 楼回复")
                } else {
                    emitSnackbar("忽略回复失败")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "忽略回复失败")
            }
        }
    }

    fun reportTopic() {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = false)) return
        val reportUrl = state.actionState.reportUrl
        if (reportUrl.isNullOrBlank()) {
            emitSnackbar("当前主题不可举报")
            return
        }
        if (state.isPerformingAction) return

        _uiState.update { it.copy(isPerformingAction = true) }
        viewModelScope.launch {
            try {
                val ok = topicRepository.reportTopic(state.topicId, reportUrl)
                _uiState.update { current ->
                    current.copy(
                        isPerformingAction = false,
                        actionState = if (ok) {
                            current.actionState.copy(isReported = true, canReport = false)
                        } else {
                            current.actionState
                        },
                    )
                }
                emitSnackbar(if (ok) "已举报该主题" else "举报失败")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "举报失败")
            }
        }
    }

    fun stickyTopic() {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = false)) return
        val stickyUrl = state.actionState.stickyUrl
        if (stickyUrl.isNullOrBlank()) {
            emitSnackbar("当前主题不可置顶")
            return
        }
        if (state.isPerformingAction) return

        _uiState.update { it.copy(isPerformingAction = true) }
        viewModelScope.launch {
            try {
                val updated = topicRepository.stickyTopic(state.topicId, stickyUrl)
                applyFreshTopicPage(updated)
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar("已置顶主题")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "置顶失败")
            }
        }
    }

    fun fadeTopic() {
        val state = _uiState.value
        if (!checkMutationAllowed(requireOnce = false)) return
        val fadeUrl = state.actionState.fadeUrl
        if (fadeUrl.isNullOrBlank()) {
            emitSnackbar("当前主题不可下沉")
            return
        }
        if (state.isPerformingAction) return

        _uiState.update { it.copy(isPerformingAction = true) }
        viewModelScope.launch {
            try {
                val updated = topicRepository.fadeTopic(state.topicId, fadeUrl)
                applyFreshTopicPage(updated)
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar("已下沉主题")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isPerformingAction = false) }
                emitSnackbar(e.message?.takeIf { it.isNotBlank() } ?: "下沉失败")
            }
        }
    }

    fun notifyLongPressThankHint() {
        emitSnackbar("已开启长按感谢，请长按感谢按钮")
    }

    private fun checkMutationAllowed(requireOnce: Boolean): Boolean {
        val state = _uiState.value
        if (state.isShowingCachedTopic) {
            emitSnackbar(STALE_CACHE_GUARD_MESSAGE)
            return false
        }
        if (requireOnce && state.actionState.once.isBlank()) {
            _events.tryEmit(
                TopicUiEvent.ShowSnackbar(
                    message = "请先登录后再操作",
                    actionLabel = "去登录",
                    requireLogin = true,
                ),
            )
            return false
        }
        return true
    }

    private fun applyFreshTopicPage(
        page: TopicPage,
        clearReplyInput: Boolean = false,
    ) {
        _uiState.update { state ->
            val nextInput = if (clearReplyInput) "" else state.replyInput
            val participants = collectParticipants(page)
            state.copy(
                detail = page.detail,
                replies = page.replies,
                actionState = page.actionState,
                currentPage = page.currentPage,
                totalPages = page.totalPages,
                isLoading = false,
                isRefreshing = false,
                isShowingCachedTopic = false,
                isSyncingFresh = false,
                errorMessage = null,
                loadMoreError = null,
                replyInput = nextInput,
                mentionSuggestions = MentionAutocomplete.filterSuggestions(nextInput, participants),
            )
        }
    }

    private fun restoreReplyDraft(topicId: String) {
        viewModelScope.launch {
            val draft = runCatching { editorRepository.getReplyDraft(topicId).first() }.getOrDefault("")
            if (draft.isNotEmpty()) {
                _uiState.update { state ->
                    if (state.topicId == topicId && state.replyInput.isEmpty()) {
                        state.copy(
                            replyInput = draft,
                            isReplyBarExpanded = true,
                            mentionSuggestions = MentionAutocomplete.filterSuggestions(
                                draft,
                                state.participants,
                            ),
                        )
                    } else {
                        state
                    }
                }
            }
        }
    }

    private fun scheduleDraftSave(text: String) {
        val id = _uiState.value.topicId.ifBlank { loadedTopicId.orEmpty() }
        if (id.isBlank()) return
        draftSaveJob?.cancel()
        draftSaveJob = viewModelScope.launch {
            delay(DRAFT_DEBOUNCE_MS)
            runCatching { editorRepository.saveReplyDraft(id, text) }
        }
    }

    private fun mergeReplies(
        existing: List<TopicReply>,
        incoming: List<TopicReply>,
    ): List<TopicReply> {
        val byKey = LinkedHashMap<String, TopicReply>(existing.size + incoming.size)
        for (reply in existing) {
            val key = reply.id.ifBlank { "floor_${reply.floor}" }
            byKey[key] = reply
        }
        for (reply in incoming) {
            val key = reply.id.ifBlank { "floor_${reply.floor}" }
            byKey[key] = reply
        }
        return byKey.values.toList()
    }

    private fun collectParticipants(page: TopicPage): List<String> {
        val seen = LinkedHashSet<String>()
        val author = page.detail.authorName.trim()
        if (author.isNotEmpty()) seen.add(author)
        page.replies.forEach { reply ->
            val name = reply.authorName.trim()
            if (name.isNotEmpty()) seen.add(name)
        }
        return seen.toList()
    }

    private fun emitSnackbar(message: String) {
        _events.tryEmit(TopicUiEvent.ShowSnackbar(message = message))
    }

    companion object {
        const val STALE_CACHE_GUARD_MESSAGE = "正在同步最新状态，请稍候再试"
        private const val DRAFT_DEBOUNCE_MS = 350L
        private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    }
}
