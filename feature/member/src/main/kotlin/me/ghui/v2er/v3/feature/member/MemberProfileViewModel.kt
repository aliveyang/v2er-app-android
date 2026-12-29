package me.ghui.v2er.v3.feature.member

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.MemberRepository
import me.ghui.v2er.v3.core.model.UserProfile
import me.ghui.v2er.v3.core.model.suspendRunCatching
import javax.inject.Inject

enum class MemberTab {
    TOPICS,
    REPLIES,
}

data class MemberProfileUiState(
    val username: String = "",
    val profile: UserProfile? = null,
    val selectedTab: MemberTab = MemberTab.TOPICS,
    val isLoggedIn: Boolean = false,
    val currentUsername: String = "",
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isMutatingFollow: Boolean = false,
    val isMutatingBlock: Boolean = false,
    val errorMessage: String? = null,
) {
    val isSelf: Boolean
        get() = isLoggedIn &&
            currentUsername.isNotBlank() &&
            username.isNotBlank() &&
            currentUsername.equals(username, ignoreCase = true)
}

sealed interface MemberProfileEvent {
    data class ShowMessage(val message: String) : MemberProfileEvent
    data object RequireLogin : MemberProfileEvent
}

@HiltViewModel
class MemberProfileViewModel @Inject constructor(
    private val memberRepository: MemberRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(MemberProfileUiState())
    val uiState: StateFlow<MemberProfileUiState> = _uiState.asStateFlow()

    private val _events = Channel<MemberProfileEvent>(Channel.BUFFERED)
    val events: Flow<MemberProfileEvent> = _events.receiveAsFlow()

    private var loadedUsername: String? = null
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            authRepository.session.collectLatest { session ->
                _uiState.update {
                    it.copy(
                        isLoggedIn = session?.isLoggedIn == true,
                        currentUsername = session?.username.orEmpty(),
                    )
                }
            }
        }
    }

    fun load(username: String, force: Boolean = false) {
        val normalized = username.trim()
        if (normalized.isEmpty()) return
        if (!force && loadedUsername.equals(normalized, ignoreCase = true)) return
        loadedUsername = normalized
        loadJob?.cancel()

        loadJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    username = normalized,
                    isLoading = it.profile == null || !it.username.equals(normalized, ignoreCase = true),
                    isRefreshing = it.profile != null && it.username.equals(normalized, ignoreCase = true),
                    errorMessage = null,
                )
            }
            fetchProfile(username = normalized, isRefresh = force)
        }
    }

    fun refresh() {
        val username = _uiState.value.username
        if (username.isBlank() || _uiState.value.isRefreshing) return
        loadJob?.cancel()

        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true, errorMessage = null) }
            fetchProfile(username = username, isRefresh = true)
        }
    }

    fun selectTab(tab: MemberTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun toggleFollow() {
        val current = _uiState.value
        if (!current.isLoggedIn) {
            _events.trySend(MemberProfileEvent.RequireLogin)
            return
        }
        if (current.isMutatingFollow) return
        val profile = current.profile ?: return
        val followUrl = profile.followUrl
        if (followUrl.isNullOrBlank()) {
            _events.trySend(MemberProfileEvent.ShowMessage("当前无法操作关注，请下拉刷新重试"))
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isMutatingFollow = true) }
            try {
                val updatedRaw = memberRepository.followUser(
                    url = followUrl,
                    referer = "https://www.v2ex.com/member/${current.username}",
                )
                val merged = mergeProfileMetadata(previous = profile, updated = updatedRaw)
                _uiState.update {
                    it.copy(
                        profile = merged,
                        isMutatingFollow = false,
                    )
                }
                _events.trySend(
                    MemberProfileEvent.ShowMessage(if (merged.isFollowed) "已特别关注" else "已取消关注"),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isMutatingFollow = false) }
                _events.trySend(
                    MemberProfileEvent.ShowMessage(e.message?.ifBlank { null } ?: "关注操作失败"),
                )
            }
        }
    }

    fun toggleBlock() {
        val current = _uiState.value
        if (!current.isLoggedIn) {
            _events.trySend(MemberProfileEvent.RequireLogin)
            return
        }
        if (current.isMutatingBlock) return
        val profile = current.profile ?: return
        val blockUrl = profile.blockUrl
        if (blockUrl.isNullOrBlank()) {
            _events.trySend(MemberProfileEvent.ShowMessage("当前无法操作屏蔽，请下拉刷新重试"))
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isMutatingBlock = true) }
            try {
                val wasBlocked = profile.isBlocked
                val ok = memberRepository.blockUser(
                    url = blockUrl,
                    referer = "https://www.v2ex.com/member/${current.username}",
                )
                if (ok) {
                    val toggledUrl = flipBlockUrl(blockUrl)
                    _uiState.update { state ->
                        state.copy(
                            profile = state.profile?.copy(
                                isBlocked = !wasBlocked,
                                blockUrl = toggledUrl,
                            ),
                            isMutatingBlock = false,
                        )
                    }
                    _events.trySend(
                        MemberProfileEvent.ShowMessage(if (!wasBlocked) "已屏蔽该用户" else "已取消屏蔽"),
                    )
                    // Quietly reload profile to synchronize latest blockUrl/state
                    suspendRunCatching { memberRepository.getUserProfile(current.username, forceRefresh = true) }
                        .onSuccess { fresh ->
                            _uiState.update { state ->
                                state.copy(profile = mergeProfileMetadata(state.profile, fresh))
                            }
                        }
                } else {
                    _uiState.update { it.copy(isMutatingBlock = false) }
                    _events.trySend(MemberProfileEvent.ShowMessage("屏蔽操作失败，请稍后重试"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isMutatingBlock = false) }
                _events.trySend(
                    MemberProfileEvent.ShowMessage(e.message?.ifBlank { null } ?: "屏蔽操作失败"),
                )
            }
        }
    }

    private suspend fun fetchProfile(username: String, isRefresh: Boolean) {
        try {
            val profile = memberRepository.getUserProfile(username, forceRefresh = isRefresh)
            if (!_uiState.value.username.equals(username, ignoreCase = true)) return
            _uiState.update {
                it.copy(
                    username = profile.username.ifBlank { username },
                    profile = profile,
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = null,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!_uiState.value.username.equals(username, ignoreCase = true)) return
            loadedUsername = null
            val message = e.message?.ifBlank { null } ?: "加载用户资料失败，请稍后重试"
            val hasExisting = _uiState.value.profile != null
            _uiState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = if (isRefresh && hasExisting) null else message,
                )
            }
            if (isRefresh && hasExisting) {
                _events.trySend(MemberProfileEvent.ShowMessage(message))
            }
        }
    }

    private fun mergeProfileMetadata(
        previous: UserProfile?,
        updated: UserProfile,
    ): UserProfile {
        if (previous == null) return updated
        return updated.copy(
            avatar = updated.avatar.ifBlank { previous.avatar },
            description = updated.description.ifBlank { previous.description },
            userId = updated.userId.ifBlank { previous.userId },
            website = updated.website.ifBlank { previous.website },
            twitter = updated.twitter.ifBlank { previous.twitter },
            github = updated.github.ifBlank { previous.github },
            location = updated.location.ifBlank { previous.location },
            tagline = updated.tagline.ifBlank { previous.tagline },
            bio = updated.bio.ifBlank { previous.bio },
            createdEpochSeconds = if (updated.createdEpochSeconds > 0L) {
                updated.createdEpochSeconds
            } else {
                previous.createdEpochSeconds
            },
            topics = updated.topics.ifEmpty { previous.topics },
            replies = updated.replies.ifEmpty { previous.replies },
        )
    }

    private fun flipBlockUrl(url: String): String = when {
        url.contains("/unblock/") -> url.replace("/unblock/", "/block/")
        url.contains("/block/") -> url.replace("/block/", "/unblock/")
        else -> url
    }
}
