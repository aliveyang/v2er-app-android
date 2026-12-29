package me.ghui.v2er.v3.feature.topic

import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v3.core.data.preferences.TopicDraft
import me.ghui.v2er.v3.core.data.repository.AuthRepository
import me.ghui.v2er.v3.core.data.repository.EditorRepository
import me.ghui.v2er.v3.core.data.repository.ImgurRepository
import me.ghui.v2er.v3.core.data.repository.SettingsRepository
import me.ghui.v2er.v3.core.data.repository.TopicRepository
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.model.AppendTopicPage
import me.ghui.v2er.v3.core.model.AuthResult
import me.ghui.v2er.v3.core.model.CreateTopicPage
import me.ghui.v2er.v3.core.model.DailyCheckInInfo
import me.ghui.v2er.v3.core.model.DarkModeConfig
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.ImgurUploadItem
import me.ghui.v2er.v3.core.model.LoginParam
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.ReplySortOrder
import me.ghui.v2er.v3.core.model.ThankResult
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.model.TopicActionState
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.TopicReply
import me.ghui.v2er.v3.core.model.UserSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TopicViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var topicRepo: FakeTopicRepository
    private lateinit var editorRepo: FakeEditorRepository
    private lateinit var imgurRepo: FakeImgurRepository
    private lateinit var settingsRepo: FakeSettingsRepository
    private lateinit var authRepo: FakeAuthRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        topicRepo = FakeTopicRepository()
        editorRepo = FakeEditorRepository()
        imgurRepo = FakeImgurRepository()
        settingsRepo = FakeSettingsRepository()
        authRepo = FakeAuthRepository()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `serves cached topic immediately and blocks all once-dependent mutations until fresh fetch completes`() = runTest {
        val cachedPage = sampleTopicPage(title = "Cached Title", once = "stale_once")
        val freshDeferred = CompletableDeferred<TopicPage>()
        topicRepo.cachedPage = cachedPage
        topicRepo.fetchDeferred = freshDeferred

        val vm = createViewModel()
        vm.loadTopic("12345")

        // Immediately shows cached topic with stale-cache guard active
        assertEquals("Cached Title", vm.uiState.value.detail?.title)
        assertTrue(vm.uiState.value.isShowingCachedTopic)
        assertTrue(vm.uiState.value.isSyncingFresh)

        vm.updateReplyInput("hello cached")

        vm.events.test {
            vm.sendReply()
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.toggleStar()
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.thankTopic()
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.thankReply(cachedPage.replies.first())
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.ignoreTopic()
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.ignoreReply(cachedPage.replies.first())
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.reportTopic()
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.stickyTopic()
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )

            vm.fadeTopic()
            assertEquals(
                TopicViewModel.STALE_CACHE_GUARD_MESSAGE,
                (awaitItem() as TopicUiEvent.ShowSnackbar).message,
            )
            cancelAndIgnoreRemainingEvents()
        }

        // Verify zero mutations reached repository while showing cached topic
        assertEquals(0, topicRepo.mutationCallCount)

        // Complete fresh fetch -> guard lifts
        val freshPage = sampleTopicPage(title = "Fresh Title", once = "fresh_once")
        freshDeferred.complete(freshPage)
        advanceUntilIdle()

        assertEquals("Fresh Title", vm.uiState.value.detail?.title)
        assertFalse(vm.uiState.value.isShowingCachedTopic)
        assertFalse(vm.uiState.value.isSyncingFresh)

        // Now mutations succeed with fresh once
        vm.toggleStar()
        advanceUntilIdle()
        assertEquals(1, topicRepo.mutationCallCount)
        assertEquals("fresh_once", topicRepo.lastUsedOnce)
    }

    @Test
    fun `sorting replies and toggling scan order syncs with settingsRepository`() = runTest {
        val page = sampleTopicPage(
            replies = listOf(
                TopicReply(id = "r1", floor = 1, authorName = "alice", thanksCount = 1),
                TopicReply(id = "r2", floor = 2, authorName = "bob", thanksCount = 10),
                TopicReply(id = "r3", floor = 3, authorName = "carol", thanksCount = 5),
            ),
        )
        topicRepo.freshPage = page

        val vm = createViewModel()
        vm.loadTopic("12345")
        advanceUntilIdle()

        assertEquals(listOf(1, 2, 3), vm.uiState.value.sortedReplies.map { it.floor })

        vm.setReplySortOrder(ReplySortOrder.BY_POPULAR)
        assertEquals(listOf(2, 3, 1), vm.uiState.value.sortedReplies.map { it.floor })

        vm.setReplySortOrder(ReplySortOrder.BY_TIME)
        vm.toggleScanInReverse()
        advanceUntilIdle()

        assertTrue(vm.uiState.value.isScanInReverse)
        assertEquals(listOf(3, 2, 1), vm.uiState.value.sortedReplies.map { it.floor })
        assertTrue(settingsRepo.settingsFlow.value.reverseReplyOrder)
    }

    @Test
    fun `mention autocomplete and mentioned reply bottom sheet work`() = runTest {
        val page = sampleTopicPage(
            authorName = "op_user",
            replies = listOf(
                TopicReply(id = "r1", floor = 1, authorName = "alice", contentHtml = "hi"),
                TopicReply(id = "r2", floor = 2, authorName = "alex", contentHtml = "yo"),
                TopicReply(id = "r3", floor = 3, authorName = "alice", contentHtml = "second"),
            ),
        )
        topicRepo.freshPage = page

        val vm = createViewModel()
        vm.loadTopic("12345")
        advanceUntilIdle()

        vm.updateReplyInput("hello @al")
        assertEquals(listOf("alex", "alice"), vm.uiState.value.mentionSuggestions)

        vm.selectMentionSuggestion("alice")
        assertEquals("hello @alice ", vm.uiState.value.replyInput)

        vm.openMentionedReplies("alice")
        assertEquals("alice", vm.uiState.value.mentionedSheetMember)
        assertEquals(listOf(1, 3), vm.uiState.value.mentionedSheetReplies.map { it.floor })

        vm.dismissMentionedReplies()
        assertEquals(null, vm.uiState.value.mentionedSheetMember)
    }

    @Test
    fun `reply draft is restored, auto-saved, and cleared on send`() = runTest {
        editorRepo.replyDrafts["12345"] = "existing draft"
        topicRepo.freshPage = sampleTopicPage(once = "valid_once")

        val vm = createViewModel()
        vm.loadTopic("12345")
        advanceUntilIdle()

        assertEquals("existing draft", vm.uiState.value.replyInput)
        assertTrue(vm.uiState.value.isReplyBarExpanded)

        vm.updateReplyInput("updated reply text")
        advanceTimeBy(400)
        advanceUntilIdle()
        assertEquals("updated reply text", editorRepo.replyDrafts["12345"])

        vm.sendReply()
        advanceUntilIdle()

        assertEquals("", vm.uiState.value.replyInput)
        assertFalse(editorRepo.replyDrafts.containsKey("12345"))
    }

    @Test
    fun `imgur upload appends link to reply input`() = runTest {
        topicRepo.freshPage = sampleTopicPage()
        val vm = createViewModel()
        vm.loadTopic("12345")
        advanceUntilIdle()

        vm.uploadReplyImage(byteArrayOf(1, 2, 3), "test.jpg", "image/jpeg")
        advanceUntilIdle()

        assertTrue(vm.uiState.value.replyInput.contains("https://i.imgur.com/mock.jpg"))
    }

    private fun createViewModel(): TopicViewModel = TopicViewModel(
        topicRepository = topicRepo,
        editorRepository = editorRepo,
        imgurRepository = imgurRepo,
        settingsRepository = settingsRepo,
        authRepository = authRepo,
    )

    private fun sampleTopicPage(
        title: String = "Sample Topic",
        authorName: String = "op_user",
        once: String = "once_123",
        replies: List<TopicReply> = listOf(
            TopicReply(id = "r1", floor = 1, authorName = "alice", contentHtml = "<p>hello</p>"),
        ),
    ): TopicPage = TopicPage(
        detail = TopicDetail(
            id = "12345",
            title = title,
            contentHtml = "<p>body</p>",
            authorName = authorName,
            nodeName = "android",
            nodeTitle = "Android",
            replyCount = replies.size,
        ),
        replies = replies,
        actionState = TopicActionState(
            once = once,
            canSendThanks = true,
            canReport = true,
            reportUrl = "/report/topic/12345?t=1",
            stickyUrl = "/sticky/topic/12345?t=1",
            fadeUrl = "/fade/topic/12345?t=1",
        ),
        currentPage = 1,
        totalPages = 1,
    )
}

private class FakeTopicRepository : TopicRepository {
    var cachedPage: TopicPage? = null
    var freshPage: TopicPage? = null
    var fetchDeferred: CompletableDeferred<TopicPage>? = null
    var mutationCallCount: Int = 0
    var lastUsedOnce: String = ""

    override fun getCachedTopic(topicId: String, page: Int): TopicPage? = cachedPage

    override suspend fun fetchTopic(topicId: String, page: Int): TopicPage {
        fetchDeferred?.let { return it.await() }
        return freshPage ?: error("No freshPage configured")
    }

    override suspend fun replyTopic(topicId: String, content: String, once: String): TopicPage {
        mutationCallCount++
        lastUsedOnce = once
        return freshPage ?: cachedPage!!
    }

    override suspend fun starTopic(topicId: String, once: String): TopicPage {
        mutationCallCount++
        lastUsedOnce = once
        val base = freshPage ?: cachedPage!!
        return base.copy(actionState = base.actionState.copy(isStarred = true))
    }

    override suspend fun unstarTopic(topicId: String, once: String): TopicPage {
        mutationCallCount++
        lastUsedOnce = once
        val base = freshPage ?: cachedPage!!
        return base.copy(actionState = base.actionState.copy(isStarred = false))
    }

    override suspend fun thankTopic(topicId: String, once: String): ThankResult {
        mutationCallCount++
        lastUsedOnce = once
        return ThankResult(success = true)
    }

    override suspend fun thankReply(topicId: String, replyId: String, once: String): ThankResult {
        mutationCallCount++
        lastUsedOnce = once
        return ThankResult(success = true)
    }

    override suspend fun ignoreTopic(topicId: String, once: String): NewsPage {
        mutationCallCount++
        lastUsedOnce = once
        return NewsPage()
    }

    override suspend fun ignoreReply(topicId: String, replyId: String, once: String): Boolean {
        mutationCallCount++
        lastUsedOnce = once
        return true
    }

    override suspend fun fadeTopic(topicId: String, fadePathOrUrl: String): TopicPage {
        mutationCallCount++
        return freshPage ?: cachedPage!!
    }

    override suspend fun stickyTopic(topicId: String, stickyPathOrUrl: String): TopicPage {
        mutationCallCount++
        return freshPage ?: cachedPage!!
    }

    override suspend fun reportTopic(topicId: String, reportPathOrUrl: String): Boolean {
        mutationCallCount++
        return true
    }

    override suspend fun voteTopic(topicId: String, votePathOrUrl: String): Boolean {
        mutationCallCount++
        return true
    }
}

private class FakeEditorRepository : EditorRepository {
    val replyDrafts = mutableMapOf<String, String>()
    override val topicDraft: Flow<TopicDraft> = flowOf(TopicDraft())

    override suspend fun getCreateTopicPage(): CreateTopicPage = CreateTopicPage(once = "once")
    override suspend fun createTopic(title: String, content: String, nodeName: String, once: String): TopicPage =
        TopicPage(detail = TopicDetail(id = "999", title = title))
    override suspend fun getAppendTopicPage(topicId: String): AppendTopicPage = AppendTopicPage(once = "once")
    override suspend fun appendTopic(topicId: String, content: String, once: String): TopicPage =
        TopicPage(detail = TopicDetail(id = topicId, title = "t"))

    override fun getReplyDraft(topicId: String): Flow<String> = flowOf(replyDrafts[topicId].orEmpty())
    override suspend fun saveReplyDraft(topicId: String, content: String) {
        replyDrafts[topicId] = content
    }
    override suspend fun clearReplyDraft(topicId: String) {
        replyDrafts.remove(topicId)
    }
    override suspend fun saveTopicDraft(title: String, content: String, nodeName: String) = Unit
    override suspend fun clearTopicDraft() = Unit
}

private class FakeImgurRepository : ImgurRepository {
    override val uploadHistory: Flow<List<ImgurUploadItem>> = flowOf(emptyList())
    override suspend fun uploadImage(bytes: ByteArray, fileName: String, mimeType: String): ImgurUploadItem =
        ImgurUploadItem(id = "img1", link = "https://i.imgur.com/mock.jpg")
    override suspend fun deleteUploadItem(id: String) = Unit
    override suspend fun clearHistory() = Unit
}

private class FakeSettingsRepository : SettingsRepository {
    val settingsFlow = MutableStateFlow(AppSettings())
    override val settings: Flow<AppSettings> = settingsFlow
    override val lastSelectTab: Flow<HomeTab> = flowOf(HomeTab.ALL)
    override val xnaSubTab: Flow<Int> = flowOf(0)
    override val starSubTab: Flow<Int> = flowOf(0)
    override val dynamicShortcutVersion: Flow<Int> = flowOf(0)

    override suspend fun setLastSelectTab(tab: HomeTab) = Unit
    override suspend fun setXnaSubTab(index: Int) = Unit
    override suspend fun setStarSubTab(index: Int) = Unit
    override suspend fun setDynamicShortcutVersion(version: Int) = Unit
    override suspend fun updateThemeStyle(style: ThemeStyle) = Unit
    override suspend fun updateDarkModeConfig(config: DarkModeConfig) = Unit
    override suspend fun updateFontScale(scale: FontScale) = Unit
    override suspend fun updateLongPressToThank(enabled: Boolean) = Unit
    override suspend fun updateAutoCheckIn(enabled: Boolean) = Unit
    override suspend fun updateReverseReplyOrder(enabled: Boolean) {
        settingsFlow.value = settingsFlow.value.copy(reverseReplyOrder = enabled)
    }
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

private class FakeAuthRepository : AuthRepository {
    override val session: Flow<UserSession?> = MutableStateFlow(UserSession(username = "tester", isLoggedIn = true))
    override fun captchaImageUrl(once: String): String = ""
    override suspend fun getLoginParam(): LoginParam = LoginParam("u", "p", "o")
    override suspend fun signIn(loginParam: LoginParam, username: String, password: String, captcha: String): AuthResult =
        AuthResult.Success()
    override suspend fun submitTwoFactor(once: String, code: String): AuthResult = AuthResult.Success()
    override suspend fun completeGoogleSignIn(): UserSession = UserSession(username = "tester")
    override suspend fun refreshDailyCheckIn(): DailyCheckInInfo = DailyCheckInInfo()
    override suspend fun redeemDailyCheckIn(once: String): DailyCheckInInfo = DailyCheckInInfo()
    override suspend fun logout() = Unit
}
