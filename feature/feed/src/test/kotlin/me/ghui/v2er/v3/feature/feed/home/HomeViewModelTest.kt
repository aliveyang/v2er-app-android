package me.ghui.v2er.v3.feature.feed.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.FeedRepository
import me.ghui.v2er.v3.core.data.repository.NotificationRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.DailyHotItem
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.NodeNavItem
import me.ghui.v2er.v3.core.model.NotificationPage
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.model.UserSession
import me.ghui.v2er.v3.core.model.VshareVersionInfo
import me.ghui.v2er.v3.core.model.XnaItem
import me.ghui.v2er.v3.core.model.XnaPage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var feedRepo: FakeFeedRepository
    private lateinit var authRepo: FakeAuthRepository
    private lateinit var notificationRepo: FakeNotificationRepository
    private lateinit var settingsRepo: FakeSettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        feedRepo = FakeFeedRepository()
        authRepo = FakeAuthRepository()
        notificationRepo = FakeNotificationRepository()
        settingsRepo = FakeSettingsRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): HomeViewModel = HomeViewModel(
        feedRepository = feedRepo,
        authRepository = authRepo,
        notificationRepository = notificationRepo,
        settingsRepository = settingsRepo,
    )

    @Test
    fun `initializes with persisted lastSelectTab and loads news and vshare version`() = runTest(testDispatcher) {
        settingsRepo.lastSelectTabFlow.value = HomeTab.TECH
        feedRepo.vshareVersion = VshareVersionInfo(version = 12)
        feedRepo.newsByTab[HomeTab.TECH] = NewsPage(
            items = listOf(TopicSummary(id = "101", title = "Kotlin 2.1", authorName = "alice")),
            unreadCount = 3,
        )

        val vm = createViewModel()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(HomeTab.TECH, state.newsState.selectedTab)
        assertEquals(1, state.newsState.items.size)
        assertEquals("101", state.newsState.items.first().id)
        assertEquals(12, state.vshareVersion)
        assertFalse(state.newsState.hasMore)
    }

    @Test
    fun `ALL tab supports recent pagination and deduplicates items`() = runTest(testDispatcher) {
        settingsRepo.lastSelectTabFlow.value = HomeTab.ALL
        feedRepo.newsByTab[HomeTab.ALL] = NewsPage(
            items = listOf(
                TopicSummary(id = "1", title = "Topic 1", authorName = "a"),
                TopicSummary(id = "2", title = "Topic 2", authorName = "b"),
            ),
            page = 1,
            hasMore = true,
        )
        feedRepo.recentByPage[2] = NewsPage(
            items = listOf(
                TopicSummary(id = "2", title = "Topic 2 dup", authorName = "b"),
                TopicSummary(id = "3", title = "Topic 3", authorName = "c"),
            ),
            page = 2,
            hasMore = false,
        )

        val vm = createViewModel()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.newsState.hasMore)
        assertEquals(listOf("1", "2"), vm.uiState.value.newsState.items.map { it.id })

        vm.loadMoreNews()
        advanceUntilIdle()

        assertEquals(listOf("1", "2", "3"), vm.uiState.value.newsState.items.map { it.id })
        assertEquals(2, vm.uiState.value.newsState.currentPage)
        assertFalse(vm.uiState.value.newsState.hasMore)
    }

    @Test
    fun `selecting home tab persists lastSelectTab and switches feed`() = runTest(testDispatcher) {
        feedRepo.newsByTab[HomeTab.ALL] = NewsPage(
            items = listOf(TopicSummary(id = "1", title = "All", authorName = "a")),
        )
        feedRepo.newsByTab[HomeTab.APPLE] = NewsPage(
            items = listOf(TopicSummary(id = "20", title = "Mac", authorName = "tim")),
        )

        val vm = createViewModel()
        advanceUntilIdle()

        vm.selectHomeTab(HomeTab.APPLE)
        advanceUntilIdle()

        assertEquals(HomeTab.APPLE, settingsRepo.lastSelectTabFlow.value)
        assertEquals(HomeTab.APPLE, vm.uiState.value.newsState.selectedTab)
        assertEquals(listOf("20"), vm.uiState.value.newsState.items.map { it.id })
    }

    @Test
    fun `discover and star tabs persist subTab and load data`() = runTest(testDispatcher) {
        authRepo.sessionFlow.value = UserSession(username = "tester", isLoggedIn = true)
        feedRepo.xnaByPage[1] = XnaPage(
            items = listOf(XnaItem(title = "Blog", link = "https://example.com/1")),
            page = 1,
            hasMore = false,
        )
        feedRepo.nodeNavGroups = listOf(
            NodeNavGroup(category = "Tech", nodes = listOf(NodeNavItem(name = "android", title = "Android"))),
        )
        feedRepo.starredTopicsByPage[1] = NewsPage(
            items = listOf(TopicSummary(id = "s1", title = "Starred", authorName = "bob")),
            page = 1,
            hasMore = false,
        )
        feedRepo.starredNodes = listOf(StarredNodeItem(name = "kotlin", title = "Kotlin", topicCount = 42))

        val vm = createViewModel()
        advanceUntilIdle()

        vm.selectBottomTab(HomeBottomTab.DISCOVER)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.discoverState.xnaItems.size)

        vm.selectDiscoverSubTab(1)
        advanceUntilIdle()
        assertEquals(1, settingsRepo.xnaSubTabFlow.value)
        assertEquals(1, vm.uiState.value.discoverState.nodeNavGroups.size)

        vm.selectBottomTab(HomeBottomTab.STAR)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.starState.topics.size)

        vm.selectStarSubTab(1)
        advanceUntilIdle()
        assertEquals(1, settingsRepo.starSubTabFlow.value)
        assertEquals(1, vm.uiState.value.starState.nodes.size)
    }

    @Test
    fun `auto check-in runs once when logged in and autoCheckIn enabled`() = runTest(testDispatcher) {
        settingsRepo.settingsFlow.value = AppSettings(autoCheckIn = true)
        authRepo.sessionFlow.value = UserSession(username = "alice", isLoggedIn = true)
        authRepo.dailyInfo = DailyCheckInInfo(
            username = "alice",
            hasCheckedIn = false,
            once = "once-123",
            consecutiveDays = 4,
        )
        authRepo.redeemedInfo = DailyCheckInInfo(
            username = "alice",
            hasCheckedIn = true,
            once = "once-123",
            consecutiveDays = 5,
        )

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(1, authRepo.redeemCalls)
        assertTrue(vm.uiState.value.checkInState.info?.hasCheckedIn == true)
        assertEquals(5, vm.uiState.value.checkInState.info?.consecutiveDays)
    }

    @Test
    fun `logout clears session check-in state and unread count reflects repository`() = runTest(testDispatcher) {
        authRepo.sessionFlow.value = UserSession(username = "alice", isLoggedIn = true)
        notificationRepo.updateUnreadCount(7)

        val vm = createViewModel()
        advanceUntilIdle()

        assertEquals(7, vm.uiState.value.unreadCount)
        assertTrue(vm.uiState.value.isLoggedIn)

        vm.logout()
        advanceUntilIdle()

        assertEquals(1, authRepo.logoutCalls)
        assertFalse(vm.uiState.value.isLoggedIn)
        assertNull(vm.uiState.value.checkInState.info)
    }

    @Test
    fun `toggleDarkMode flips between ALWAYS_DARK and ALWAYS_LIGHT`() = runTest(testDispatcher) {
        val vm = createViewModel()
        advanceUntilIdle()

        vm.toggleDarkMode(isCurrentlyDark = false)
        advanceUntilIdle()
        assertEquals(DarkModeMode.ALWAYS_DARK, settingsRepo.settingsFlow.value.darkModeConfig.mode)

        vm.toggleDarkMode(isCurrentlyDark = true)
        advanceUntilIdle()
        assertEquals(DarkModeMode.ALWAYS_LIGHT, settingsRepo.settingsFlow.value.darkModeConfig.mode)
    }

    private class FakeFeedRepository : FeedRepository {
        val newsByTab = mutableMapOf<HomeTab, NewsPage>()
        val recentByPage = mutableMapOf<Int, NewsPage>()
        val xnaByPage = mutableMapOf<Int, XnaPage>()
        var nodeNavGroups: List<NodeNavGroup> = emptyList()
        var dailyHot: List<DailyHotItem> = emptyList()
        val specialCareByPage = mutableMapOf<Int, NewsPage>()
        val starredTopicsByPage = mutableMapOf<Int, NewsPage>()
        var starredNodes: List<StarredNodeItem> = emptyList()
        var vshareVersion: VshareVersionInfo = VshareVersionInfo()

        override suspend fun getNewsPage(tab: HomeTab, page: Int, forceRefresh: Boolean): NewsPage =
            newsByTab[tab] ?: NewsPage()

        override suspend fun getRecentPage(page: Int, forceRefresh: Boolean): NewsPage =
            recentByPage[page] ?: NewsPage(page = page, hasMore = false)

        override suspend fun getXnaPage(page: Int, forceRefresh: Boolean): XnaPage =
            xnaByPage[page] ?: XnaPage(page = page, hasMore = false)

        override suspend fun getNodesNav(forceRefresh: Boolean): List<NodeNavGroup> = nodeNavGroups

        override suspend fun getDailyHot(forceRefresh: Boolean): List<DailyHotItem> = dailyHot

        override suspend fun getSpecialCare(page: Int, forceRefresh: Boolean): NewsPage =
            specialCareByPage[page] ?: NewsPage(page = page, hasMore = false)

        override suspend fun getStarredTopics(page: Int, forceRefresh: Boolean): NewsPage =
            starredTopicsByPage[page] ?: NewsPage(page = page, hasMore = false)

        override suspend fun getStarredNodes(forceRefresh: Boolean): List<StarredNodeItem> = starredNodes

        override suspend fun getVshareVersion(): VshareVersionInfo = vshareVersion

        override fun clearCache() = Unit
    }

    private class FakeAuthRepository : AuthRepository {
        val sessionFlow = MutableStateFlow<UserSession?>(null)
        override val session: Flow<UserSession?> = sessionFlow

        var dailyInfo = DailyCheckInInfo()
        var redeemedInfo = DailyCheckInInfo(hasCheckedIn = true)
        var redeemCalls = 0
        var logoutCalls = 0

        override fun captchaImageUrl(once: String): String = ""
        override suspend fun getLoginParam(): LoginParam = LoginParam("u", "p", "o")
        override suspend fun signIn(
            loginParam: LoginParam,
            username: String,
            password: String,
            captcha: String,
        ): AuthResult = AuthResult.Success()

        override suspend fun submitTwoFactor(once: String, code: String): AuthResult = AuthResult.Success()
        override suspend fun completeGoogleSignIn(): UserSession = UserSession("google")
        override suspend fun refreshDailyCheckIn(): DailyCheckInInfo = dailyInfo
        override suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo {
            redeemCalls++
            return redeemedInfo
        }

        override suspend fun logout() {
            logoutCalls++
            sessionFlow.value = null
        }
    }

    private class FakeNotificationRepository : NotificationRepository {
        private val _unreadCount = MutableStateFlow(0)
        override val unreadCount: StateFlow<Int> = _unreadCount.asStateFlow()

        override fun updateUnreadCount(count: Int) {
            _unreadCount.value = count
        }

        override suspend fun getNotifications(page: Int): NotificationPage = NotificationPage()
    }

    private class FakeSettingsRepository : SettingsRepository {
        val settingsFlow = MutableStateFlow(AppSettings())
        val lastSelectTabFlow = MutableStateFlow(HomeTab.ALL)
        val xnaSubTabFlow = MutableStateFlow(0)
        val starSubTabFlow = MutableStateFlow(0)
        val shortcutVersionFlow = MutableStateFlow(0)

        override val settings: Flow<AppSettings> = settingsFlow
        override val lastSelectTab: Flow<HomeTab> = lastSelectTabFlow
        override val xnaSubTab: Flow<Int> = xnaSubTabFlow
        override val starSubTab: Flow<Int> = starSubTabFlow
        override val dynamicShortcutVersion: Flow<Int> = shortcutVersionFlow

        override suspend fun setLastSelectTab(tab: HomeTab) {
            lastSelectTabFlow.value = tab
        }

        override suspend fun setXnaSubTab(index: Int) {
            xnaSubTabFlow.value = index
        }

        override suspend fun setStarSubTab(index: Int) {
            starSubTabFlow.value = index
        }

        override suspend fun setDynamicShortcutVersion(version: Int) {
            shortcutVersionFlow.value = version
        }

        override suspend fun updateThemeStyle(style: ThemeStyle) {
            settingsFlow.value = settingsFlow.value.copy(themeStyle = style)
        }

        override suspend fun updateDarkModeConfig(config: DarkModeConfig) {
            settingsFlow.value = settingsFlow.value.copy(darkModeConfig = config)
        }

        override suspend fun updateFontScale(scale: FontScale) = Unit
        override suspend fun updateLongPressToThank(enabled: Boolean) = Unit
        override suspend fun updateAutoCheckIn(enabled: Boolean) = Unit
        override suspend fun updateReverseReplyOrder(enabled: Boolean) = Unit
        override suspend fun updateUseBuiltInBrowser(enabled: Boolean) = Unit
        override suspend fun updateScrollToCollapseTopBar(enabled: Boolean) = Unit
        override suspend fun updateTitleOverviewTwoLines(enabled: Boolean) = Unit
        override suspend fun updateHideReplyButton(enabled: Boolean) = Unit
        override suspend fun updateHighlightCommentCount(enabled: Boolean) = Unit
        override suspend fun updateHighlightOpReply(enabled: Boolean) = Unit
        override suspend fun updateDisableListAnimation(enabled: Boolean) = Unit
        override suspend fun updateImgurClientId(clientId: String) = Unit
        override suspend fun updateDefaultHomeTab(tab: HomeTab) = Unit
        override suspend fun updateNetworkExitConfig(newConfig: NetworkExitConfig) = Unit
    }
}
