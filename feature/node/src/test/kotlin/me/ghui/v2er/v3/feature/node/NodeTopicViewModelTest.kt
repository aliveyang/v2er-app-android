package me.ghui.v2er.v3.feature.node

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.NodeRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.NodeDetail
import me.ghui.v2er.v3.core.model.NodeOption
import me.ghui.v2er.v3.core.model.NodeTopicPage
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.model.TopicSummary
import me.ghui.v2er.v3.core.model.UserSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NodeTopicViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var authRepository: FakeAuthRepository
    private lateinit var settingsRepository: FakeSettingsRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        nodeRepository = FakeNodeRepository()
        authRepository = FakeAuthRepository()
        settingsRepository = FakeSettingsRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadPopulatesNodeDetailAndTopics() = runTest(testDispatcher) {
        val vm = NodeTopicViewModel(nodeRepository, authRepository, settingsRepository)
        vm.load("android")
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals("android", state.nodeName)
        assertEquals("Android", state.nodeDetail?.title)
        assertEquals(2, state.topics.size)
        assertEquals("Android", state.topics.first().nodeTitle)
        assertEquals(42, state.totalTopics)
        assertTrue(state.hasMore)
        assertFalse(state.isInitialLoading)
        assertNull(state.errorMessage)
    }

    @Test
    fun loadMoreAppendsNextPageAndDeduplicates() = runTest(testDispatcher) {
        val vm = NodeTopicViewModel(nodeRepository, authRepository, settingsRepository)
        vm.load("android")
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(2, state.currentPage)
        assertEquals(3, state.topics.size)
        assertEquals(listOf("1", "2", "3"), state.topics.map { it.id })
        assertFalse(state.hasMore)
        assertFalse(state.isLoadingMore)
    }

    @Test
    fun toggleStarRequiresLoginWhenUnauthenticated() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = null
        val vm = NodeTopicViewModel(nodeRepository, authRepository, settingsRepository)
        vm.load("android")
        advanceUntilIdle()

        vm.events.test {
            vm.toggleStar()
            assertEquals(NodeTopicEvent.RequireLogin, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(0, nodeRepository.starCalls)
    }

    @Test
    fun toggleStarAndIgnoreUpdateStateWhenLoggedIn() = runTest(testDispatcher) {
        authRepository.sessionFlow.value = UserSession(username = "livid", isLoggedIn = true)
        val vm = NodeTopicViewModel(nodeRepository, authRepository, settingsRepository)
        vm.load("android")
        advanceUntilIdle()

        vm.toggleStar()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isStarred)
        assertEquals(1, nodeRepository.starCalls)

        vm.toggleIgnore()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isIgnored)
        assertEquals(1, nodeRepository.ignoreCalls)

        vm.toggleIgnore()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isIgnored)
        assertEquals(1, nodeRepository.unignoreCalls)
    }

    @Test
    fun refreshFailureWithExistingDataKeepsTopics() = runTest(testDispatcher) {
        val vm = NodeTopicViewModel(nodeRepository, authRepository, settingsRepository)
        vm.load("android")
        advanceUntilIdle()

        nodeRepository.failTopics = true
        vm.refresh()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(2, state.topics.size)
        assertNull(state.errorMessage)
        assertFalse(state.isRefreshing)
    }

    private class FakeNodeRepository : NodeRepository {
        var failTopics = false
        var starCalls = 0
        var ignoreCalls = 0
        var unignoreCalls = 0
        private var starred = false

        override suspend fun getNodeDetail(nodeName: String, forceRefresh: Boolean): NodeDetail = NodeDetail(
            id = 39,
            name = nodeName,
            title = "Android",
            topicsCount = 42,
            starsCount = 120,
            header = "Android 开发与讨论",
        )

        override suspend fun getNodeTopics(nodeName: String, page: Int, forceRefresh: Boolean): NodeTopicPage {
            if (failTopics) throw RuntimeException("network error")
            return when (page) {
                1 -> NodeTopicPage(
                    nodeName = nodeName,
                    totalTopics = 42,
                    isStarred = starred,
                    favoriteUrl = if (starred) "/unfavorite/node/39?once=12345" else "/favorite/node/39?once=12345",
                    once = "12345",
                    items = listOf(
                        TopicSummary(id = "1", title = "Topic 1", authorName = "alice", nodeName = nodeName),
                        TopicSummary(id = "2", title = "Topic 2", authorName = "bob", nodeName = nodeName),
                    ),
                    page = 1,
                    hasMore = true,
                )
                else -> NodeTopicPage(
                    nodeName = nodeName,
                    totalTopics = 42,
                    isStarred = starred,
                    favoriteUrl = "/favorite/node/39?once=12345",
                    once = "12345",
                    items = listOf(
                        TopicSummary(id = "2", title = "Topic 2", authorName = "bob", nodeName = nodeName),
                        TopicSummary(id = "3", title = "Topic 3", authorName = "carol", nodeName = nodeName),
                    ),
                    page = page,
                    hasMore = false,
                )
            }
        }

        override suspend fun getAllNodes(forceRefresh: Boolean): List<NodeOption> = emptyList()

        override suspend fun starNode(url: String, referer: String): Boolean {
            starCalls++
            starred = !starred
            return true
        }

        override suspend fun ignoreNode(nodeId: String, once: String, nodeName: String): NodeTopicPage {
            ignoreCalls++
            return NodeTopicPage(nodeName = nodeName, once = "67890")
        }

        override suspend fun unignoreNode(nodeId: String, once: String, nodeName: String): NodeTopicPage {
            unignoreCalls++
            return NodeTopicPage(nodeName = nodeName, once = "67891")
        }
    }

    private class FakeAuthRepository : AuthRepository {
        val sessionFlow = MutableStateFlow<UserSession?>(null)
        override val session: Flow<UserSession?> = sessionFlow
        override fun captchaImageUrl(once: String): String = ""
        override suspend fun getLoginParam(): LoginParam = LoginParam("", "", "")
        override suspend fun signIn(loginParam: LoginParam, username: String, password: String, captcha: String): AuthResult =
            AuthResult.Error("unused")
        override suspend fun submitTwoFactor(once: String, code: String): AuthResult = AuthResult.Error("unused")
        override suspend fun completeGoogleSignIn(): UserSession = UserSession("u")
        override suspend fun refreshDailyCheckIn(): DailyCheckInInfo = DailyCheckInInfo()
        override suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo = DailyCheckInInfo()
        override suspend fun logout() {
            sessionFlow.value = null
        }
    }

    private class FakeSettingsRepository : SettingsRepository {
        val settingsFlow = MutableStateFlow(AppSettings())
        override val settings: Flow<AppSettings> = settingsFlow
        override val lastSelectTab: Flow<HomeTab> = MutableStateFlow(HomeTab.ALL)
        override val xnaSubTab: Flow<Int> = MutableStateFlow(0)
        override val starSubTab: Flow<Int> = MutableStateFlow(0)
        override val dynamicShortcutVersion: Flow<Int> = MutableStateFlow(0)
        override suspend fun setLastSelectTab(tab: HomeTab) = Unit
        override suspend fun setXnaSubTab(index: Int) = Unit
        override suspend fun setStarSubTab(index: Int) = Unit
        override suspend fun setDynamicShortcutVersion(version: Int) = Unit
        override suspend fun updateThemeStyle(style: ThemeStyle) = Unit
        override suspend fun updateDarkModeConfig(config: DarkModeConfig) = Unit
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
