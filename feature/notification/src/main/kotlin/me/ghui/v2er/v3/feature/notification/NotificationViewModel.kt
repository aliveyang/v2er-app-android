package me.ghui.v2er.v3.feature.notification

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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.NotificationRepository
import me.ghui.v2er.v3.core.model.NotificationItem
import javax.inject.Inject

data class NotificationUiState(
    val isAuthChecked: Boolean = false,
    val isLoggedIn: Boolean = false,
    val items: List<NotificationItem> = emptyList(),
    val totalCount: Int = 0,
    val currentPage: Int = 1,
    val hasMore: Boolean = false,
    val isInitialLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val errorMessage: String? = null,
    val loadMoreErrorMessage: String? = null,
)

sealed interface NotificationEvent {
    data class ShowMessage(val message: String) : NotificationEvent
}

@HiltViewModel
class NotificationViewModel @Inject constructor(
    private val notificationRepository: NotificationRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(NotificationUiState())
    val uiState: StateFlow<NotificationUiState> = _uiState.asStateFlow()

    private val _events = Channel<NotificationEvent>(Channel.BUFFERED)
    val events: Flow<NotificationEvent> = _events.receiveAsFlow()

    private var hasLoadedForCurrentSession = false
    private var loadJob: Job? = null
    private var loadMoreJob: Job? = null

    init {
        viewModelScope.launch {
            authRepository.session
                .map { session -> session?.takeIf { it.isLoggedIn }?.username }
                .distinctUntilChanged()
                .collect { activeUsername ->
                    val loggedIn = !activeUsername.isNullOrBlank()
                    if (!loggedIn) {
                        loadJob?.cancel()
                        loadMoreJob?.cancel()
                        hasLoadedForCurrentSession = false
                        notificationRepository.updateUnreadCount(0)
                        _uiState.update {
                            it.copy(
                                isAuthChecked = true,
                                isLoggedIn = false,
                                items = emptyList(),
                                totalCount = 0,
                                currentPage = 1,
                                hasMore = false,
                                isInitialLoading = false,
                                isRefreshing = false,
                                isLoadingMore = false,
                                errorMessage = null,
                                loadMoreErrorMessage = null,
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isAuthChecked = true,
                                isLoggedIn = true,
                            )
                        }
                        if (!hasLoadedForCurrentSession) {
                            launchLoadFirstPage(isRefresh = false)
                        }
                    }
                }
        }
    }

    fun onTabVisible() {
        val current = _uiState.value
        if (!current.isLoggedIn || current.isInitialLoading || current.isRefreshing) return
        if (!hasLoadedForCurrentSession || notificationRepository.unreadCount.value > 0) {
            launchLoadFirstPage(isRefresh = current.items.isNotEmpty())
        }
    }

    fun refresh() {
        val current = _uiState.value
        if (!current.isLoggedIn || current.isRefreshing) return
        launchLoadFirstPage(isRefresh = true)
    }

    fun loadMore() {
        val current = _uiState.value
        if (!current.isLoggedIn ||
            current.isInitialLoading ||
            current.isRefreshing ||
            current.isLoadingMore ||
            !current.hasMore
        ) {
            return
        }

        val nextPage = current.currentPage + 1
        loadMoreJob?.cancel()
        loadMoreJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true, loadMoreErrorMessage = null) }
            try {
                val pageResult = notificationRepository.getNotifications(nextPage)
                if (!_uiState.value.isLoggedIn) return@launch
                _uiState.update { state ->
                    val merged = (state.items + pageResult.items).distinctBy { notificationKey(it) }
                    state.copy(
                        items = merged,
                        totalCount = pageResult.totalCount.takeIf { it > 0 } ?: state.totalCount,
                        currentPage = pageResult.page.coerceAtLeast(nextPage),
                        hasMore = pageResult.hasMore && pageResult.items.isNotEmpty(),
                        isLoadingMore = false,
                        loadMoreErrorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isLoadingMore = false) }
                throw e
            } catch (e: Exception) {
                if (!_uiState.value.isLoggedIn) return@launch
                _uiState.update {
                    it.copy(
                        isLoadingMore = false,
                        loadMoreErrorMessage = e.message?.ifBlank { null } ?: "加载更多提醒失败",
                    )
                }
            }
        }
    }

    private fun launchLoadFirstPage(isRefresh: Boolean) {
        loadJob?.cancel()
        loadMoreJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isInitialLoading = !isRefresh && state.items.isEmpty(),
                    isRefreshing = isRefresh,
                    isLoadingMore = false,
                    errorMessage = null,
                    loadMoreErrorMessage = null,
                )
            }
            try {
                val pageResult = notificationRepository.getNotifications(page = 1)
                if (!_uiState.value.isLoggedIn) return@launch
                hasLoadedForCurrentSession = true
                notificationRepository.updateUnreadCount(0)
                _uiState.update { state ->
                    state.copy(
                        items = pageResult.items.distinctBy { notificationKey(it) },
                        totalCount = pageResult.totalCount,
                        currentPage = pageResult.page.coerceAtLeast(1),
                        hasMore = pageResult.hasMore,
                        isInitialLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                        loadMoreErrorMessage = null,
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isInitialLoading = false, isRefreshing = false) }
                throw e
            } catch (e: Exception) {
                if (!_uiState.value.isLoggedIn) return@launch
                val message = e.message?.ifBlank { null } ?: "加载消息提醒失败，请稍后重试"
                val hasExisting = _uiState.value.items.isNotEmpty()
                _uiState.update { state ->
                    state.copy(
                        isInitialLoading = false,
                        isRefreshing = false,
                        errorMessage = if (isRefresh && hasExisting) null else message,
                    )
                }
                if (isRefresh && hasExisting) {
                    _events.trySend(NotificationEvent.ShowMessage(message))
                }
            }
        }
    }

    private fun notificationKey(item: NotificationItem): String =
        item.id.ifBlank { "${item.senderName}_${item.topicId}_${item.time}_${item.title}" }
}
