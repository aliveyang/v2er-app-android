package me.ghui.v2er.v4.feature.forum

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheEpochManager
import me.ghui.v2er.v4.core.data.cache.MultiSiteDiskSnapshotCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteFeedMemoryCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteInFlightDeduplicator
import me.ghui.v2er.v4.core.data.cache.MultiSiteTopicMemoryCache
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthSource
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.FeedSource
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.InlineSpan
import me.ghui.v2er.v4.core.forum.MemberProfile
import me.ghui.v2er.v4.core.forum.MemberSource
import me.ghui.v2er.v4.core.forum.NotificationItem
import me.ghui.v2er.v4.core.forum.NotificationSource
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SearchQuery
import me.ghui.v2er.v4.core.forum.SearchSource
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicInteractionState
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import me.ghui.v2er.v4.core.network.SiteWebViewBridge
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForumViewModelsTest {

    private val testDispatcher = StandardTestDispatcher()
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        tempFiles.forEach { file -> runCatching { file.delete() } }
        tempFiles.clear()
    }

    private fun disabledDiskCacheDir(): File =
        File.createTempFile("v4-forum-cache-", ".disabled").also { tempFiles += it }

    /**
     * 缓存协调器内部的磁盘快照读写会切换到真实 Dispatchers.IO；在虚拟时间测试中等待真实 IO
     * 完成后回到测试调度器，避免残留续体在 tearDown 之后执行。
     */
    private fun TestScope.settleRealIo(rounds: Int = 10) {
        repeat(rounds) {
            Thread.sleep(10)
            testScheduler.advanceUntilIdle()
        }
    }

    private fun TestScope.awaitCondition(
        timeoutMs: Long = 3_000L,
        condition: () -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
            testScheduler.advanceUntilIdle()
        }
        testScheduler.advanceUntilIdle()
    }

    private fun newCacheCoordinator(
        clock: (() -> Long)? = null,
        diskDir: File = disabledDiskCacheDir(),
    ): MultiSiteCacheCoordinator {
        val epochManager = MultiSiteCacheEpochManager()
        val timeSource = clock ?: System::currentTimeMillis
        return MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = MultiSiteFeedMemoryCache(epochManager, timeSource),
            topicCache = MultiSiteTopicMemoryCache(epochManager, timeSource),
            diskCache = MultiSiteDiskSnapshotCache(diskDir),
            deduplicator = MultiSiteInFlightDeduplicator(epochManager),
        )
    }

    @Test
    fun `feed switches sites and isolates tabs topics capabilities and accounts`() = runTest {
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(
                FeedTab(id = "all", title = "全部"),
                FeedTab(id = "tech", title = "技术"),
                FeedTab(id = "members", title = "关注", requiresAuth = true),
            ),
            feedPages = mutableMapOf(
                "all" to PagedResult(items = listOf(topicCard(SiteId.V2EX, "v2-1"))),
                "tech" to PagedResult(items = listOf(topicCard(SiteId.V2EX, "v2-tech-1"))),
            ),
        )
        val linuxDo = FakeForumSite(
            descriptor = linuxDoDescriptor(),
            tabs = listOf(
                FeedTab(id = "latest", title = "最新"),
                FeedTab(id = "new", title = "新帖", requiresAuth = true),
            ),
            feedPages = mutableMapOf(
                "latest" to PagedResult(
                    items = listOf(topicCard(SiteId.LINUX_DO, "ld-1", tags = listOf("dev"))),
                ),
            ),
        )
        val env = TestEnv(listOf(v2ex, linuxDo))
        val viewModel = ForumFeedViewModel(env.registry, env.session, env.prefs, env.bridge)
        advanceUntilIdle()

        val initial = viewModel.state.value
        assertEquals(SiteId.V2EX, initial.activeSiteId)
        assertEquals(listOf("all", "tech", "members"), initial.tabs.map { it.id })
        assertEquals("all", initial.selectedTabId)
        assertEquals(listOf("v2-1"), initial.topics.map { it.id })
        assertFalse(initial.activeSite?.capabilities?.supportsTags ?: true)
        assertTrue(initial.activeSite?.capabilities?.supportsAppendix ?: false)

        viewModel.selectTab("tech")
        advanceUntilIdle()
        assertEquals("tech", viewModel.state.value.selectedTabId)
        assertEquals(listOf("v2-tech-1"), viewModel.state.value.topics.map { it.id })

        viewModel.switchSite(SiteId.LINUX_DO)
        advanceUntilIdle()
        val linuxState = viewModel.state.value
        assertEquals(SiteId.LINUX_DO, linuxState.activeSiteId)
        assertEquals(listOf("latest", "new"), linuxState.tabs.map { it.id })
        assertEquals("latest", linuxState.selectedTabId)
        assertEquals(listOf("ld-1"), linuxState.topics.map { it.id })
        assertTrue(linuxState.activeSite?.capabilities?.supportsTags ?: false)
        assertFalse(linuxState.activeSite?.capabilities?.supportsAppendix ?: true)

        // requiresAuth tab is blocked while logged out and shows a friendly notice.
        viewModel.selectTab("new")
        advanceUntilIdle()
        assertEquals("latest", viewModel.state.value.selectedTabId)
        assertEquals("「新帖」需要登录后查看", viewModel.state.value.noticeMessage)
        viewModel.consumeNotice()

        // Account state is isolated per site.
        env.prefs.saveAccount(UserAccount(siteId = SiteId.LINUX_DO, userId = "42", username = "alice"))
        advanceUntilIdle()
        val options = viewModel.state.value.sites.associateBy { it.descriptor.id }
        assertNull(options[SiteId.V2EX]?.account)
        assertEquals("alice", options[SiteId.LINUX_DO]?.account?.username)
        assertEquals("alice", viewModel.state.value.account?.username)

        // Switching back preserves V2EX tab selection and list.
        viewModel.switchSite(SiteId.V2EX)
        advanceUntilIdle()
        val backToV2ex = viewModel.state.value
        assertEquals(SiteId.V2EX, backToV2ex.activeSiteId)
        assertEquals("tech", backToV2ex.selectedTabId)
        assertEquals(listOf("v2-tech-1"), backToV2ex.topics.map { it.id })
        assertNull(backToV2ex.account)
    }

    @Test
    fun `topic triggers challenge bridge and retries after verification succeeds`() = runTest {
        var attempts = 0
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.topicDetailHandler = { topicId, _ ->
            attempts++
            if (attempts == 1) {
                throw ForumError.ChallengeRequired(
                    siteId = SiteId.V2EX,
                    challengeUrl = "https://www.v2ex.com/challenge",
                    reason = "需要安全验证",
                )
            }
            sampleTopicPage(topicId = topicId)
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "siteId" to SiteId.V2EX.value,
                    "topicId" to "100",
                ),
            ),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        assertEquals(1, attempts)
        assertNull(viewModel.state.value.detail)
        assertTrue(viewModel.state.value.isLoading)
        val pending = env.bridge.pendingChallenge.value
        assertNotNull(pending)
        assertEquals(SiteId.V2EX, pending?.siteId)

        env.bridge.completeChallenge(pending!!.id, succeeded = true)
        advanceUntilIdle()

        assertEquals(2, attempts)
        assertNull(env.bridge.pendingChallenge.value)
        assertFalse(viewModel.state.value.isLoading)
        assertNull(viewModel.state.value.errorMessage)
        assertEquals("100", viewModel.state.value.detail?.id)
        assertEquals(listOf("p1"), viewModel.state.value.posts.map { it.id })
    }

    @Test
    fun `topic supports PageNumber pagination and bookmark like updates`() = runTest {
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.topicDetailHandler = { topicId, _ ->
            sampleTopicPage(topicId = topicId, nextCursor = PageCursor.PageNumber(2))
        }
        v2ex.morePostsHandler = { _, cursor ->
            if (cursor == PageCursor.PageNumber(2)) {
                PagedResult(items = listOf(samplePost("p2", floor = 2)), nextCursor = null)
            } else {
                PagedResult(items = emptyList())
            }
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "siteId" to SiteId.V2EX.value,
                    "topicId" to "100",
                ),
            ),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        assertEquals(listOf("p1"), viewModel.state.value.posts.map { it.id })
        assertEquals(PageCursor.PageNumber(2), viewModel.state.value.nextCursor)

        viewModel.loadMorePosts()
        advanceUntilIdle()
        assertEquals(listOf("p1", "p2"), viewModel.state.value.posts.map { it.id })
        assertEquals(listOf<PageCursor>(PageCursor.PageNumber(2)), v2ex.recordedMoreCursors)
        assertNull(viewModel.state.value.nextCursor)

        assertFalse(viewModel.state.value.isBookmarked)
        viewModel.toggleBookmark()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isBookmarked)
        assertEquals(listOf("100" to true), v2ex.setBookmarkedCalls)
        assertTrue(viewModel.state.value.detail?.interaction?.isBookmarked ?: false)

        viewModel.toggleBookmark()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.isBookmarked)
        assertEquals(listOf("100" to true, "100" to false), v2ex.setBookmarkedCalls)

        viewModel.toggleTopicLike()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.isTopicLiked)
        assertEquals(listOf("100"), v2ex.likeTopicCalls)
        assertEquals(1, viewModel.state.value.detail?.likeCount)

        viewModel.likePost("p1")
        advanceUntilIdle()
        assertEquals(listOf("100" to "p1"), v2ex.likePostCalls)
        val likedPost = viewModel.state.value.posts.first { it.id == "p1" }
        assertTrue(likedPost.isLiked)
        assertEquals(1, likedPost.likeCount)
    }

    @Test
    fun `topic supports PostIds pagination for discourse sites`() = runTest {
        val linuxDo = FakeForumSite(descriptor = linuxDoDescriptor(), tabs = emptyList())
        val nextIds = listOf("p2", "p3")
        linuxDo.topicDetailHandler = { topicId, _ ->
            sampleTopicPage(
                topicId = topicId,
                siteId = SiteId.LINUX_DO,
                nextCursor = PageCursor.PostIds(nextIds),
            )
        }
        linuxDo.morePostsHandler = { _, cursor ->
            if (cursor == PageCursor.PostIds(nextIds)) {
                PagedResult(
                    items = listOf(samplePost("p2", floor = 2), samplePost("p3", floor = 3)),
                    nextCursor = null,
                )
            } else {
                PagedResult(items = emptyList())
            }
        }
        val env = TestEnv(listOf(linuxDo))
        val viewModel = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "siteId" to SiteId.LINUX_DO.value,
                    "topicId" to "200",
                ),
            ),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        assertEquals(PageCursor.PostIds(nextIds), viewModel.state.value.nextCursor)
        viewModel.loadMorePosts()
        advanceUntilIdle()

        assertEquals(listOf("p1", "p2", "p3"), viewModel.state.value.posts.map { it.id })
        assertEquals(listOf<PageCursor>(PageCursor.PostIds(nextIds)), linuxDo.recordedMoreCursors)
        assertNull(viewModel.state.value.nextCursor)
    }

    @Test
    fun `webauth challenge completes when cf clearance synced back at initial url`() = runTest {
        val linuxDo = FakeForumSite(descriptor = linuxDoDescriptor(), tabs = emptyList())
        val env = TestEnv(listOf(linuxDo))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = SiteCookieStore(
            persistence = InMemorySiteCookiePersistence(),
            webViewBridge = object : SiteWebViewBridge {
                override fun getCookie(url: String): String? = webViewCookies[url]

                override fun setCookie(url: String, cookieHeader: String) = Unit

                override fun flush() = Unit
            },
        )
        cookieStore.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore),
            challengeBridge = env.bridge,
            ioDispatcher = testDispatcher,
        )
        val result = async {
            env.bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = env.bridge.pendingChallenge.value
        assertNotNull(pending)

        webViewCookies["https://linux.do/latest"] = "cf_clearance=passed; _t=session"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending!!.id,
        )
        advanceUntilIdle()

        assertTrue(result.await())
        assertNull(env.bridge.pendingChallenge.value)
    }

    @Test
    fun `webauth challenge ignores transient cf_chl params and cancels pending when cleared`() =
        runTest {
            val linuxDo = FakeForumSite(descriptor = linuxDoDescriptor(), tabs = emptyList())
            val env = TestEnv(listOf(linuxDo))
            val cookieStore = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = object : SiteWebViewBridge {
                    override fun getCookie(url: String): String? = null

                    override fun setCookie(url: String, cookieHeader: String) = Unit

                    override fun flush() = Unit
                },
            )
            cookieStore.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
            val viewModel = SiteWebAuthViewModel(
                cookieStore = cookieStore,
                userAgentProvider = SiteUserAgentProvider(),
                sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore),
                challengeBridge = env.bridge,
                ioDispatcher = testDispatcher,
            )
            val result = async {
                env.bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/", "cf")
            }
            runCurrent()
            val pending = env.bridge.pendingChallenge.value
            assertNotNull(pending)

            viewModel.onPageFinished(
                siteId = SiteId.LINUX_DO,
                currentUrl = "https://linux.do/?__cf_chl_tk=transient",
                initialUrl = "https://linux.do/",
                loginMode = false,
                challengeRequestId = pending!!.id,
            )
            runCurrent()
            assertFalse(result.isCompleted)
            assertNotNull(env.bridge.pendingChallenge.value)

            val onCleared = SiteWebAuthViewModel::class.java.getDeclaredMethod("onCleared")
            onCleared.isAccessible = true
            onCleared.invoke(viewModel)
            advanceUntilIdle()

            assertFalse(result.await())
            assertNull(env.bridge.pendingChallenge.value)
        }

    @Test
    fun `feed loadMore stale response is discarded after tab switch`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(
                FeedTab(id = "all", title = "全部"),
                FeedTab(id = "tech", title = "技术"),
            ),
        )
        v2ex.feedHandler = { tabId, cursor, _ ->
            when {
                cursor == PageCursor.Initial && tabId == "all" -> PagedResult(
                    items = listOf(topicCard(SiteId.V2EX, "all-1")),
                    nextCursor = PageCursor.PageNumber(2),
                )
                cursor == PageCursor.Initial && tabId == "tech" -> PagedResult(
                    items = listOf(topicCard(SiteId.V2EX, "tech-1")),
                )
                tabId == "all" && cursor == PageCursor.PageNumber(2) -> {
                    withContext(NonCancellable) { gate.await() }
                    PagedResult(items = listOf(topicCard(SiteId.V2EX, "stale-2")))
                }
                else -> PagedResult(items = emptyList())
            }
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumFeedViewModel(env.registry, env.session, env.prefs, env.bridge)
        advanceUntilIdle()
        assertEquals(listOf("all-1"), viewModel.state.value.topics.map { it.id })

        viewModel.loadMore()
        runCurrent()
        assertTrue(viewModel.state.value.isLoadingMore)

        viewModel.selectTab("tech")
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("tech", state.selectedTabId)
        assertEquals(listOf("tech-1"), state.topics.map { it.id })
        assertFalse(state.isLoadingMore)
    }

    @Test
    fun `feed loadMore stale response is discarded after refresh`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(FeedTab(id = "all", title = "全部")),
        )
        v2ex.feedHandler = { tabId, cursor, forceRefresh ->
            when {
                cursor == PageCursor.Initial && forceRefresh -> PagedResult(
                    items = listOf(topicCard(SiteId.V2EX, "refreshed-1")),
                )
                cursor == PageCursor.Initial -> PagedResult(
                    items = listOf(topicCard(SiteId.V2EX, "all-1")),
                    nextCursor = PageCursor.PageNumber(2),
                )
                tabId == "all" && cursor == PageCursor.PageNumber(2) -> {
                    withContext(NonCancellable) { gate.await() }
                    PagedResult(items = listOf(topicCard(SiteId.V2EX, "stale-2")))
                }
                else -> PagedResult(items = emptyList())
            }
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumFeedViewModel(env.registry, env.session, env.prefs, env.bridge)
        advanceUntilIdle()

        viewModel.loadMore()
        runCurrent()
        assertTrue(viewModel.state.value.isLoadingMore)

        viewModel.refresh()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("refreshed-1"), state.topics.map { it.id })
        assertFalse(state.isLoadingMore)
    }

    @Test
    fun `feed reloads auth required tab after login`() = runTest {
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(FeedTab(id = "members", title = "关注", requiresAuth = true)),
            feedPages = mutableMapOf(
                "members" to PagedResult(items = listOf(topicCard(SiteId.V2EX, "member-1"))),
            ),
        )
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumFeedViewModel(env.registry, env.session, env.prefs, env.bridge)
        advanceUntilIdle()

        assertEquals("members", viewModel.state.value.selectedTabId)
        assertTrue(viewModel.state.value.topics.isEmpty())
        assertNotNull(viewModel.state.value.noticeMessage)

        env.prefs.saveAccount(UserAccount(siteId = SiteId.V2EX, userId = "1", username = "alice"))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("member-1"), state.topics.map { it.id })
        assertNull(state.errorMessage)
    }

    @Test
    fun `topic loadMore failure sets flag and is reset by load`() = runTest {
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        var fail = true
        v2ex.topicDetailHandler = { topicId, _ ->
            sampleTopicPage(topicId = topicId, nextCursor = PageCursor.PageNumber(2))
        }
        v2ex.morePostsHandler = { _, _ ->
            if (fail) {
                throw ForumError.NetworkFailure(siteId = SiteId.V2EX, message = "boom")
            }
            PagedResult(items = listOf(samplePost("p2", floor = 2)))
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "siteId" to SiteId.V2EX.value,
                    "topicId" to "100",
                ),
            ),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        viewModel.loadMorePosts()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.loadMoreFailed)
        assertFalse(viewModel.state.value.isLoadingMore)
        assertNotNull(viewModel.state.value.noticeMessage)

        viewModel.load()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.loadMoreFailed)
        assertEquals(listOf("p1"), viewModel.state.value.posts.map { it.id })

        fail = false
        viewModel.loadMorePosts()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.loadMoreFailed)
        assertEquals(listOf("p1", "p2"), viewModel.state.value.posts.map { it.id })
    }

    @Test
    fun `topic submitReply appends on last page and warns on non-last page`() = runTest {
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.replyHandler = { samplePost("reply-1", floor = 2) }
        var nextCursor: PageCursor? = null
        v2ex.topicDetailHandler = { topicId, _ ->
            sampleTopicPage(topicId = topicId, nextCursor = nextCursor)
        }
        val env = TestEnv(listOf(v2ex))
        val lastPageViewModel = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "siteId" to SiteId.V2EX.value,
                    "topicId" to "100",
                ),
            ),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        lastPageViewModel.onReplyTextChange("hello")
        lastPageViewModel.submitReply()
        advanceUntilIdle()

        assertEquals("回复成功", lastPageViewModel.state.value.noticeMessage)
        assertEquals("", lastPageViewModel.state.value.replyText)
        assertFalse(lastPageViewModel.state.value.isSubmittingReply)
        assertEquals(listOf("p1", "reply-1"), lastPageViewModel.state.value.posts.map { it.id })

        nextCursor = PageCursor.PageNumber(2)
        val nonLastPageViewModel = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(
                mapOf(
                    "siteId" to SiteId.V2EX.value,
                    "topicId" to "100",
                ),
            ),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()
        assertEquals(PageCursor.PageNumber(2), nonLastPageViewModel.state.value.nextCursor)

        nonLastPageViewModel.onReplyTextChange("hello again")
        nonLastPageViewModel.submitReply()
        advanceUntilIdle()

        assertEquals("回复成功，已发布到末尾", nonLastPageViewModel.state.value.noticeMessage)
        assertEquals(listOf("p1"), nonLastPageViewModel.state.value.posts.map { it.id })
    }

    @Test
    fun `search discards stale in-flight search results and supportsSearch capability`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.searchSource = object : SearchSource {
            override suspend fun search(
                query: SearchQuery,
                cursor: PageCursor,
            ): PagedResult<TopicCard> {
                if (query.keyword == "old") {
                    withContext(NonCancellable) { gate.await() }
                    return PagedResult(items = listOf(topicCard(SiteId.V2EX, "old-1")))
                }
                return PagedResult(items = listOf(topicCard(SiteId.V2EX, "new-1")))
            }
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("siteId" to SiteId.V2EX.value)),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()
        assertTrue(viewModel.state.value.supportsSearch)

        viewModel.onQueryChange("old")
        viewModel.search()
        runCurrent()
        assertTrue(viewModel.state.value.isSearching)

        viewModel.onQueryChange("new")
        viewModel.search()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.isSearching)
        assertEquals("new", state.submittedQuery)
        assertEquals(listOf("new-1"), state.results.map { it.id })
    }

    @Test
    fun `search loadMore does not append stale page after new query`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.searchSource = object : SearchSource {
            override suspend fun search(
                query: SearchQuery,
                cursor: PageCursor,
            ): PagedResult<TopicCard> {
                return when {
                    query.keyword == "old" && cursor == PageCursor.Initial -> PagedResult(
                        items = listOf(topicCard(SiteId.V2EX, "old-1")),
                        nextCursor = PageCursor.PageNumber(2),
                    )
                    query.keyword == "old" && cursor == PageCursor.PageNumber(2) -> {
                        withContext(NonCancellable) { gate.await() }
                        PagedResult(items = listOf(topicCard(SiteId.V2EX, "old-stale-2")))
                    }
                    else -> PagedResult(items = listOf(topicCard(SiteId.V2EX, "new-1")))
                }
            }
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("siteId" to SiteId.V2EX.value)),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        viewModel.onQueryChange("old")
        viewModel.search()
        advanceUntilIdle()
        assertEquals(PageCursor.PageNumber(2), viewModel.state.value.nextCursor)

        viewModel.loadMore()
        runCurrent()
        assertTrue(viewModel.state.value.isLoadingMore)

        viewModel.onQueryChange("new")
        viewModel.search()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("new", state.submittedQuery)
        assertEquals(listOf("new-1"), state.results.map { it.id })
        assertFalse(state.isLoadingMore)
    }

    @Test
    fun `notification flags auth required and reloads after login`() = runTest {
        var requireAuth = true
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.notificationSource = object : NotificationSource {
            override suspend fun getNotifications(cursor: PageCursor): PagedResult<NotificationItem> {
                if (requireAuth) {
                    throw ForumError.AuthRequired(siteId = SiteId.V2EX)
                }
                return PagedResult(items = listOf(NotificationItem(id = "n1", title = "Hello")))
            }

            override suspend fun getUnreadCount(): Int = 2
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumNotificationViewModel(
            savedStateHandle = SavedStateHandle(mapOf("siteId" to SiteId.V2EX.value)),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        assertTrue(viewModel.state.value.requiresLogin)
        assertNotNull(viewModel.state.value.errorMessage)

        requireAuth = false
        env.prefs.saveAccount(UserAccount(siteId = SiteId.V2EX, userId = "1", username = "alice"))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.requiresLogin)
        assertNull(state.errorMessage)
        assertEquals(listOf("n1"), state.items.map { it.id })
        assertEquals(2, state.unreadCount)
    }

    @Test
    fun `notification loadMore stale response is discarded after refresh`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var initialCalls = 0
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.notificationSource = object : NotificationSource {
            override suspend fun getNotifications(cursor: PageCursor): PagedResult<NotificationItem> {
                if (cursor == PageCursor.Initial) {
                    initialCalls++
                    return if (initialCalls == 1) {
                        PagedResult(
                            items = listOf(NotificationItem(id = "n1", title = "First")),
                            nextCursor = PageCursor.PageNumber(2),
                        )
                    } else {
                        PagedResult(items = listOf(NotificationItem(id = "fresh-1", title = "Fresh")))
                    }
                }
                withContext(NonCancellable) { gate.await() }
                return PagedResult(items = listOf(NotificationItem(id = "stale-2", title = "Stale")))
            }

            override suspend fun getUnreadCount(): Int = 0
        }
        val env = TestEnv(listOf(v2ex))
        val viewModel = ForumNotificationViewModel(
            savedStateHandle = SavedStateHandle(mapOf("siteId" to SiteId.V2EX.value)),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        viewModel.loadMore()
        runCurrent()
        assertTrue(viewModel.state.value.isLoadingMore)

        viewModel.refresh()
        runCurrent()
        gate.complete(Unit)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf("fresh-1"), state.items.map { it.id })
        assertFalse(state.isLoadingMore)
    }

    @Test
    fun `feed applies topic reply events to in-memory topic list`() = runTest {
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(FeedTab(id = "all", title = "全部")),
        )
        v2ex.feedHandler = { _, _, _ ->
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "100")))
        }
        val env = TestEnv(listOf(v2ex))
        val cache = newCacheCoordinator()
        val viewModel = ForumFeedViewModel(
            env.registry,
            env.session,
            env.prefs,
            env.bridge,
            cache,
            env.sessionGeneration,
        )
        awaitCondition { viewModel.state.value.topics.isNotEmpty() }
        assertEquals(3, viewModel.state.value.topics.single().replyCount)

        cache.onTopicReplied(SiteId.V2EX, "100", replyDelta = 1)
        awaitCondition { viewModel.state.value.topics.single().replyCount == 4 }
        assertEquals(4, viewModel.state.value.topics.single().replyCount)
        settleRealIo()
    }

    @Test
    fun `feed fresh cache hit serves topics without feed network request`() = runTest {
        val feedCalls = mutableListOf<String>()
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(
                FeedTab(id = "all", title = "全部"),
                FeedTab(id = "tech", title = "技术"),
            ),
        )
        v2ex.feedHandler = { tabId, _, _ ->
            feedCalls += tabId
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "$tabId-net")))
        }
        val env = TestEnv(listOf(v2ex))
        val cache = newCacheCoordinator()
        cache.feedCache.put(
            SiteId.V2EX,
            "all",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "all-cached"))),
        )
        val viewModel = ForumFeedViewModel(
            env.registry,
            env.session,
            env.prefs,
            env.bridge,
            cache,
            env.sessionGeneration,
        )
        advanceUntilIdle()
        assertTrue(feedCalls.isEmpty())
        assertEquals(listOf("all-cached"), viewModel.state.value.topics.map { it.id })

        cache.feedCache.put(
            SiteId.V2EX,
            "tech",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "tech-cached"))),
        )

        viewModel.selectTab("tech")
        advanceUntilIdle()

        assertTrue(feedCalls.isEmpty())
        assertEquals("tech", viewModel.state.value.selectedTabId)
        assertEquals(listOf("tech-cached"), viewModel.state.value.topics.map { it.id })
        assertFalse(viewModel.state.value.isLoading)
    }

    @Test
    fun `feed stale cache renders snapshot while refreshing in background`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var now = 1_000_000L
        var feedCalls = 0
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(
                FeedTab(id = "all", title = "全部"),
                FeedTab(id = "tech", title = "技术"),
            ),
        )
        v2ex.feedHandler = { tabId, _, _ ->
            feedCalls++
            if (tabId == "tech") {
                withContext(NonCancellable) { gate.await() }
                PagedResult(items = listOf(topicCard(SiteId.V2EX, "tech-net")))
            } else {
                PagedResult(items = listOf(topicCard(SiteId.V2EX, "all-net")))
            }
        }
        val env = TestEnv(listOf(v2ex))
        val cache = newCacheCoordinator(clock = { now })
        cache.feedCache.put(
            SiteId.V2EX,
            "all",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "all-net"))),
        )
        val viewModel = ForumFeedViewModel(
            env.registry,
            env.session,
            env.prefs,
            env.bridge,
            cache,
            env.sessionGeneration,
        )
        advanceUntilIdle()
        assertEquals(listOf("all-net"), viewModel.state.value.topics.map { it.id })
        assertEquals(0, feedCalls)

        cache.feedCache.put(
            SiteId.V2EX,
            "tech",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "tech-cached"))),
        )
        now += MultiSiteFeedMemoryCache.FEED_TTL_MS + 1L

        viewModel.selectTab("tech")
        runCurrent()

        assertEquals("tech", viewModel.state.value.selectedTabId)
        assertEquals(
            listOf("tech-cached"),
            viewModel.state.value.topics.map { it.id },
        )
        assertFalse(viewModel.state.value.isLoading)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, feedCalls)
        assertEquals(listOf("tech-net"), viewModel.state.value.topics.map { it.id })
        settleRealIo()
    }

    @Test
    fun `topic fresh cache hit avoids network and actions invalidate caches`() = runTest {
        var detailCalls = 0
        val v2ex = FakeForumSite(descriptor = v2exDescriptor(), tabs = emptyList())
        v2ex.topicDetailHandler = { topicId, _ ->
            detailCalls++
            sampleTopicPage(topicId = topicId)
        }
        val env = TestEnv(listOf(v2ex))
        val cache = newCacheCoordinator()
        cache.topicCache.put(SiteId.V2EX, "100", sampleTopicPage(topicId = "100"))
        cache.feedCache.put(
            SiteId.V2EX,
            "all",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "100"))),
        )
        val viewModel = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(
                mapOf("siteId" to SiteId.V2EX.value, "topicId" to "100"),
            ),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
            cacheCoordinator = cache,
            sessionGeneration = env.sessionGeneration,
        )
        advanceUntilIdle()

        assertEquals(0, detailCalls)
        assertEquals("100", viewModel.state.value.detail?.id)
        assertFalse(viewModel.state.value.isLoading)

        viewModel.onReplyTextChange("hello")
        viewModel.submitReply()
        awaitCondition {
            cache.topicCache.getStale(SiteId.V2EX, "100") == null &&
                cache.feedCache.getFresh(SiteId.V2EX, "all", "initial")
                    ?.items?.firstOrNull { it.id == "100" }?.replyCount == 4
        }
        assertNull(cache.topicCache.getStale(SiteId.V2EX, "100"))
        assertEquals(
            4,
            cache.feedCache.getFresh(SiteId.V2EX, "all", "initial")
                ?.items?.first { it.id == "100" }?.replyCount,
        )
        settleRealIo()

        cache.topicCache.put(SiteId.V2EX, "100", sampleTopicPage(topicId = "100"))
        viewModel.toggleBookmark()
        advanceUntilIdle()
        assertNull(cache.topicCache.getStale(SiteId.V2EX, "100"))
        settleRealIo()

        cache.topicCache.put(SiteId.V2EX, "100", sampleTopicPage(topicId = "100"))
        viewModel.toggleTopicLike()
        advanceUntilIdle()
        assertNull(cache.topicCache.getStale(SiteId.V2EX, "100"))
        settleRealIo()

        cache.topicCache.put(SiteId.V2EX, "100", sampleTopicPage(topicId = "100"))
        viewModel.likePost("p1")
        advanceUntilIdle()
        assertNull(cache.topicCache.getStale(SiteId.V2EX, "100"))
        settleRealIo()
    }

    @Test
    fun `logout clears ordinary tab topics and unread count then reloads anonymously`() = runTest {
        val reloadGate = CompletableDeferred<Unit>()
        var feedCalls = 0
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(FeedTab(id = "all", title = "全部")),
        )
        v2ex.feedHandler = { _, _, _ ->
            feedCalls++
            withContext(NonCancellable) { reloadGate.await() }
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "anon-1")))
        }
        val cache = newCacheCoordinator()
        val env = TestEnv(listOf(v2ex), cacheCoordinator = cache)
        env.prefs.saveAccount(UserAccount(siteId = SiteId.V2EX, userId = "1", username = "alice"))
        cache.feedCache.put(
            SiteId.V2EX,
            "all",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "member-1"))),
        )
        val viewModel = ForumFeedViewModel(
            env.registry,
            env.session,
            env.prefs,
            env.bridge,
            cache,
            env.sessionGeneration,
        )
        advanceUntilIdle()
        assertEquals(listOf("member-1"), viewModel.state.value.topics.map { it.id })
        assertEquals(0, feedCalls)
        viewModel.updateUnreadCount(SiteId.V2EX, 3)
        assertEquals(3, viewModel.state.value.unreadNotificationCount)

        viewModel.logoutActiveSite()
        awaitCondition {
            val current = viewModel.state.value
            current.topics.isEmpty() &&
                current.unreadNotificationCount == 0 &&
                current.account == null &&
                cache.feedCache.getStale(SiteId.V2EX, "all", "initial") == null
        }

        val afterLogout = viewModel.state.value
        assertTrue(afterLogout.topics.isEmpty())
        assertEquals(0, afterLogout.unreadNotificationCount)
        assertNull(afterLogout.account)
        assertNull(cache.feedCache.getStale(SiteId.V2EX, "all", "initial"))

        reloadGate.complete(Unit)
        awaitCondition {
            viewModel.state.value.topics.map { it.id } == listOf("anon-1")
        }
        assertEquals(listOf("anon-1"), viewModel.state.value.topics.map { it.id })
        assertEquals(1, feedCalls)
        settleRealIo()
    }

    @Test
    fun `external account clearing resets personal feed state and reloads public tab`() = runTest {
        val reloadGate = CompletableDeferred<Unit>()
        var feedCalls = 0
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(FeedTab(id = "all", title = "全部")),
        )
        v2ex.feedHandler = { _, _, _ ->
            feedCalls++
            withContext(NonCancellable) { reloadGate.await() }
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "anon-1")))
        }
        val cache = newCacheCoordinator()
        val env = TestEnv(listOf(v2ex), cacheCoordinator = cache)
        env.prefs.saveAccount(UserAccount(siteId = SiteId.V2EX, userId = "1", username = "alice"))
        cache.feedCache.put(
            SiteId.V2EX,
            "all",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "member-1"))),
        )
        val viewModel = ForumFeedViewModel(
            env.registry,
            env.session,
            env.prefs,
            env.bridge,
            cache,
            env.sessionGeneration,
        )
        advanceUntilIdle()
        assertEquals(listOf("member-1"), viewModel.state.value.topics.map { it.id })
        viewModel.updateUnreadCount(SiteId.V2EX, 2)

        // Simulates logout / expiry triggered outside ForumFeedViewModel (e.g., settings screen).
        env.prefs.clearAccount(SiteId.V2EX)
        awaitCondition {
            val current = viewModel.state.value
            current.topics.isEmpty() &&
                current.unreadNotificationCount == 0 &&
                current.account == null
        }
        assertTrue(viewModel.state.value.topics.isEmpty())
        assertEquals(0, viewModel.state.value.unreadNotificationCount)
        assertNull(viewModel.state.value.account)

        reloadGate.complete(Unit)
        awaitCondition {
            viewModel.state.value.topics.map { it.id } == listOf("anon-1")
        }
        assertEquals(listOf("anon-1"), viewModel.state.value.topics.map { it.id })
        assertEquals(1, feedCalls)
        settleRealIo()
    }

    @Test
    fun `account switch clears old personal feed and reloads for new account`() = runTest {
        val v2ex = FakeForumSite(
            descriptor = v2exDescriptor(),
            tabs = listOf(FeedTab(id = "all", title = "全部")),
        )
        v2ex.feedHandler = { _, _, _ ->
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "bob-1")))
        }
        val cache = newCacheCoordinator()
        val env = TestEnv(listOf(v2ex), cacheCoordinator = cache)
        env.prefs.saveAccount(UserAccount(siteId = SiteId.V2EX, userId = "1", username = "alice"))
        cache.feedCache.put(
            SiteId.V2EX,
            "all",
            "initial",
            PagedResult(items = listOf(topicCard(SiteId.V2EX, "alice-1"))),
        )
        val viewModel = ForumFeedViewModel(
            env.registry,
            env.session,
            env.prefs,
            env.bridge,
            cache,
            env.sessionGeneration,
        )
        advanceUntilIdle()
        assertEquals(listOf("alice-1"), viewModel.state.value.topics.map { it.id })

        env.prefs.saveAccount(UserAccount(siteId = SiteId.V2EX, userId = "2", username = "bob"))
        awaitCondition {
            viewModel.state.value.topics.map { it.id } == listOf("bob-1")
        }
        assertEquals(listOf("bob-1"), viewModel.state.value.topics.map { it.id })
        assertEquals("bob", viewModel.state.value.account?.username)
        assertTrue(cache.epochManager.currentEpoch(SiteId.V2EX) > 0L)
        settleRealIo()
    }

    @Test
    fun `rate limited user message includes remaining seconds`() {
        assertEquals(
            "操作过于频繁，请 42 秒后重试",
            ForumError.RateLimited(SiteId.V2EX, retryAfterSeconds = 42L).toUserMessage(),
        )
        assertEquals(
            "操作过于频繁，请稍后重试",
            ForumError.RateLimited(SiteId.V2EX).toUserMessage(),
        )
    }

    // ---------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------

    private class TestEnv(
        sites: List<ForumSite>,
        cacheCoordinator: MultiSiteCacheCoordinator? = null,
    ) {
        val dataStore = InMemoryPreferencesDataStore()
        val prefs = MultiSitePreferencesStore(dataStore)
        val cookieStore = SiteCookieStore(InMemorySiteCookiePersistence())
        val registry: SiteRegistry = InMemorySiteRegistry(sites)
        val sessionGeneration = SiteSessionGeneration()
        val session = SiteSessionCoordinator(
            siteRegistry = registry,
            preferencesStore = prefs,
            cookieStore = cookieStore,
            sessionGeneration = sessionGeneration,
            cacheCoordinator = cacheCoordinator,
        )
        val bridge = ChallengeBridge(sessionGeneration)
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> get() = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    private class FakeForumSite(
        override val descriptor: SiteDescriptor,
        private val tabs: List<FeedTab>,
        private val feedPages: MutableMap<String, PagedResult<TopicCard>> = mutableMapOf(),
    ) : ForumSite {

        var topicDetailHandler: suspend (String, Int?) -> TopicDetailPage = { _, _ ->
            error("topicDetailHandler not configured")
        }
        var morePostsHandler: suspend (String, PageCursor) -> PagedResult<PostItem> = { _, _ ->
            PagedResult(items = emptyList())
        }
        var replyHandler: suspend (ReplyDraft) -> PostItem = { draft ->
            samplePost("reply-1", floor = 99)
        }

        val recordedMoreCursors = mutableListOf<PageCursor>()
        val setBookmarkedCalls = mutableListOf<Pair<String, Boolean>>()
        val likeTopicCalls = mutableListOf<String>()
        val likePostCalls = mutableListOf<Pair<String, String>>()

        var feedHandler: (suspend (String, PageCursor, Boolean) -> PagedResult<TopicCard>)? = null
        var searchSource: SearchSource? = null
        var notificationSource: NotificationSource? = null
        var memberSource: MemberSource? = null

        override val search: SearchSource? get() = searchSource
        override val notifications: NotificationSource? get() = notificationSource
        override val members: MemberSource? get() = memberSource

        override val feed: FeedSource = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = tabs

            override suspend fun getFeed(
                tabId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> {
                feedHandler?.let { handler -> return handler(tabId, cursor, forceRefresh) }
                val key = when (cursor) {
                    PageCursor.Initial -> tabId
                    is PageCursor.PageNumber -> "$tabId:${cursor.page}"
                    is PageCursor.Token -> "$tabId:${cursor.value}"
                    is PageCursor.PostIds -> "$tabId:${cursor.ids.joinToString(",")}"
                }
                return feedPages[key] ?: PagedResult(items = emptyList())
            }
        }

        override val topic: TopicSource = object : TopicSource {
            override suspend fun getTopicDetail(
                topicId: String,
                initialFloor: Int?,
            ): TopicDetailPage = topicDetailHandler(topicId, initialFloor)

            override suspend fun getMorePosts(
                topicId: String,
                cursor: PageCursor,
            ): PagedResult<PostItem> {
                recordedMoreCursors += cursor
                return morePostsHandler(topicId, cursor)
            }

            override suspend fun reply(draft: ReplyDraft): PostItem = replyHandler(draft)

            override suspend fun setBookmarked(
                topicId: String,
                bookmarked: Boolean,
            ): ActionFeedback {
                setBookmarkedCalls += topicId to bookmarked
                return ActionFeedback(success = true)
            }

            override suspend fun likeTopic(topicId: String): ActionFeedback {
                likeTopicCalls += topicId
                return ActionFeedback(success = true)
            }

            override suspend fun likePost(
                topicId: String,
                postId: String,
            ): ActionFeedback {
                likePostCalls += topicId to postId
                return ActionFeedback(success = true)
            }
        }

        override val boards: BoardSource = object : BoardSource {
            override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> = emptyList()

            override suspend fun getBoardTopics(
                boardId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val auth: AuthSource = object : AuthSource {
            override val loginWebUrl: String = "${descriptor.baseUrl}/signin"

            override suspend fun fetchCurrentAccount(): UserAccount? = null

            override suspend fun logout() = Unit
        }
    }

    private companion object {
        fun v2exDescriptor(): SiteDescriptor = SiteDescriptor(
            id = SiteId.V2EX,
            displayName = "V2EX",
            baseUrl = "https://www.v2ex.com",
            engineType = "v2ex-html",
            capabilities = SiteCapabilities(
                supportsTags = false,
                supportsAppendix = true,
                supportsReactions = false,
                supportsQuoteReply = true,
            ),
        )

        fun linuxDoDescriptor(): SiteDescriptor = SiteDescriptor(
            id = SiteId.LINUX_DO,
            displayName = "LINUX DO",
            baseUrl = "https://linux.do",
            engineType = "discourse",
            capabilities = SiteCapabilities(
                supportsTags = true,
                supportsAppendix = false,
                supportsReactions = true,
                supportsQuoteReply = false,
            ),
        )

        fun topicCard(
            siteId: SiteId,
            id: String,
            tags: List<String> = emptyList(),
        ): TopicCard = TopicCard(
            siteId = siteId,
            id = id,
            title = "Topic $id",
            author = AuthorSummary(id = "u1", username = "alice", displayName = "Alice"),
            board = BoardRef(id = "go", name = "Go"),
            tags = tags,
            replyCount = 3,
            lastActivityLabel = "1h",
        )

        fun sampleDetail(
            topicId: String,
            siteId: SiteId,
            isBookmarked: Boolean = false,
            isLiked: Boolean = false,
            likeCount: Int = 0,
        ): TopicDetail = TopicDetail(
            siteId = siteId,
            id = topicId,
            title = "Topic $topicId",
            author = AuthorSummary(id = "u1", username = "alice", displayName = "Alice"),
            board = BoardRef(id = "go", name = "Go"),
            createdLabel = "刚刚",
            replyCount = 1,
            likeCount = likeCount,
            blocks = listOf(
                ContentBlock.Paragraph(listOf(InlineSpan.Text("hello $topicId"))),
            ),
            interaction = TopicInteractionState(
                isBookmarked = isBookmarked,
                isLiked = isLiked,
            ),
        )

        fun sampleTopicPage(
            topicId: String,
            siteId: SiteId = SiteId.V2EX,
            nextCursor: PageCursor? = null,
        ): TopicDetailPage = TopicDetailPage(
            detail = sampleDetail(topicId = topicId, siteId = siteId),
            posts = PagedResult(
                items = listOf(samplePost("p1", floor = 1)),
                nextCursor = nextCursor,
            ),
            totalFloors = 2,
        )

        fun samplePost(
            id: String,
            floor: Int,
            isLiked: Boolean = false,
            likeCount: Int = 0,
        ): PostItem = PostItem(
            id = id,
            floor = floor,
            author = AuthorSummary(id = "u2", username = "bob", displayName = "Bob"),
            createdLabel = "刚刚",
            blocks = listOf(
                ContentBlock.Paragraph(listOf(InlineSpan.Text("post $id"))),
            ),
            likeCount = likeCount,
            isLiked = isLiked,
        )
    }
}
