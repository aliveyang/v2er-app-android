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
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.data.HomeNavTab
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.SiteConfig
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.data.StartupSiteMode
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.NotificationItem
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import javax.inject.Inject

/**
 * 多站点统一信息流 ViewModel：切换站点时按 [SiteId] 隔离并保留各站的 Tab 选择、列表、账号与已读状态，
 * 并托管版块/通知/收藏嵌入式面板的分页状态机（按 `(siteId, accountKey)` 隔离，切底栏免重载、换号防串用）。
 *
 * 冷启/切 Tab 采用并行 SWR：fresh 缓存直接命中 0 网络请求；stale 直接渲染并后台回源；
 * 磁盘快照与网络回源并行发起（消除磁盘串行瀑布），且 `loadMore()` 会主动取消后台 SWR 防止覆盖第 2 页。
 */
@HiltViewModel
class ForumFeedViewModel private constructor(
    private val siteRegistry: SiteRegistry,
    private val sessionCoordinator: SiteSessionCoordinator,
    private val preferencesStore: MultiSitePreferencesStore,
    private val challengeBridge: ChallengeBridge,
    private val cacheCoordinator: MultiSiteCacheCoordinator?,
    internal val sessionGeneration: SiteSessionGeneration?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : ViewModel() {

    @Inject
    constructor(
        siteRegistry: SiteRegistry,
        sessionCoordinator: SiteSessionCoordinator,
        preferencesStore: MultiSitePreferencesStore,
        challengeBridge: ChallengeBridge,
        cacheCoordinator: MultiSiteCacheCoordinator,
        sessionGeneration: SiteSessionGeneration,
    ) : this(
        siteRegistry = siteRegistry,
        sessionCoordinator = sessionCoordinator,
        preferencesStore = preferencesStore,
        challengeBridge = challengeBridge,
        cacheCoordinator = cacheCoordinator,
        sessionGeneration = sessionGeneration,
        marker = Unit,
    )

    constructor(
        siteRegistry: SiteRegistry,
        sessionCoordinator: SiteSessionCoordinator,
        preferencesStore: MultiSitePreferencesStore,
        challengeBridge: ChallengeBridge,
    ) : this(
        siteRegistry = siteRegistry,
        sessionCoordinator = sessionCoordinator,
        preferencesStore = preferencesStore,
        challengeBridge = challengeBridge,
        cacheCoordinator = null,
        sessionGeneration = null,
        marker = Unit,
    )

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
        val isLoggingOut: Boolean = false,
        val loaded: Boolean = false,
        val errorMessage: String? = null,
        val notice: FeedNotice? = null,
        val supportsSearch: Boolean = false,
        val supportsNotifications: Boolean = false,
        val supportsMembers: Boolean = false,
    ) {
        val noticeMessage: String? get() = notice?.message
    }

    private data class SiteFeedAggregate(
        val selectedTabId: String? = null,
        val tabs: List<FeedTab> = emptyList(),
        val topics: List<TopicCard> = emptyList(),
        val nextCursor: PageCursor? = null,
        val isLoading: Boolean = false,
        val refreshPhase: RefreshPhase = RefreshPhase.Idle,
        val isLoadingMore: Boolean = false,
        val loaded: Boolean = false,
        val errorMessage: String? = null,
        val loadSeq: Long = 0L,
        val loadMoreSeq: Long = 0L,
    ) {
        val isRefreshing: Boolean get() = refreshPhase == RefreshPhase.Pulling
    }

    private val _state = MutableStateFlow(
        UiState(sites = siteRegistry.sites.map { SiteOption(it.descriptor, null) }),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val siteStates = mutableMapOf<String, SiteFeedAggregate>()
    private val accounts = mutableMapOf<String, UserAccount?>()
    private val siteConfigs = mutableMapOf<String, SiteConfig>()
    private val readIds = mutableMapOf<String, Set<String>>()
    private val loadJobs = mutableMapOf<String, Job>()
    private val loadMoreJobs = mutableMapOf<String, Job>()
    private val unreadJobs = mutableMapOf<String, Job>()
    private val unreadSeqs = mutableMapOf<String, Long>()
    private val unreadCounts = mutableMapOf<String, Int>()
    private val loggingOutSites = mutableSetOf<String>()

    // ViewModel 托管的嵌入式面板控制器：切底栏免重拉，按 (siteId, accountKey) 隔离防跨号泄露。
    private val boardsControllers = mutableMapOf<SiteId, PagedListController<BoardGroup>>()
    private val notificationControllers = mutableMapOf<PaneScopeKey, PagedListController<NotificationItem>>()
    private val bookmarkControllers = mutableMapOf<PaneScopeKey, PagedListController<TopicCard>>()

    private var activeSiteId: SiteId? = null
    private var readIdsJob: Job? = null
    private var bottomTabs: List<HomeNavTab> = HomeNavTab.DEFAULT_TABS
    private var selectedBottomTab: HomeNavTab = HomeNavTab.FEED

    val activeChallengeBridge: ChallengeBridge
        get() = challengeBridge

    fun activeForumSite(): ForumSite? = activeSiteId?.let(siteRegistry::find)

    internal fun boardsControllerFor(site: ForumSite): PagedListController<BoardGroup> {
        val siteId = site.descriptor.id
        return boardsControllers.getOrPut(siteId) {
            PagedListController(
                scope = viewModelScope,
                itemKey = { it.title },
                fetchPage = { _, forceRefresh ->
                    val groups = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                        site.boards.getBoardGroups(forceRefresh)
                    }
                    PagedResult(items = groups, nextCursor = null)
                },
                onNotice = { message, requireLogin ->
                    if (activeSiteId == siteId) {
                        emitNotice(FeedNotice(message, requireLogin, siteId.takeIf { requireLogin }))
                    }
                },
            )
        }
    }

    internal fun notificationsControllerFor(
        site: ForumSite,
        account: UserAccount?,
    ): PagedListController<NotificationItem> {
        val siteId = site.descriptor.id
        val key = PaneScopeKey.forAccount(siteId, account)
        return notificationControllers.getOrPut(key) {
            val source = site.notifications
            if (account == null || source == null) {
                PagedListController(
                    scope = viewModelScope,
                    itemKey = { it.id },
                    fetchPage = { _, _ -> throw ForumError.AuthRequired(siteId) },
                    initialPhase = PagedContentPhase.AuthRequired,
                )
            } else {
                PagedListController(
                    scope = viewModelScope,
                    itemKey = { it.id },
                    fetchPage = { cursor, _ ->
                        val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                            source.getNotifications(cursor)
                        }
                        if (cursor == PageCursor.Initial) {
                            val unread = suspendRunCatching { source.getUnreadCount() }
                                .getOrElse { page.items.count { !it.isRead } }
                            updateUnreadCount(siteId, unread)
                        }
                        page
                    },
                    onNotice = { message, requireLogin ->
                        if (activeSiteId == siteId) {
                            emitNotice(FeedNotice(message, requireLogin, siteId.takeIf { requireLogin }))
                        }
                    },
                )
            }
        }
    }

    internal fun bookmarksControllerFor(
        site: ForumSite,
        account: UserAccount?,
    ): PagedListController<TopicCard> {
        val siteId = site.descriptor.id
        val key = PaneScopeKey.forAccount(siteId, account)
        return bookmarkControllers.getOrPut(key) {
            val source = site.bookmarks
            if (account == null || source == null) {
                PagedListController(
                    scope = viewModelScope,
                    itemKey = { it.id },
                    fetchPage = { _, _ -> throw ForumError.AuthRequired(siteId) },
                    initialPhase = PagedContentPhase.AuthRequired,
                )
            } else {
                PagedListController(
                    scope = viewModelScope,
                    itemKey = { it.id },
                    fetchPage = { cursor, forceRefresh ->
                        runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                            source.getBookmarkedTopics(cursor, forceRefresh = forceRefresh)
                        }
                    },
                    onNotice = { message, requireLogin ->
                        if (activeSiteId == siteId) {
                            emitNotice(FeedNotice(message, requireLogin, siteId.takeIf { requireLogin }))
                        }
                    },
                )
            }
        }
    }

    private fun clearPersonalPaneControllers(
        siteId: SiteId,
        keepKey: PaneScopeKey? = null,
    ) {
        notificationControllers.entries.iterator().apply {
            while (hasNext()) {
                val entry = next()
                if (entry.key.siteId == siteId && entry.key != keepKey) {
                    entry.value.cancelAll()
                    remove()
                }
            }
        }
        bookmarkControllers.entries.iterator().apply {
            while (hasNext()) {
                val entry = next()
                if (entry.key.siteId == siteId && entry.key != keepKey) {
                    entry.value.cancelAll()
                    remove()
                }
            }
        }
    }

    private fun invalidateBookmarkControllers(siteId: SiteId) {
        bookmarkControllers.entries.forEach { (key, controller) ->
            if (key.siteId == siteId) {
                controller.invalidateAndReload()
            }
        }
    }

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
        cacheCoordinator?.let { coordinator ->
            viewModelScope.launch {
                coordinator.topicReplyEvents.collect { event ->
                    updateSiteState(event.siteId) { state ->
                        var changed = false
                        val updated = state.topics.map { card ->
                            if (card.id == event.topicId) {
                                changed = true
                                card.copy(
                                    replyCount = (card.replyCount + event.replyDelta).coerceAtLeast(0),
                                )
                            } else {
                                card
                            }
                        }
                        if (changed) state.copy(topics = updated) else state
                    }
                }
            }
            viewModelScope.launch {
                coordinator.bookmarkToggleEvents.collect { siteId ->
                    invalidateBookmarkControllers(siteId)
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
                        clearPersonalPaneControllers(siteId, keepKey = PaneScopeKey.forAccount(siteId, account))
                        reloadAuthTabIfNeeded(siteId)
                        refreshUnreadCount(siteId)
                    } else if (previous != null && account != null &&
                        (previous.username != account.username || previous.userId != account.userId)
                    ) {
                        // 账号切换：清理旧账号的个人内容与缓存后按新账号重新加载，保留新账号控制器防卡死。
                        clearPersonalPaneControllers(siteId, keepKey = PaneScopeKey.forAccount(siteId, account))
                        cacheCoordinator?.onSessionChanged(siteId)
                        resetSiteAfterLogout(siteId, reloadActive = true)
                        refreshUnreadCount(siteId)
                    } else if (previous != null && account == null) {
                        // 设置页/会话过期等外部登出路径：同样清理该站个人态并匿名重载公开 Tab。
                        clearPersonalPaneControllers(siteId)
                        if (siteId.value !in loggingOutSites) {
                            cacheCoordinator?.onSessionChanged(siteId)
                            resetSiteAfterLogout(siteId, reloadActive = true)
                        }
                    } else if (account == null) {
                        cancelUnreadRefresh(siteId)
                        unreadCounts[siteId.value] = 0
                        publish()
                    }
                }
            }
        }
        // 启动策略先于 activeSite 首次订阅落定，消除 FIXED 站点模式与默认站点并发抢载。
        viewModelScope.launch {
            suspendRunCatching {
                val policy = preferencesStore.observeStartupSitePolicy().first()
                if (policy.mode == StartupSiteMode.FIXED) {
                    val target = policy.resolveFixedSiteId()
                    val cfg = preferencesStore.observeSiteConfig(target).first()
                    if (cfg.enabled && siteRegistry.find(target) != null) {
                        sessionCoordinator.switchSite(target)
                    }
                }
            }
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
        if (tab == HomeNavTab.NOTIFICATIONS) {
            activeSiteId?.let { siteId ->
                if ((unreadCounts[siteId.value] ?: 0) > 0) {
                    unreadCounts[siteId.value] = 0
                }
            }
        }
        publish()
    }

    fun updateUnreadCount(siteId: SiteId, count: Int) {
        unreadCounts[siteId.value] = count.coerceAtLeast(0)
        if (activeSiteId == siteId) publish()
    }

    fun clearUnreadCount(siteId: SiteId) {
        unreadCounts[siteId.value] = 0
        if (activeSiteId == siteId) publish()
    }

    private fun cancelUnreadRefresh(siteId: SiteId) {
        unreadSeqs[siteId.value] = (unreadSeqs[siteId.value] ?: 0L) + 1L
        unreadJobs.remove(siteId.value)?.cancel()
    }

    private fun refreshUnreadCount(siteId: SiteId) {
        val site = siteRegistry.find(siteId) ?: return
        val notifSource = site.notifications ?: return
        if (accounts[siteId.value] == null) return
        val seq = (unreadSeqs[siteId.value] ?: 0L) + 1L
        unreadSeqs[siteId.value] = seq
        unreadJobs[siteId.value]?.cancel()
        unreadJobs[siteId.value] = viewModelScope.launch {
            suspendRunCatching { notifSource.getUnreadCount() }
                .onSuccess { count ->
                    if (unreadSeqs[siteId.value] == seq && accounts[siteId.value] != null) {
                        updateUnreadCount(siteId, count)
                    }
                }
        }
    }

    private fun reloadAuthTabIfNeeded(siteId: SiteId) {
        val current = siteStates[siteId.value] ?: return
        val selectedTab = current.tabs.firstOrNull { it.id == current.selectedTabId } ?: return
        if (!selectedTab.requiresAuth) return
        if (current.topics.isNotEmpty() && current.errorMessage == null) return
        val site = siteRegistry.find(siteId) ?: return
        loadSite(site, tabIdOverride = selectedTab.id, forceRefresh = false, isPullRefresh = false)
    }

    private fun emitNotice(notice: FeedNotice) {
        _state.update { it.copy(notice = notice) }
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
            loadSite(site, tabIdOverride = existing?.selectedTabId, forceRefresh = false, isPullRefresh = false)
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

        val cachedFresh = cacheCoordinator?.feedCache?.getFresh(siteId, tabId, INITIAL_PAGE_KEY)
        if (cachedFresh != null) {
            updateSiteState(siteId) {
                it.copy(
                    selectedTabId = tabId,
                    topics = cachedFresh.items,
                    nextCursor = cachedFresh.nextCursor,
                    isLoading = false,
                    refreshPhase = RefreshPhase.Idle,
                    isLoadingMore = false,
                    loaded = true,
                    errorMessage = null,
                    loadSeq = it.loadSeq + 1L,
                    loadMoreSeq = it.loadMoreSeq + 1L,
                )
            }
            return
        }
        val cachedStale = cacheCoordinator?.feedCache?.getStale(siteId, tabId, INITIAL_PAGE_KEY)
        updateSiteState(siteId) {
            it.copy(
                selectedTabId = tabId,
                topics = cachedStale?.items ?: emptyList(),
                nextCursor = cachedStale?.nextCursor,
                isLoading = cachedStale == null,
                refreshPhase = if (cachedStale != null) RefreshPhase.BackgroundRevalidating else RefreshPhase.Idle,
                isLoadingMore = false,
                loaded = cachedStale != null,
                errorMessage = null,
            )
        }
        loadSite(site, tabIdOverride = tabId, forceRefresh = false, isPullRefresh = false)
    }

    fun refresh() {
        val siteId = activeSiteId ?: return
        val site = siteRegistry.find(siteId) ?: return
        val current = siteStates[siteId.value] ?: return
        if (current.isRefreshing || current.isLoading) return
        val tabId = current.selectedTabId
            ?: current.tabs.firstOrNull { !it.requiresAuth || accounts[siteId.value] != null }?.id
            ?: current.tabs.firstOrNull()?.id
        if (tabId != null) {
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
        }
        loadSite(site, tabIdOverride = tabId, forceRefresh = true, isPullRefresh = tabId != null)
    }

    fun loadMore() {
        val siteId = activeSiteId ?: return
        val site = siteRegistry.find(siteId) ?: return
        val current = siteStates[siteId.value] ?: return
        val cursor = current.nextCursor ?: return
        val tabId = current.selectedTabId ?: return
        if (current.isLoadingMore || current.isLoading || current.isRefreshing) return

        // 若后台 SWR 首屏回源尚未结束，取消它并推进 loadSeq，杜绝迟到的第 1 页覆盖用户已翻到的第 2 页。
        if (current.refreshPhase == RefreshPhase.BackgroundRevalidating) {
            loadJobs.remove(siteId.value)?.cancel()
        }
        loadMoreJobs.remove(siteId.value)?.cancel()
        var myLoadSeq = 0L
        var myMoreSeq = 0L
        updateSiteState(siteId) { state ->
            val nextLoadSeq = if (state.refreshPhase == RefreshPhase.BackgroundRevalidating) {
                state.loadSeq + 1L
            } else {
                state.loadSeq
            }
            val nextMoreSeq = state.loadMoreSeq + 1L
            myLoadSeq = nextLoadSeq
            myMoreSeq = nextMoreSeq
            state.copy(
                refreshPhase = RefreshPhase.Idle,
                isLoadingMore = true,
                loadSeq = nextLoadSeq,
                loadMoreSeq = nextMoreSeq,
            )
        }
        loadMoreJobs[siteId.value] = viewModelScope.launch {
            val epoch = epochFor(siteId)
            try {
                val page = runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                    site.feed.getFeed(tabId, cursor, forceRefresh = false)
                }
                if (epochFor(siteId) != epoch) {
                    clearStaleLoadMoreIfOwned(siteId, myLoadSeq, myMoreSeq)
                    return@launch
                }
                updateSiteState(siteId) { state ->
                    if (state.loadSeq != myLoadSeq ||
                        state.loadMoreSeq != myMoreSeq ||
                        state.selectedTabId != tabId ||
                        state.nextCursor != cursor
                    ) {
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
                if (epochFor(siteId) != epoch) {
                    clearStaleLoadMoreIfOwned(siteId, myLoadSeq, myMoreSeq)
                    return@launch
                }
                val message = error.toUserMessage()
                val requireLogin = error is ForumError.AuthRequired
                val state = siteStates[siteId.value]
                val stillCurrent = state?.loadSeq == myLoadSeq &&
                    state.loadMoreSeq == myMoreSeq &&
                    state.selectedTabId == tabId &&
                    state.nextCursor == cursor
                val hasTopics = state?.topics?.isNotEmpty() == true
                updateSiteState(siteId) { currentState ->
                    if (currentState.loadSeq == myLoadSeq &&
                        currentState.loadMoreSeq == myMoreSeq &&
                        currentState.selectedTabId == tabId &&
                        currentState.nextCursor == cursor
                    ) {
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
            suspendRunCatching { preferencesStore.markTopicRead(siteId, topicId) }
        }
    }

    fun logoutActiveSite() {
        val siteId = activeSiteId ?: return
        if (!loggingOutSites.add(siteId.value)) return
        publish()
        viewModelScope.launch {
            val previousAccount = accounts[siteId.value]
            try {
                sessionCoordinator.logout(siteId)
                accounts[siteId.value] = null
                clearPersonalPaneControllers(siteId)
                resetSiteAfterLogout(siteId, reloadActive = true)
                if (activeSiteId == siteId) {
                    publish()
                    emitNotice(FeedNotice("已退出登录"))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                accounts[siteId.value] = previousAccount
                publish()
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
            } finally {
                loggingOutSites -= siteId.value
                publish()
            }
        }
    }

    /**
     * 清理某站点的登录态个人内容：清空未读与当前列表、推进缓存代际/清理 WebStorage，
     * 并切回公开 Tab；若该站点仍是当前站点则立即以匿名态重新加载。
     */
    private suspend fun resetSiteAfterLogout(siteId: SiteId, reloadActive: Boolean) {
        cancelUnreadRefresh(siteId)
        unreadCounts[siteId.value] = 0
        loadJobs.remove(siteId.value)?.cancel()
        loadMoreJobs.remove(siteId.value)?.cancel()
        val currentAccount = accounts[siteId.value]
        clearPersonalPaneControllers(
            siteId = siteId,
            keepKey = currentAccount?.let { PaneScopeKey.forAccount(siteId, it) },
        )
        val site = siteRegistry.find(siteId)
        site?.descriptor?.baseUrl?.let { baseUrl ->
            SiteWebStorageCleaner.clearForBaseUrl(baseUrl)
        }
        val current = siteStates[siteId.value]
        val currentTab = current?.tabs?.firstOrNull { it.id == current.selectedTabId }
        val publicTab = currentTab?.takeIf { !it.requiresAuth }
            ?: current?.tabs?.firstOrNull { !it.requiresAuth }
        val isActive = activeSiteId == siteId
        if (publicTab != null) {
            updateSiteState(siteId) {
                it.copy(
                    selectedTabId = publicTab.id,
                    topics = emptyList(),
                    nextCursor = null,
                    isLoading = isActive,
                    refreshPhase = RefreshPhase.Idle,
                    isLoadingMore = false,
                    loaded = false,
                    errorMessage = null,
                    loadSeq = it.loadSeq + 1L,
                    loadMoreSeq = it.loadMoreSeq + 1L,
                )
            }
            if (isActive && reloadActive && site != null) {
                loadSite(site, tabIdOverride = publicTab.id, forceRefresh = false, isPullRefresh = false)
            }
        } else {
            updateSiteState(siteId) {
                it.copy(
                    topics = emptyList(),
                    nextCursor = null,
                    loaded = false,
                    isLoading = false,
                    refreshPhase = RefreshPhase.Idle,
                    isLoadingMore = false,
                    errorMessage = null,
                    loadSeq = it.loadSeq + 1L,
                    loadMoreSeq = it.loadMoreSeq + 1L,
                )
            }
        }
        publish()
    }

    fun consumeNotice() {
        _state.update { it.copy(notice = null) }
    }

    private fun loadSite(
        site: ForumSite,
        tabIdOverride: String? = null,
        forceRefresh: Boolean,
        isPullRefresh: Boolean,
    ) {
        val siteId = site.descriptor.id
        loadJobs.remove(siteId.value)?.cancel()
        loadMoreJobs.remove(siteId.value)?.cancel()
        var mySeq = 0L
        updateSiteState(siteId) { current ->
            val nextSeq = current.loadSeq + 1L
            mySeq = nextSeq
            val keepVisibleItems = isPullRefresh || current.topics.isNotEmpty()
            current.copy(
                isLoading = !isPullRefresh && !keepVisibleItems,
                refreshPhase = if (isPullRefresh) {
                    RefreshPhase.Pulling
                } else if (keepVisibleItems) {
                    RefreshPhase.BackgroundRevalidating
                } else {
                    RefreshPhase.Idle
                },
                isLoadingMore = false,
                errorMessage = null,
                loadSeq = nextSeq,
                loadMoreSeq = current.loadMoreSeq + 1L,
            )
        }
        val existingTabs = siteStates[siteId.value]?.tabs.orEmpty()
        val existingSelectedTab = siteStates[siteId.value]?.selectedTabId

        loadJobs[siteId.value] = viewModelScope.launch {
            var resolvedTabs: List<FeedTab>? = existingTabs.takeIf { it.isNotEmpty() }
            var resolvedTabId: String? = null
            var diskJob: Job? = null
            val epoch = epochFor(siteId)
            try {
                val tabs = existingTabs.takeIf { it.isNotEmpty() }
                    ?: runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                        site.feed.getTabs()
                    }
                if (!isCurrentLoad(siteId, mySeq, epoch)) {
                    clearStaleLoadingIfOwned(siteId, mySeq)
                    return@launch
                }
                resolvedTabs = tabs
                val loggedIn = accounts[siteId.value] != null
                val selectedTab = tabIdOverride
                    ?.takeIf { id -> tabs.any { it.id == id } }
                    ?: existingSelectedTab?.takeIf { id -> tabs.any { it.id == id } }
                    ?: tabs.firstOrNull { tab -> !tab.requiresAuth || loggedIn }?.id
                    ?: tabs.firstOrNull()?.id
                resolvedTabId = selectedTab

                val tab = tabs.firstOrNull { it.id == selectedTab }
                if (tab != null && tab.requiresAuth && !loggedIn) {
                    updateSiteState(siteId) {
                        if (it.loadSeq != mySeq) {
                            it
                        } else {
                            it.copy(
                                tabs = tabs,
                                selectedTabId = selectedTab,
                                topics = emptyList(),
                                nextCursor = null,
                                isLoading = false,
                                refreshPhase = RefreshPhase.Idle,
                                isLoadingMore = false,
                                loaded = true,
                                errorMessage = null,
                            )
                        }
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
                        if (it.loadSeq != mySeq) {
                            it
                        } else {
                            it.copy(
                                tabs = tabs,
                                selectedTabId = null,
                                topics = emptyList(),
                                nextCursor = null,
                                isLoading = false,
                                refreshPhase = RefreshPhase.Idle,
                                isLoadingMore = false,
                                loaded = true,
                                errorMessage = null,
                            )
                        }
                    }
                    return@launch
                }

                if (!forceRefresh) {
                    val fresh = cacheCoordinator?.feedCache?.getFresh(
                        siteId,
                        selectedTab,
                        INITIAL_PAGE_KEY,
                    )
                    if (fresh != null) {
                        if (!isCurrentLoad(siteId, mySeq, epoch)) return@launch
                        updateSiteState(siteId) {
                            if (it.loadSeq != mySeq) {
                                it
                            } else {
                                it.copy(
                                    tabs = tabs,
                                    selectedTabId = selectedTab,
                                    topics = fresh.items,
                                    nextCursor = fresh.nextCursor,
                                    isLoading = false,
                                    refreshPhase = RefreshPhase.Idle,
                                    isLoadingMore = false,
                                    loaded = true,
                                    errorMessage = null,
                                )
                            }
                        }
                        return@launch
                    }
                    val stale = cacheCoordinator?.feedCache?.getStale(
                        siteId,
                        selectedTab,
                        INITIAL_PAGE_KEY,
                    )
                    if (stale != null) {
                        if (!isCurrentLoad(siteId, mySeq, epoch)) return@launch
                        updateSiteState(siteId) {
                            if (it.loadSeq != mySeq) {
                                it
                            } else {
                                it.copy(
                                    tabs = tabs,
                                    selectedTabId = selectedTab,
                                    topics = stale.items,
                                    nextCursor = stale.nextCursor,
                                    isLoading = false,
                                    refreshPhase = RefreshPhase.BackgroundRevalidating,
                                    isLoadingMore = false,
                                    loaded = true,
                                    errorMessage = null,
                                )
                            }
                        }
                    } else if (cacheCoordinator != null) {
                        // 并行读取磁盘快照与发起网络回源，消除冷启磁盘 I/O 阻塞网络发包的瀑布。
                        diskJob = launch {
                            val diskSnapshot = suspendRunCatching {
                                cacheCoordinator.diskCache.getFeed(siteId, selectedTab, INITIAL_PAGE_KEY)
                            }.getOrNull() ?: return@launch
                            if (diskSnapshot.items.isEmpty()) return@launch
                            if (!isCurrentLoad(siteId, mySeq, epoch)) return@launch
                            updateSiteState(siteId) {
                                if (it.loadSeq != mySeq || it.topics.isNotEmpty()) {
                                    it
                                } else {
                                    it.copy(
                                        tabs = tabs,
                                        selectedTabId = selectedTab,
                                        topics = diskSnapshot.items,
                                        nextCursor = diskSnapshot.nextCursor,
                                        isLoading = false,
                                        refreshPhase = RefreshPhase.BackgroundRevalidating,
                                        isLoadingMore = false,
                                        loaded = true,
                                        errorMessage = null,
                                    )
                                }
                            }
                        }
                    }
                }

                val request: suspend () -> PagedResult<TopicCard> = {
                    runWithChallengeRetry(challengeBridge, sessionGeneration, siteId) {
                        site.feed.getFeed(selectedTab, PageCursor.Initial, forceRefresh)
                    }
                }
                val page = if (!forceRefresh && cacheCoordinator != null) {
                    cacheCoordinator.deduplicator.execute(
                        siteId = siteId,
                        epoch = epoch,
                        key = "feed:$selectedTab:$INITIAL_PAGE_KEY",
                        block = request,
                    )
                } else {
                    request()
                }
                diskJob?.cancel()
                if (!isCurrentLoad(siteId, mySeq, epoch)) {
                    clearStaleLoadingIfOwned(siteId, mySeq)
                    return@launch
                }
                updateSiteState(siteId) {
                    if (it.loadSeq != mySeq) {
                        it
                    } else {
                        it.copy(
                            tabs = tabs,
                            selectedTabId = selectedTab,
                            topics = page.items,
                            nextCursor = page.nextCursor,
                            isLoading = false,
                            refreshPhase = RefreshPhase.Idle,
                            isLoadingMore = false,
                            loaded = true,
                            errorMessage = null,
                        )
                    }
                }
                cacheCoordinator?.let { coordinator ->
                    coordinator.feedCache.put(
                        siteId = siteId,
                        tabId = selectedTab,
                        pageKey = INITIAL_PAGE_KEY,
                        result = page,
                        expectedEpoch = epoch,
                    )
                    viewModelScope.launch {
                        if (coordinator.epochManager.currentEpoch(siteId) != epoch) return@launch
                        suspendRunCatching {
                            coordinator.diskCache.putFeed(
                                siteId = siteId,
                                tabId = selectedTab,
                                pageKey = INITIAL_PAGE_KEY,
                                result = page,
                                expectedEpoch = epoch,
                                epochManager = coordinator.epochManager,
                            )
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                diskJob?.cancel()
                throw cancel
            } catch (error: Throwable) {
                diskJob?.cancel()
                if (!isCurrentLoad(siteId, mySeq, epoch)) {
                    clearStaleLoadingIfOwned(siteId, mySeq)
                    return@launch
                }
                val message = error.toUserMessage()
                val requireLogin = error is ForumError.AuthRequired
                val previousState = siteStates[siteId.value]
                val hasVisibleTopics = previousState?.topics?.isNotEmpty() == true
                val wasBackgroundRevalidating =
                    previousState?.refreshPhase == RefreshPhase.BackgroundRevalidating
                updateSiteState(siteId) {
                    if (it.loadSeq != mySeq) {
                        it
                    } else {
                        it.copy(
                            tabs = resolvedTabs ?: it.tabs,
                            selectedTabId = resolvedTabId ?: it.selectedTabId,
                            isLoading = false,
                            refreshPhase = RefreshPhase.Idle,
                            isLoadingMore = false,
                            loaded = true,
                            errorMessage = if (hasVisibleTopics) null else message,
                        )
                    }
                }
                if (hasVisibleTopics && activeSiteId == siteId && (!wasBackgroundRevalidating || requireLogin)) {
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

    private fun isCurrentLoad(siteId: SiteId, seq: Long, epoch: Long): Boolean =
        epochFor(siteId) == epoch && siteStates[siteId.value]?.loadSeq == seq

    private fun clearStaleLoadingIfOwned(siteId: SiteId, seq: Long) {
        updateSiteState(siteId) { current ->
            if (current.loadSeq == seq && (current.isLoading || current.refreshPhase != RefreshPhase.Idle)) {
                current.copy(isLoading = false, refreshPhase = RefreshPhase.Idle)
            } else {
                current
            }
        }
    }

    private fun clearStaleLoadMoreIfOwned(siteId: SiteId, loadSeq: Long, loadMoreSeq: Long) {
        updateSiteState(siteId) { current ->
            if (current.loadSeq == loadSeq && current.loadMoreSeq == loadMoreSeq && current.isLoadingMore) {
                current.copy(isLoadingMore = false)
            } else {
                current
            }
        }
    }

    private fun epochFor(siteId: SiteId): Long =
        cacheCoordinator?.epochManager?.currentEpoch(siteId) ?: 0L

    private fun updateSiteState(
        siteId: SiteId,
        transform: (SiteFeedAggregate) -> SiteFeedAggregate,
    ) {
        siteStates[siteId.value] = transform(siteStates[siteId.value] ?: SiteFeedAggregate())
        if (activeSiteId == siteId) publish()
    }

    private fun publish() {
        val siteId = activeSiteId ?: return
        val siteState = siteStates[siteId.value] ?: SiteFeedAggregate()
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
                isLoggingOut = siteId.value in loggingOutSites,
                loaded = siteState.loaded,
                errorMessage = siteState.errorMessage,
                supportsSearch = capabilities?.supportsSearch == true && activeSiteObject?.search != null,
                supportsNotifications = capabilities?.supportsNotifications == true &&
                    activeSiteObject?.notifications != null,
                supportsMembers = activeSiteObject?.members != null,
            )
        }
    }

    private companion object {
        const val INITIAL_PAGE_KEY = "initial"
    }
}
