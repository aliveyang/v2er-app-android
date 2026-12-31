package me.ghui.v2er.v4.feature.forum

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.ghui.v2er.v4.core.data.HomeNavTab
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.SiteConfig
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.data.StartupSiteMode
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge
import javax.inject.Inject

/**
 * 多站点统一信息流 ViewModel：切换站点时按 [SiteId] 隔离并保留各站的 Tab 选择、列表、账号与已读状态。
 */
@HiltViewModel
class ForumFeedViewModel @Inject constructor(
    private val siteRegistry: SiteRegistry,
    private val sessionCoordinator: SiteSessionCoordinator,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
) : ViewModel() {

    data class SiteOption(
        val descriptor: SiteDescriptor,
        val account: UserAccount?,
    )

    data class FeedNotice(
        val message: String,
        val requireLogin: Boolean = false,
        val actionSiteId: SiteId? = null,
    )

    data class UiState(
        val activeSiteId: SiteId? = null,
        val activeSite: SiteDescriptor? = null,
        val sites: List<SiteOption> = emptyList(),
        val bottomTabs: List<HomeNavTab> = HomeNavTab.DEFAULT_TABS,
        val selectedBottomTab: HomeNavTab = HomeNavTab.FEED,
        val unreadNotificationCount: Int = 0,
        val tabs: List<FeedTab> = emptyList(),
        val selectedTabId: String? = null,
        val topics: List<TopicCard> = emptyList(),
        val nextCursor: PageCursor? = null,
        val readTopicIds: Set<String> = emptySet(),
        val account: UserAccount? = null,
        val isLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loaded: Boolean = false,
        val errorMessage: String? = null,
        val noticeMessage: String? = null,
        val notice: FeedNotice? = null,
        val supportsSearch: Boolean = false,
        val supportsNotifications: Boolean = false,
        val supportsMembers: Boolean = false,
    )

    private data class SiteFeedState(
        val selectedTabId: String? = null,
        val tabs: List<FeedTab> = emptyList(),
        val topics: List<TopicCard> = emptyList(),
        val nextCursor: PageCursor? = null,
        val isLoading: Boolean = false,
        val isRefreshing: Boolean = false,
        val isLoadingMore: Boolean = false,
        val loaded: Boolean = false,
        val errorMessage: String? = null,
    )

    private val _state = MutableStateFlow(
        UiState(sites = siteRegistry.sites.map { SiteOption(it.descriptor, null) }),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val siteStates = mutableMapOf<String, SiteFeedState>()
    private val accounts = mutableMapOf<String, UserAccount?>()
    private val siteConfigs = mutableMapOf<String, SiteConfig>()
    private val readIds = mutableMapOf<String, Set<String>>()
    private val loadJobs = mutableMapOf<String, Job>()
    private val loadMoreJobs = mutableMapOf<String, Job>()

    private var activeSiteId: SiteId? = null
    private var readIdsJob: Job? = null
    private var bottomTabs: List<HomeNavTab> = HomeNavTab.DEFAULT_TABS
    private var selectedBottomTab: HomeNavTab = HomeNavTab.FEED
    private val unreadCounts = mutableMapOf<String, Int>()

    val activeChallengeBridge: ChallengeBridge
        get() = challengeBridge

    fun activeForumSite(): ForumSite? = activeSiteId?.let(siteRegistry::find)

    init {
        val allSiteIds = siteRegistry.sites.map { it.descriptor.id }
        viewModelScope.launch {
            preferencesStore.observeBottomTabs().collect { tabs ->
                bottomTabs = tabs
                if (selectedBottomTab !in tabs) {
                    selectedBottomTab = HomeNavTab.FEED
                }
                publish()
            }
        }
        viewModelScope.launch {
            preferencesStore.observeAllSiteConfigs(allSiteIds).collect { configs ->
                configs.forEach { (id, cfg) -> siteConfigs[id.value] = cfg }
                val currentActive = activeSiteId
                if (currentActive != null && configs[currentActive]?.enabled == false) {
                    val fallback = allSiteIds.firstOrNull { configs[it]?.enabled != false }
                    if (fallback != null && fallback != currentActive) {
                        switchSite(fallback)
                    }
                }
                publish()
            }
        }
        viewModelScope.launch {
            runCatching {
                val policy = preferencesStore.observeStartupSitePolicy().first()
                if (policy.mode == StartupSiteMode.FIXED) {
                    val target = policy.resolveFixedSiteId()
                    val cfg = preferencesStore.observeSiteConfig(target).first()
                    if (cfg.enabled && siteRegistry.find(target) != null) {
                        sessionCoordinator.switchSite(target)
                    }
                }
            }
        }
        siteRegistry.sites.forEach { site ->
            viewModelScope.launch {
                preferencesStore.observeAccount(site.descriptor.id).collect { account ->
                    val siteId = site.descriptor.id
                    val previous = accounts[siteId.value]
                    accounts[siteId.value] = account
                    publish()
                    if (previous == null && account != null) {
                        reloadAuthTabIfNeeded(siteId)
                        refreshUnreadCount(siteId)
                    } else if (account == null) {
                        unreadCounts[siteId.value] = 0
                        publish()
                    }
                }
            }
        }
        viewModelScope.launch {
            sessionCoordinator.activeSite
                .distinctUntilChanged { old, new ->
                    old.descriptor.id == new.descriptor.id
                }
                .collect { site ->
                    onActiveSiteChanged(site)
                }
        }
    }

    fun selectBottomTab(tab: HomeNavTab) {
        if (tab !in bottomTabs) return
        selectedBottomTab = tab
        publish()
    }

    fun updateUnreadCount(siteId: SiteId, count: Int) {
        unreadCounts[siteId.value] = count.coerceAtLeast(0)
        if (activeSiteId == siteId) publish()
    }

    private fun refreshUnreadCount(siteId: SiteId) {
        val site = siteRegistry.find(siteId) ?: return
        val notifSource = site.notifications ?: return
        if (accounts[siteId.value] == null) return
        viewModelScope.launch {
            runCatching { notifSource.getUnreadCount() }
                .onSuccess { count -> updateUnreadCount(siteId, count) }
        }
    }

    private fun reloadAuthTabIfNeeded(siteId: SiteId) {
        val current = siteStates[siteId.value] ?: return
        val selectedTab = current.tabs.firstOrNull { it.id == current.selectedTabId } ?: return
        if (!selectedTab.requiresAuth) return
        if (current.topics.isNotEmpty() && current.errorMessage == null) return
        val site = siteRegistry.find(siteId) ?: return
        loadMoreJobs.remove(siteId.value)?.cancel()
        updateSiteState(siteId) {
            it.copy(
                isLoading = true,
                isLoadingMore = false,
                errorMessage = null,
            )
        }
        loadSite(site, tabIdOverride = selectedTab.id, forceRefresh = false)
    }

    private fun emitNotice(notice: FeedNotice) {
        _state.update { it.copy(notice = notice, noticeMessage = notice.message) }
    }

    private fun onActiveSiteChanged(site: ForumSite) {
        val siteId = site.descriptor.id
        if (siteConfigs[siteId.value]?.enabled == false) {
            val fallback = siteRegistry.sites
                .map { it.descriptor.id }
                .firstOrNull { siteConfigs[it.value]?.enabled != false }
            if (fallback != null && fallback != siteId) {
                switchSite(fallback)
                return
            }
        }
        activeSiteId = siteId
        readIdsJob?.cancel()
        readIdsJob = viewModelScope.launch {
            preferencesStore.observeReadTopicIds(siteId).collect { ids ->
                readIds[siteId.value] = ids
                if (activeSiteId == siteId) publish()
            }
        }
        publish()

        val existing = siteStates[siteId.value]
        if (existing?.loaded != true && loadJobs[siteId.value]?.isActive != true) {
            updateSiteState(siteId) { it.copy(isLoading = true, errorMessage = null) }
            loadSite(site, tabIdOverride = existing?.selectedTabId, forceRefresh = false)
        }
    }

    fun switchSite(siteId: SiteId) {
        if (siteRegistry.find(siteId) == null) return
        viewModelScope.launch {
            try {
                sessionCoordinator.switchSite(siteId)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                val message = error.toUserMessage()
                val requireLogin = error is ForumError.AuthRequired
                emitNotice(
                    FeedNotice(
                        message = message,
                        requireLogin = requireLogin,
                        actionSiteId = siteId.takeIf { requireLogin },
                    ),
                )
            }
        }
    }

    fun selectTab(tabId: String) {
        val siteId = activeSiteId ?: return
        val site = siteRegistry.find(siteId) ?: return
        val current = siteStates[siteId.value] ?: return
        val tab = current.tabs.firstOrNull { it.id == tabId } ?: return
        if (tab.requiresAuth && accounts[siteId.value] == null) {
            emitNotice(
                FeedNotice(
                    message = "「${tab.title}」需要登录后查看",
                    requireLogin = true,
                    actionSiteId = siteId,
                ),
            )
            return
        }
        if (current.selectedTabId == tabId && current.loaded && current.topics.isNotEmpty()) return
        loadJobs[siteId.value]?.cancel()
        loadMoreJobs.remove(siteId.value)?.cancel()
        updateSiteState(siteId) {
            it.copy(
                selectedTabId = tabId,
                topics = emptyList(),
                nextCursor = null,
                isLoading = true,
                isLoadingMore = false,
                loaded = false,
                errorMessage = null,
            )
        }
        loadSite(site, tabIdOverride = tabId, forceRefresh = false)
    }

    fun refresh() {
        val siteId = activeSiteId ?: return
        val site = siteRegistry.find(siteId) ?: return
        val current = siteStates[siteId.value] ?: return
        if (current.isRefreshing || current.isLoading) return
        val tabId = current.selectedTabId
            ?: current.tabs.firstOrNull { !it.requiresAuth || accounts[siteId.value] != null }?.id
            ?: current.tabs.firstOrNull()?.id
        if (tabId == null) {
            loadSite(site, forceRefresh = true)
            return
        }
        val tab = current.tabs.firstOrNull { it.id == tabId }
        if (tab != null && tab.requiresAuth && accounts[siteId.value] == null) {
            emitNotice(
                FeedNotice(
                    message = "「${tab.title}」需要登录后查看",
                    requireLogin = true,
                    actionSiteId = siteId,
                ),
            )
            return
        }
        updateSiteState(siteId) {
            it.copy(
                isRefreshing = true,
                isLoadingMore = false,
                errorMessage = null,
            )
        }
        loadJobs[siteId.value]?.cancel()
        loadMoreJobs.remove(siteId.value)?.cancel()
        loadJobs[siteId.value] = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge) {
                    site.feed.getFeed(tabId, PageCursor.Initial, forceRefresh = true)
                }
                updateSiteState(siteId) {
                    it.copy(
                        selectedTabId = tabId,
                        topics = page.items,
                        nextCursor = page.nextCursor,
                        isRefreshing = false,
                        isLoading = false,
                        isLoadingMore = false,
                        loaded = true,
                        errorMessage = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                updateSiteState(siteId) {
                    it.copy(
                        isRefreshing = false,
                        isLoading = false,
                        loaded = true,
                        errorMessage = error.toUserMessage(),
                    )
                }
            }
        }
    }

    fun loadMore() {
        val siteId = activeSiteId ?: return
        val site = siteRegistry.find(siteId) ?: return
        val current = siteStates[siteId.value] ?: return
        val cursor = current.nextCursor ?: return
        val tabId = current.selectedTabId ?: return
        if (current.isLoadingMore || current.isLoading || current.isRefreshing) return
        loadMoreJobs.remove(siteId.value)?.cancel()
        updateSiteState(siteId) { it.copy(isLoadingMore = true) }
        loadMoreJobs[siteId.value] = viewModelScope.launch {
            try {
                val page = runWithChallengeRetry(challengeBridge) {
                    site.feed.getFeed(tabId, cursor, forceRefresh = false)
                }
                updateSiteState(siteId) { state ->
                    if (state.selectedTabId != tabId || state.nextCursor != cursor) {
                        state
                    } else {
                        val seen = state.topics.mapTo(HashSet()) { card -> card.id }
                        val merged = state.topics + page.items.filter { card -> seen.add(card.id) }
                        state.copy(
                            topics = merged,
                            nextCursor = page.nextCursor,
                            isLoadingMore = false,
                        )
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                val message = error.toUserMessage()
                val requireLogin = error is ForumError.AuthRequired
                val state = siteStates[siteId.value]
                val stillCurrent = state?.selectedTabId == tabId && state.nextCursor == cursor
                val hasTopics = state?.topics?.isNotEmpty() == true
                updateSiteState(siteId) { currentState ->
                    if (currentState.selectedTabId == tabId && currentState.nextCursor == cursor) {
                        if (hasTopics) {
                            currentState.copy(isLoadingMore = false)
                        } else {
                            currentState.copy(isLoadingMore = false, errorMessage = message)
                        }
                    } else {
                        currentState
                    }
                }
                if (stillCurrent && hasTopics && activeSiteId == siteId) {
                    emitNotice(
                        FeedNotice(
                            message = message,
                            requireLogin = requireLogin,
                            actionSiteId = siteId.takeIf { requireLogin },
                        ),
                    )
                }
            }
        }
    }

    fun markTopicRead(topicId: String) {
        val siteId = activeSiteId ?: return
        if (topicId.isBlank()) return
        viewModelScope.launch {
            runCatching { preferencesStore.markTopicRead(siteId, topicId) }
        }
    }

    fun logoutActiveSite() {
        val siteId = activeSiteId ?: return
        viewModelScope.launch {
            try {
                sessionCoordinator.logout(siteId)
                if (activeSiteId == siteId) {
                    val current = siteStates[siteId.value]
                    val currentTab = current?.tabs?.firstOrNull { it.id == current.selectedTabId }
                    if (currentTab?.requiresAuth == true) {
                        val fallbackTab = current.tabs.firstOrNull { !it.requiresAuth }
                        val site = siteRegistry.find(siteId)
                        if (fallbackTab != null && site != null) {
                            selectTab(fallbackTab.id)
                        } else {
                            loadJobs[siteId.value]?.cancel()
                            loadMoreJobs.remove(siteId.value)?.cancel()
                            updateSiteState(siteId) {
                                it.copy(
                                    topics = emptyList(),
                                    nextCursor = null,
                                    loaded = false,
                                    isLoading = false,
                                    isRefreshing = false,
                                    isLoadingMore = false,
                                    errorMessage = null,
                                )
                            }
                        }
                    }
                    emitNotice(FeedNotice("已退出登录"))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                if (activeSiteId == siteId) {
                    val message = error.toUserMessage()
                    val requireLogin = error is ForumError.AuthRequired
                    emitNotice(
                        FeedNotice(
                            message = message,
                            requireLogin = requireLogin,
                            actionSiteId = siteId.takeIf { requireLogin },
                        ),
                    )
                }
            }
        }
    }

    fun consumeNotice() {
        _state.update { it.copy(noticeMessage = null, notice = null) }
    }

    private fun loadSite(
        site: ForumSite,
        tabIdOverride: String? = null,
        forceRefresh: Boolean,
    ) {
        val siteId = site.descriptor.id
        loadJobs[siteId.value]?.cancel()
        loadMoreJobs.remove(siteId.value)?.cancel()
        val existing = siteStates[siteId.value] ?: SiteFeedState()
        if (existing.tabs.isEmpty()) {
            updateSiteState(siteId) {
                it.copy(isLoading = true, isLoadingMore = false, errorMessage = null)
            }
        } else if (existing.isLoadingMore) {
            updateSiteState(siteId) { it.copy(isLoadingMore = false) }
        }
        loadJobs[siteId.value] = viewModelScope.launch {
            var resolvedTabs: List<FeedTab>? = null
            var resolvedTabId: String? = null
            try {
                val tabs = existing.tabs.takeIf { it.isNotEmpty() }
                    ?: runWithChallengeRetry(challengeBridge) { site.feed.getTabs() }
                resolvedTabs = tabs
                val loggedIn = accounts[siteId.value] != null
                val selectedTab = tabIdOverride
                    ?.takeIf { id -> tabs.any { it.id == id } }
                    ?: existing.selectedTabId?.takeIf { id -> tabs.any { it.id == id } }
                    ?: tabs.firstOrNull { tab -> !tab.requiresAuth || loggedIn }?.id
                    ?: tabs.firstOrNull()?.id
                resolvedTabId = selectedTab

                val tab = tabs.firstOrNull { it.id == selectedTab }
                if (tab != null && tab.requiresAuth && !loggedIn) {
                    updateSiteState(siteId) {
                        it.copy(
                            tabs = tabs,
                            selectedTabId = selectedTab,
                            topics = emptyList(),
                            nextCursor = null,
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            loaded = true,
                            errorMessage = null,
                        )
                    }
                    if (activeSiteId == siteId) {
                        emitNotice(
                            FeedNotice(
                                message = "「${tab.title}」需要登录后查看",
                                requireLogin = true,
                                actionSiteId = siteId,
                            ),
                        )
                    }
                    return@launch
                }

                if (selectedTab == null) {
                    updateSiteState(siteId) {
                        it.copy(
                            tabs = tabs,
                            selectedTabId = null,
                            topics = emptyList(),
                            nextCursor = null,
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            loaded = true,
                            errorMessage = null,
                        )
                    }
                    return@launch
                }

                val page = runWithChallengeRetry(challengeBridge) {
                    site.feed.getFeed(selectedTab, PageCursor.Initial, forceRefresh)
                }
                updateSiteState(siteId) {
                    it.copy(
                        tabs = tabs,
                        selectedTabId = selectedTab,
                        topics = page.items,
                        nextCursor = page.nextCursor,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        loaded = true,
                        errorMessage = null,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                val message = error.toUserMessage()
                updateSiteState(siteId) {
                    it.copy(
                        tabs = resolvedTabs ?: it.tabs,
                        selectedTabId = resolvedTabId ?: it.selectedTabId,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        loaded = true,
                        errorMessage = message,
                    )
                }
            }
        }
    }

    private fun updateSiteState(
        siteId: SiteId,
        transform: (SiteFeedState) -> SiteFeedState,
    ) {
        siteStates[siteId.value] = transform(siteStates[siteId.value] ?: SiteFeedState())
        if (activeSiteId == siteId) publish()
    }

    private fun publish() {
        val siteId = activeSiteId ?: return
        val siteState = siteStates[siteId.value] ?: SiteFeedState()
        val activeSiteObject = siteRegistry.find(siteId)
        val capabilities = activeSiteObject?.descriptor?.capabilities
        val enabledSites = siteRegistry.sites.filter { site ->
            siteConfigs[site.descriptor.id.value]?.enabled != false
        }.ifEmpty { siteRegistry.sites }
        val options = enabledSites.map { site ->
            SiteOption(descriptor = site.descriptor, account = accounts[site.descriptor.id.value])
        }
        val visibleBottomTabs = bottomTabs.filter { tab ->
            when (tab) {
                HomeNavTab.NOTIFICATIONS -> capabilities?.supportsNotifications == true &&
                    activeSiteObject?.notifications != null
                HomeNavTab.BOOKMARKS -> activeSiteObject?.bookmarks != null
                else -> true
            }
        }.ifEmpty { listOf(HomeNavTab.FEED) }
        val safeSelectedBottom = if (selectedBottomTab in visibleBottomTabs) {
            selectedBottomTab
        } else {
            HomeNavTab.FEED
        }
        _state.update { current ->
            current.copy(
                activeSiteId = siteId,
                activeSite = activeSiteObject?.descriptor,
                sites = options,
                bottomTabs = visibleBottomTabs,
                selectedBottomTab = safeSelectedBottom,
                unreadNotificationCount = unreadCounts[siteId.value] ?: 0,
                tabs = siteState.tabs,
                selectedTabId = siteState.selectedTabId ?: siteState.tabs.firstOrNull()?.id,
                topics = siteState.topics,
                nextCursor = siteState.nextCursor,
                readTopicIds = readIds[siteId.value].orEmpty(),
                account = accounts[siteId.value],
                isLoading = siteState.isLoading,
                isRefreshing = siteState.isRefreshing,
                isLoadingMore = siteState.isLoadingMore,
                loaded = siteState.loaded,
                errorMessage = siteState.errorMessage,
                supportsSearch = capabilities?.supportsSearch == true && activeSiteObject?.search != null,
                supportsNotifications = capabilities?.supportsNotifications == true &&
                    activeSiteObject?.notifications != null,
                supportsMembers = activeSiteObject?.members != null,
            )
        }
    }
}
