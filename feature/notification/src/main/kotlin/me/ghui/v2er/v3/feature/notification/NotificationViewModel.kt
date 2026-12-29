package me.ghui.v2er.v3.feature.notification

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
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

    private val _events = MutableSharedFlow<NotificationEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<NotificationEvent> = _events.asSharedFlow()

    private var hasLoadedForCurrentSession = false

    init {
        viewModelScope.launch {
            authRepository.session.collectLatest { session ->
                val loggedIn = session?.isLoggedIn == true
                if (!loggedIn) {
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
                        hasLoadedForCurrentSession = true
                        loadFirstPage(isRefresh = false)
                    }
                }
            }
        }
    }

    fun refresh() {
        val current = _uiState.value
        if (!current.isLoggedIn || current.isRefreshing) return
        viewModelScope.launch {
            loadFirstPage(isRefresh = true)
        }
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
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingMore = true, loadMoreErrorMessage = null) }
            try {
                val pageResult = notificationRepository.getNotifications(nextPage)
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
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isLoadingMore = false,
                        loadMoreErrorMessage = e.message?.ifBlank { null } ?: "加载更多提醒失败",
                    )
                }
            }
        }
    }

    private suspend fun loadFirstPage(isRefresh: Boolean) {
        _uiState.update { state ->
            state.copy(
                isInitialLoading = !isRefresh && state.items.isEmpty(),
                isRefreshing = isRefresh,
                errorMessage = null,
                loadMoreErrorMessage = null,
            )
        }
        try {
            val pageResult = notificationRepository.getNotifications(page = 1)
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
            throw e
        } catch (e: Exception) {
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
                _events.tryEmit(NotificationEvent.ShowMessage(message))
            }
        }
    }

    private fun notificationKey(item: NotificationItem): String =
        item.id.ifBlank { "${item.senderName}_${item.topicId}_${item.time}_${item.title}" }
}
