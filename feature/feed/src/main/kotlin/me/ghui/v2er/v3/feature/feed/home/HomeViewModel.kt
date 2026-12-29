package me.ghui.v2er.v3.feature.feed.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.FeedRepository
import me.ghui.v2er.v3.core.data.repository.NotificationRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.suspendRunCatching
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val feedRepository: FeedRepository,
    private val authRepository: AuthRepository,
    private val notificationRepository: NotificationRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var newsJob: Job? = null
    private var newsLoadMoreJob: Job? = null
    private var xnaJob: Job? = null
    private var xnaLoadMoreJob: Job? = null
    private var nodesNavJob: Job? = null
    private var starredTopicsJob: Job? = null
    private var starredTopicsLoadMoreJob: Job? = null
    private var starredNodesJob: Job? = null

    private var userSelectedHomeTab = false
    private var autoCheckInAttemptedForUser: String? = null

    init {
        observeStateFlows()
        initializeFeed()
        loadVshareVersion()
    }

    private fun observeStateFlows() {
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
                val activeUser = _uiState.value.session?.takeIf { it.isLoggedIn }?.username
                if (activeUser != null && settings.autoCheckIn && autoCheckInAttemptedForUser != activeUser) {
                    autoCheckInAttemptedForUser = activeUser
                    performCheckIn(isAuto = true)
                }
            }
        }

        viewModelScope.launch {
            notificationRepository.unreadCount
                .collect { unreadCount ->
                    _uiState.update { it.copy(unreadCount = unreadCount) }
                }
        }

        viewModelScope.launch {
            feedRepository.readTopicIds.collect { readIds ->
                _uiState.update { it.copy(readTopicIds = readIds) }
            }
        }

        viewModelScope.launch {
            authRepository.session.collect { session ->
                val prevUser = _uiState.value.session?.takeIf { it.isLoggedIn }?.username
                val newUser = session?.takeIf { it.isLoggedIn }?.username
                _uiState.update { it.copy(session = session) }

                if (newUser != null && newUser != prevUser) {
                    val autoCheckIn = _uiState.value.settings.autoCheckIn
                    if (autoCheckIn && autoCheckInAttemptedForUser != newUser) {
                        autoCheckInAttemptedForUser = newUser
                        performCheckIn(isAuto = true)
                    } else {
                        loadCheckInStatus()
                    }
                    if (_uiState.value.selectedBottomTab == HomeBottomTab.STAR) {
                        loadCurrentStarTab(forceRefresh = true)
                    }
                } else if (newUser == null && prevUser != null) {
                    autoCheckInAttemptedForUser = null
                    starredTopicsJob?.cancel()
                    starredTopicsLoadMoreJob?.cancel()
                    starredNodesJob?.cancel()
                    _uiState.update { state ->
                        state.copy(
                            checkInState = CheckInUiState(),
                            starState = StarTabState(subTab = state.starState.subTab),
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            settingsRepository.xnaSubTab.collect { subTab ->
                val normalized = subTab.coerceIn(0, 1)
                _uiState.update { it.copy(discoverState = it.discoverState.copy(subTab = normalized)) }
            }
        }

        viewModelScope.launch {
            settingsRepository.starSubTab.collect { subTab ->
                val normalized = subTab.coerceIn(0, 1)
                _uiState.update { it.copy(starState = it.starState.copy(subTab = normalized)) }
            }
        }
    }

    private fun initializeFeed() {
        viewModelScope.launch {
            val initialTab = suspendRunCatching { settingsRepository.lastSelectTab.first() }
                .getOrDefault(HomeTab.ALL)
            if (userSelectedHomeTab) return@launch
            _uiState.update { state ->
                val initialNewsState = state.newsStatesByTab[initialTab] ?: NewsTabState(selectedTab = initialTab)
                state.copy(
                    newsState = initialNewsState.copy(selectedTab = initialTab),
                    newsStatesByTab = state.newsStatesByTab + (initialTab to initialNewsState.copy(selectedTab = initialTab)),
                )
            }
            loadNews(tab = initialTab, page = 1, forceRefresh = false)
        }
    }

    private fun loadVshareVersion() {
        viewModelScope.launch {
            suspendRunCatching { feedRepository.getVshareVersion() }
                .onSuccess { info ->
                    _uiState.update { it.copy(vshareVersion = info.version) }
                }
        }
    }

    fun selectBottomTab(tab: HomeBottomTab) {
        _uiState.update { it.copy(selectedBottomTab = tab) }
        when (tab) {
            HomeBottomTab.NEWS -> {
                if (_uiState.value.newsState.items.isEmpty() && !_uiState.value.newsState.isLoading) {
                    loadNews(
                        tab = _uiState.value.newsState.selectedTab,
                        page = 1,
                        forceRefresh = false,
                    )
                }
            }
            HomeBottomTab.MESSAGES -> Unit
            HomeBottomTab.DISCOVER -> {
                loadCurrentDiscoverTab(forceRefresh = false)
            }
            HomeBottomTab.STAR -> {
                if (_uiState.value.isLoggedIn) {
                    loadCurrentStarTab(forceRefresh = false)
                }
            }
        }
    }

    fun selectHomeTab(tab: HomeTab) {
        userSelectedHomeTab = true
        val currentState = _uiState.value
        val previousTab = currentState.newsState.selectedTab
        if (previousTab == tab && currentState.newsState.items.isNotEmpty()) {
            return
        }
        newsJob?.cancel()
        newsLoadMoreJob?.cancel()
        val cleanedPrev = (currentState.newsStatesByTab[previousTab] ?: currentState.newsState).copy(
            isLoading = false,
            isRefreshing = false,
            isLoadingMore = false,
        )
        val preserved = (currentState.newsStatesByTab[tab] ?: NewsTabState(selectedTab = tab)).copy(
            selectedTab = tab,
            isLoading = (currentState.newsStatesByTab[tab]?.items.isNullOrEmpty()),
            isRefreshing = false,
            isLoadingMore = false,
        )
        _uiState.update { state ->
            state.copy(
                newsState = preserved,
                newsStatesByTab = state.newsStatesByTab + (previousTab to cleanedPrev) + (tab to preserved),
            )
        }
        viewModelScope.launch {
            suspendRunCatching { settingsRepository.setLastSelectTab(tab) }
        }
        if (preserved.items.isEmpty()) {
            loadNews(tab = tab, page = 1, forceRefresh = false)
        }
    }

    fun refreshNews() {
        val tab = _uiState.value.newsState.selectedTab
        loadNews(tab = tab, page = 1, forceRefresh = true)
    }

    fun loadMoreNews() {
        val news = _uiState.value.newsState
        if (news.selectedTab != HomeTab.ALL) return
        if (!news.hasMore || news.isLoading || news.isRefreshing || news.isLoadingMore) return
        val nextPage = (news.currentPage + 1).coerceAtLeast(2)
        loadNews(tab = news.selectedTab, page = nextPage, forceRefresh = false)
    }

    private fun loadNews(tab: HomeTab, page: Int, forceRefresh: Boolean) {
        val isFirstPage = page <= 1
        if (isFirstPage) {
            newsJob?.cancel()
            newsLoadMoreJob?.cancel()
        } else {
            newsLoadMoreJob?.cancel()
        }

        val job = viewModelScope.launch {
            if (isFirstPage && !forceRefresh && _uiState.value.newsStatesByTab[tab]?.items.isNullOrEmpty()) {
                val cached = suspendRunCatching { feedRepository.getCachedNewsPage(tab) }.getOrNull()
                if (cached != null && cached.items.isNotEmpty()) {
                    val canLoadMore = tab == HomeTab.ALL && cached.items.isNotEmpty()
                    updateNewsStateForTab(tab) { current ->
                        if (current.items.isEmpty()) {
                            current.copy(
                                selectedTab = tab,
                                items = cached.items,
                                currentPage = 1,
                                hasMore = canLoadMore,
                                isLoading = false,
                                errorMessage = null,
                            )
                        } else {
                            current
                        }
                    }
                }
            }

            updateNewsStateForTab(tab) { current ->
                current.copy(
                    selectedTab = tab,
                    isLoading = isFirstPage && current.items.isEmpty(),
                    isRefreshing = isFirstPage && forceRefresh && current.items.isNotEmpty(),
                    isLoadingMore = !isFirstPage,
                    errorMessage = if (isFirstPage) null else current.errorMessage,
                    loadMoreError = if (!isFirstPage) null else current.loadMoreError,
                )
            }

            try {
                val result = if (isFirstPage) {
                    feedRepository.getNewsPage(tab = tab, page = 1, forceRefresh = forceRefresh)
                } else {
                    feedRepository.getRecentPage(page = page, forceRefresh = forceRefresh)
                }

                updateNewsStateForTab(tab) { current ->
                    val mergedItems = if (isFirstPage) {
                        result.items
                    } else {
                        val existingIds = current.items.mapTo(HashSet()) { it.id }
                        current.items + result.items.filterNot { it.id in existingIds }
                    }
                    val canLoadMore = if (tab == HomeTab.ALL) {
                        if (isFirstPage) result.items.isNotEmpty() else result.hasMore
                    } else {
                        false
                    }
                    current.copy(
                        selectedTab = tab,
                        items = mergedItems,
                        currentPage = page,
                        hasMore = canLoadMore,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = null,
                        loadMoreError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                val hasCachedItems = (_uiState.value.newsStatesByTab[tab]?.items?.isNotEmpty() == true)
                updateNewsStateForTab(tab) { current ->
                    current.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        errorMessage = if (isFirstPage && current.items.isEmpty()) message else current.errorMessage,
                        loadMoreError = if (!isFirstPage) message else null,
                    )
                }
                if (isFirstPage && hasCachedItems) {
                    _uiState.update { it.copy(snackbarMessage = message) }
                }
            }
        }

        if (isFirstPage) {
            newsJob = job
        } else {
            newsLoadMoreJob = job
        }
    }

    private fun updateNewsStateForTab(
        tab: HomeTab,
        transform: (NewsTabState) -> NewsTabState,
    ) {
        _uiState.update { state ->
            val existing = state.newsStatesByTab[tab]
                ?: if (state.newsState.selectedTab == tab) state.newsState else NewsTabState(selectedTab = tab)
            val updated = transform(existing).copy(selectedTab = tab)
            val nextMap = state.newsStatesByTab + (tab to updated)
            state.copy(
                newsState = if (state.newsState.selectedTab == tab) updated else state.newsState,
                newsStatesByTab = nextMap,
            )
        }
    }

    fun selectDiscoverSubTab(index: Int) {
        val normalized = index.coerceIn(0, 1)
        _uiState.update { it.copy(discoverState = it.discoverState.copy(subTab = normalized)) }
        viewModelScope.launch {
            suspendRunCatching { settingsRepository.setXnaSubTab(normalized) }
        }
        loadCurrentDiscoverTab(forceRefresh = false)
    }

    private fun loadCurrentDiscoverTab(forceRefresh: Boolean) {
        val discover = _uiState.value.discoverState
        if (discover.subTab == 0) {
            if (forceRefresh || (discover.xnaItems.isEmpty() && !discover.xnaLoading)) {
                loadXna(page = 1, forceRefresh = forceRefresh)
            }
        } else {
            if (forceRefresh || (discover.nodeNavGroups.isEmpty() && !discover.nodeNavLoading)) {
                loadNodesNav(forceRefresh = forceRefresh)
            }
        }
    }

    fun refreshXna() = loadXna(page = 1, forceRefresh = true)

    fun loadMoreXna() {
        val discover = _uiState.value.discoverState
        if (!discover.xnaHasMore || discover.xnaLoading || discover.xnaRefreshing || discover.xnaLoadingMore) {
            return
        }
        loadXna(page = discover.xnaPage + 1, forceRefresh = false)
    }

    private fun loadXna(page: Int, forceRefresh: Boolean) {
        val isFirstPage = page <= 1
        if (isFirstPage) {
            xnaJob?.cancel()
            xnaLoadMoreJob?.cancel()
        } else {
            xnaLoadMoreJob?.cancel()
        }
        val job = viewModelScope.launch {
            _uiState.update { state ->
                val d = state.discoverState
                state.copy(
                    discoverState = d.copy(
                        xnaLoading = isFirstPage && d.xnaItems.isEmpty(),
                        xnaRefreshing = isFirstPage && forceRefresh && d.xnaItems.isNotEmpty(),
                        xnaLoadingMore = !isFirstPage,
                        xnaError = if (isFirstPage) null else d.xnaError,
                        xnaLoadMoreError = if (!isFirstPage) null else d.xnaLoadMoreError,
                    ),
                )
            }
            try {
                val result = feedRepository.getXnaPage(page = page, forceRefresh = forceRefresh)
                _uiState.update { state ->
                    val d = state.discoverState
                    val merged = if (isFirstPage) {
                        result.items
                    } else {
                        val existingLinks = d.xnaItems.mapTo(HashSet()) { it.link }
                        d.xnaItems + result.items.filterNot { it.link in existingLinks }
                    }
                    state.copy(
                        discoverState = d.copy(
                            xnaItems = merged,
                            xnaPage = page,
                            xnaHasMore = result.hasMore,
                            xnaLoading = false,
                            xnaRefreshing = false,
                            xnaLoadingMore = false,
                            xnaError = null,
                            xnaLoadMoreError = null,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update { state ->
                    val d = state.discoverState
                    state.copy(
                        discoverState = d.copy(
                            xnaLoading = false,
                            xnaRefreshing = false,
                            xnaLoadingMore = false,
                            xnaError = if (isFirstPage) message else d.xnaError,
                            xnaLoadMoreError = if (!isFirstPage) message else null,
                        ),
                    )
                }
            }
        }
        if (isFirstPage) {
            xnaJob = job
        } else {
            xnaLoadMoreJob = job
        }
    }

    fun refreshNodesNav() = loadNodesNav(forceRefresh = true)

    private fun loadNodesNav(forceRefresh: Boolean) {
        nodesNavJob?.cancel()
        nodesNavJob = viewModelScope.launch {
            _uiState.update { state ->
                val d = state.discoverState
                state.copy(
                    discoverState = d.copy(
                        nodeNavLoading = d.nodeNavGroups.isEmpty(),
                        nodeNavRefreshing = forceRefresh && d.nodeNavGroups.isNotEmpty(),
                        nodeNavError = null,
                    ),
                )
            }
            try {
                val groups = feedRepository.getNodesNav(forceRefresh = forceRefresh)
                _uiState.update { state ->
                    state.copy(
                        discoverState = state.discoverState.copy(
                            nodeNavGroups = groups,
                            nodeNavLoading = false,
                            nodeNavRefreshing = false,
                            nodeNavError = null,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update { state ->
                    state.copy(
                        discoverState = state.discoverState.copy(
                            nodeNavLoading = false,
                            nodeNavRefreshing = false,
                            nodeNavError = message,
                        ),
                    )
                }
            }
        }
    }

    fun selectStarSubTab(index: Int) {
        val normalized = index.coerceIn(0, 1)
        _uiState.update { it.copy(starState = it.starState.copy(subTab = normalized)) }
        viewModelScope.launch {
            suspendRunCatching { settingsRepository.setStarSubTab(normalized) }
        }
        if (_uiState.value.isLoggedIn) {
            loadCurrentStarTab(forceRefresh = false)
        }
    }

    private fun loadCurrentStarTab(forceRefresh: Boolean) {
        val star = _uiState.value.starState
        if (star.subTab == 0) {
            if (forceRefresh || (star.topics.isEmpty() && !star.topicsLoading)) {
                loadStarredTopics(page = 1, forceRefresh = forceRefresh)
            }
        } else {
            if (forceRefresh || (star.nodes.isEmpty() && !star.nodesLoading)) {
                loadStarredNodes(forceRefresh = forceRefresh)
            }
        }
    }

    fun refreshStarredTopics() = loadStarredTopics(page = 1, forceRefresh = true)

    fun loadMoreStarredTopics() {
        val star = _uiState.value.starState
        if (!star.topicsHasMore || star.topicsLoading || star.topicsRefreshing || star.topicsLoadingMore) {
            return
        }
        loadStarredTopics(page = star.topicsPage + 1, forceRefresh = false)
    }

    private fun loadStarredTopics(page: Int, forceRefresh: Boolean) {
        val isFirstPage = page <= 1
        if (isFirstPage) {
            starredTopicsJob?.cancel()
            starredTopicsLoadMoreJob?.cancel()
        } else {
            starredTopicsLoadMoreJob?.cancel()
        }
        val job = viewModelScope.launch {
            _uiState.update { state ->
                val s = state.starState
                state.copy(
                    starState = s.copy(
                        topicsLoading = isFirstPage && s.topics.isEmpty(),
                        topicsRefreshing = isFirstPage && forceRefresh && s.topics.isNotEmpty(),
                        topicsLoadingMore = !isFirstPage,
                        topicsError = if (isFirstPage) null else s.topicsError,
                        topicsLoadMoreError = if (!isFirstPage) null else s.topicsLoadMoreError,
                    ),
                )
            }
            try {
                val result = feedRepository.getStarredTopics(page = page, forceRefresh = forceRefresh)
                if (!_uiState.value.isLoggedIn) return@launch
                _uiState.update { state ->
                    val s = state.starState
                    val merged = if (isFirstPage) {
                        result.items
                    } else {
                        val existingIds = s.topics.mapTo(HashSet()) { it.id }
                        s.topics + result.items.filterNot { it.id in existingIds }
                    }
                    state.copy(
                        starState = s.copy(
                            topics = merged,
                            topicsPage = page,
                            topicsHasMore = result.hasMore,
                            topicsLoading = false,
                            topicsRefreshing = false,
                            topicsLoadingMore = false,
                            topicsError = null,
                            topicsLoadMoreError = null,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!_uiState.value.isLoggedIn) return@launch
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update { state ->
                    val s = state.starState
                    state.copy(
                        starState = s.copy(
                            topicsLoading = false,
                            topicsRefreshing = false,
                            topicsLoadingMore = false,
                            topicsError = if (isFirstPage) message else s.topicsError,
                            topicsLoadMoreError = if (!isFirstPage) message else null,
                        ),
                    )
                }
            }
        }
        if (isFirstPage) {
            starredTopicsJob = job
        } else {
            starredTopicsLoadMoreJob = job
        }
    }

    fun refreshStarredNodes() = loadStarredNodes(forceRefresh = true)

    private fun loadStarredNodes(forceRefresh: Boolean) {
        starredNodesJob?.cancel()
        starredNodesJob = viewModelScope.launch {
            _uiState.update { state ->
                val s = state.starState
                state.copy(
                    starState = s.copy(
                        nodesLoading = s.nodes.isEmpty(),
                        nodesRefreshing = forceRefresh && s.nodes.isNotEmpty(),
                        nodesError = null,
                    ),
                )
            }
            try {
                val nodes = feedRepository.getStarredNodes(forceRefresh = forceRefresh)
                if (!_uiState.value.isLoggedIn) return@launch
                _uiState.update { state ->
                    state.copy(
                        starState = state.starState.copy(
                            nodes = nodes,
                            nodesLoading = false,
                            nodesRefreshing = false,
                            nodesError = null,
                        ),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!_uiState.value.isLoggedIn) return@launch
                val message = e.message?.takeIf { it.isNotBlank() } ?: "加载失败，请重试"
                _uiState.update { state ->
                    state.copy(
                        starState = state.starState.copy(
                            nodesLoading = false,
                            nodesRefreshing = false,
                            nodesError = message,
                        ),
                    )
                }
            }
        }
    }

    private fun loadCheckInStatus() {
        viewModelScope.launch {
            suspendRunCatching { authRepository.refreshDailyCheckIn() }
                .onSuccess { info ->
                    _uiState.update {
                        it.copy(checkInState = it.checkInState.copy(info = info, isLoading = false))
                    }
                }
        }
    }

    fun performCheckIn(isAuto: Boolean = false) {
        if (!_uiState.value.isLoggedIn || _uiState.value.checkInState.isLoading) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(checkInState = it.checkInState.copy(isLoading = true, statusMessage = null))
            }
            try {
                val status = authRepository.refreshDailyCheckIn()
                val finalInfo = if (!status.hasCheckedIn && status.once.isNotBlank()) {
                    authRepository.redeemDailyCheckIn(status.once)
                } else {
                    status
                }
                val message = when {
                    finalInfo.hasCheckedIn && finalInfo.consecutiveDays > 0 ->
                        "已签到，连续登录 ${finalInfo.consecutiveDays} 天"
                    finalInfo.hasCheckedIn -> "今日已签到"
                    else -> "签到状态已更新"
                }
                _uiState.update {
                    it.copy(
                        checkInState = CheckInUiState(
                            info = finalInfo,
                            isLoading = false,
                            statusMessage = message,
                        ),
                        snackbarMessage = if (!isAuto || (!status.hasCheckedIn && finalInfo.hasCheckedIn)) {
                            message
                        } else {
                            it.snackbarMessage
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "签到失败"
                _uiState.update {
                    it.copy(
                        checkInState = it.checkInState.copy(isLoading = false, statusMessage = msg),
                        snackbarMessage = if (!isAuto) msg else it.snackbarMessage,
                    )
                }
            }
        }
    }

    fun toggleDarkMode(isCurrentlyDark: Boolean) {
        viewModelScope.launch {
            val currentConfig = _uiState.value.settings.darkModeConfig
            val nextMode = if (isCurrentlyDark) {
                DarkModeMode.ALWAYS_LIGHT
            } else {
                DarkModeMode.ALWAYS_DARK
            }
            settingsRepository.updateDarkModeConfig(currentConfig.copy(mode = nextMode))
        }
    }

    fun logout() {
        viewModelScope.launch {
            suspendRunCatching { authRepository.logout() }
                .onSuccess {
                    autoCheckInAttemptedForUser = null
                    starredTopicsJob?.cancel()
                    starredTopicsLoadMoreJob?.cancel()
                    starredNodesJob?.cancel()
                    val onNewsTab = _uiState.value.selectedBottomTab == HomeBottomTab.NEWS
                    _uiState.update {
                        it.copy(
                            checkInState = CheckInUiState(),
                            starState = StarTabState(subTab = it.starState.subTab),
                            newsStatesByTab = emptyMap(),
                            snackbarMessage = "已退出登录",
                        )
                    }
                    if (onNewsTab) {
                        refreshNews()
                    } else {
                        _uiState.update {
                            it.copy(newsState = NewsTabState(selectedTab = it.newsState.selectedTab))
                        }
                    }
                }
                .onFailure { e ->
                    _uiState.update {
                        it.copy(snackbarMessage = e.message ?: "退出登录失败")
                    }
                }
        }
    }

    fun clearSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }
}
