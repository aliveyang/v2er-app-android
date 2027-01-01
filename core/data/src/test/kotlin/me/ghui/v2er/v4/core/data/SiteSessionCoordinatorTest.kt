package me.ghui.v2er.v4.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v3.core.data.preferences.InMemoryPreferencesDataStore
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheEpochManager
import me.ghui.v2er.v4.core.data.cache.MultiSiteDiskSnapshotCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteFeedMemoryCache
import me.ghui.v2er.v4.core.data.cache.MultiSiteInFlightDeduplicator
import me.ghui.v2er.v4.core.data.cache.MultiSiteTopicMemoryCache
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.AuthSource
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.FeedSource
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import me.ghui.v2er.v4.core.network.SiteWebViewBridge
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SiteSessionCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class NoOpWebViewBridge : SiteWebViewBridge {
        override fun getCookie(url: String): String? = null

        override fun setCookie(url: String, cookieHeader: String) = Unit

        override fun flush() = Unit
    }

    private class CacheStack(tempDir: java.io.File, var now: Long = 1_700_000_000_000L) {
        val disk = MultiSiteDiskSnapshotCache(tempDir) { now }
        val epoch = MultiSiteCacheEpochManager()
        val feed = MultiSiteFeedMemoryCache(epoch) { now }
        val topic = MultiSiteTopicMemoryCache(epoch) { now }
        val coordinator = MultiSiteCacheCoordinator(
            epochManager = epoch,
            feedCache = feed,
            topicCache = topic,
            diskCache = disk,
            deduplicator = MultiSiteInFlightDeduplicator(epoch),
        )
    }

    private fun card(siteId: SiteId, id: String, replies: Int = 0) = TopicCard(
        siteId = siteId,
        id = id,
        title = "Topic $id",
        author = AuthorSummary(id = "u1", username = "alice"),
        replyCount = replies,
    )

    private fun topicPage(siteId: SiteId, topicId: String) = TopicDetailPage(
        detail = TopicDetail(
            siteId = siteId,
            id = topicId,
            title = "Topic $topicId",
            author = AuthorSummary(id = "u1", username = "alice"),
        ),
        posts = PagedResult(items = emptyList()),
    )

    private fun cookie(name: String, value: String, host: String): Cookie =
        Cookie.Builder()
            .name(name)
            .value(value)
            .hostOnlyDomain(host)
            .path("/")
            .secure()
            .httpOnly()
            .build()

    @Test
    fun logout_clearsOnlyTargetSite_advancesSessionGen_andInvalidatesCaches() = runTest {
        val cacheStack = CacheStack(tempFolder.root)
        val sessionGeneration = SiteSessionGeneration()
        val cookieStore = SiteCookieStore(
            persistence = InMemorySiteCookiePersistence(),
            webViewBridge = NoOpWebViewBridge(),
            sessionGeneration = sessionGeneration,
        )
        cookieStore.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        cookieStore.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        val v2exUrl = "https://www.v2ex.com/".toHttpUrl()
        val linuxUrl = "https://linux.do/".toHttpUrl()
        cookieStore.cookieJarFor(SiteId.V2EX).saveFromResponse(v2exUrl, listOf(cookie("A2", "v2ex", "www.v2ex.com")))
        cookieStore.cookieJarFor(SiteId.LINUX_DO).saveFromResponse(linuxUrl, listOf(cookie("_t", "linuxdo", "linux.do")))

        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        prefs.saveAccount(UserAccount(SiteId.V2EX, "v1", "alice"))
        prefs.saveAccount(UserAccount(SiteId.LINUX_DO, "l1", "bob"))

        val v2exSite = FakeSite(SiteId.V2EX, "https://www.v2ex.com")
        v2exSite.logoutHandler = { cookieStore.clearSite(SiteId.V2EX) }
        val linuxSite = FakeSite(SiteId.LINUX_DO, "https://linux.do")
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(v2exSite, linuxSite)),
            preferencesStore = prefs,
            cookieStore = cookieStore,
            sessionGeneration = sessionGeneration,
            cacheCoordinator = cacheStack.coordinator,
        )

        val groups = listOf(BoardGroup("分类", listOf(BoardRef("b1", "节点"))))
        cacheStack.feed.put(SiteId.V2EX, "all", "1", PagedResult(listOf(card(SiteId.V2EX, "t1"))))
        cacheStack.feed.put(SiteId.LINUX_DO, "latest", "1", PagedResult(listOf(card(SiteId.LINUX_DO, "l1"))))
        cacheStack.topic.put(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        cacheStack.topic.put(SiteId.LINUX_DO, "l1", topicPage(SiteId.LINUX_DO, "l1"))
        cacheStack.disk.putFeed(SiteId.V2EX, "all", "1", PagedResult(listOf(card(SiteId.V2EX, "t1"))))
        cacheStack.disk.putBoardGroups(SiteId.V2EX, groups)
        cacheStack.disk.putTopic(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        cacheStack.disk.putFeed(SiteId.LINUX_DO, "latest", "1", PagedResult(listOf(card(SiteId.LINUX_DO, "l1"))))
        cacheStack.disk.putBoardGroups(SiteId.LINUX_DO, groups)
        cacheStack.disk.putTopic(SiteId.LINUX_DO, "l1", topicPage(SiteId.LINUX_DO, "l1"))

        coordinator.logout(SiteId.V2EX)

        assertEquals(1L, sessionGeneration.currentSessionGen(SiteId.V2EX))
        assertEquals(0L, sessionGeneration.currentSessionGen(SiteId.LINUX_DO))
        assertEquals(1, v2exSite.logoutCalls)
        assertEquals(0, linuxSite.logoutCalls)

        assertNull(prefs.observeAccount(SiteId.V2EX).first())
        assertNotNull(prefs.observeAccount(SiteId.LINUX_DO).first())
        assertNull(cookieStore.getCookieHeader(SiteId.V2EX, v2exUrl.toString()))
        assertNotNull(cookieStore.getCookieHeader(SiteId.LINUX_DO, linuxUrl.toString()))

        assertNull(cacheStack.feed.getStale(SiteId.V2EX, "all", "1"))
        assertNull(cacheStack.topic.getStale(SiteId.V2EX, "t1"))
        assertNull(cacheStack.disk.getFeed(SiteId.V2EX, "all", "1"))
        assertNull(cacheStack.disk.getTopic(SiteId.V2EX, "t1"))
        assertEquals(groups, cacheStack.disk.getBoardGroups(SiteId.V2EX))

        assertNotNull(cacheStack.feed.getStale(SiteId.LINUX_DO, "latest", "1"))
        assertNotNull(cacheStack.topic.getStale(SiteId.LINUX_DO, "l1"))
        assertNotNull(cacheStack.disk.getFeed(SiteId.LINUX_DO, "latest", "1"))
        assertNotNull(cacheStack.disk.getTopic(SiteId.LINUX_DO, "l1"))
        assertEquals(groups, cacheStack.disk.getBoardGroups(SiteId.LINUX_DO))
    }

    @Test
    fun logout_forUnregisteredSite_fallsBackToClearingCookies() = runTest {
        val cookieStore = SiteCookieStore(
            persistence = InMemorySiteCookiePersistence(),
            webViewBridge = NoOpWebViewBridge(),
        )
        cookieStore.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val v2exUrl = "https://www.v2ex.com/".toHttpUrl()
        cookieStore.cookieJarFor(SiteId.V2EX).saveFromResponse(
            v2exUrl,
            listOf(cookie("A2", "v2ex", "www.v2ex.com")),
        )
        assertNotNull(cookieStore.getCookieHeader(SiteId.V2EX, v2exUrl.toString()))
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        prefs.saveAccount(UserAccount(SiteId.V2EX, "v1", "alice"))
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(emptyList()),
            preferencesStore = prefs,
            cookieStore = cookieStore,
        )

        coordinator.logout(SiteId.V2EX)

        assertNull(cookieStore.getCookieHeader(SiteId.V2EX, v2exUrl.toString()))
        assertNull(prefs.observeAccount(SiteId.V2EX).first())
    }

    @Test
    fun logout_propagatesCancellationFromSiteAuth() = runTest {
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        prefs.saveAccount(UserAccount(SiteId.V2EX, "v1", "alice"))
        val site = FakeSite(SiteId.V2EX, "https://www.v2ex.com")
        site.logoutHandler = { throw CancellationException("cancelled") }
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = prefs,
            cookieStore = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = NoOpWebViewBridge(),
            ),
        )

        val thrown = runCatching { coordinator.logout(SiteId.V2EX) }.exceptionOrNull()

        assertTrue(thrown is CancellationException)
        assertEquals(1, site.logoutCalls)
        // 本地账号与缓存已在第一阶段立刻清理，避免远端登出取消导致本地残留已登录态。
        assertNull(prefs.observeAccount(SiteId.V2EX).first())
    }

    @Test
    fun logout_cancelsPendingChallengeForTargetSite() = runTest {
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val challengeBridge = me.ghui.v2er.v4.core.network.ChallengeBridge()
        val site = FakeSite(SiteId.V2EX, "https://www.v2ex.com")
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = prefs,
            cookieStore = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = NoOpWebViewBridge(),
            ),
            challengeBridge = challengeBridge,
        )

        val challengeJob = async {
            challengeBridge.requestChallenge(SiteId.V2EX, "https://www.v2ex.com/t/1", "CF")
        }
        testScheduler.runCurrent()
        assertNotNull(challengeBridge.pendingChallenge.value)

        coordinator.logout(SiteId.V2EX)

        assertEquals(false, challengeJob.await())
        assertNull(challengeBridge.pendingChallenge.value)
    }

    @Test
    fun logout_cancelsInFlightRequestsForTargetSite() = runTest {
        val server = MockWebServer()
        val dispatchStarted = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                dispatchStarted.countDown()
                release.await(10, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(200).setBody("slow")
            }
        }
        server.start()
        try {
            val sessionGeneration = SiteSessionGeneration()
            val cookieStore = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = NoOpWebViewBridge(),
                sessionGeneration = sessionGeneration,
            )
            val httpClientFactory = SiteHttpClientFactory(
                cookieStore = cookieStore,
                userAgentProvider = SiteUserAgentProvider(),
            )
            val client = httpClientFactory.clientFor(SiteId.V2EX, server.url("/").toString())
            val site = FakeSite(SiteId.V2EX, server.url("/").toString())
            val coordinator = SiteSessionCoordinator(
                siteRegistry = InMemorySiteRegistry(listOf(site)),
                preferencesStore = MultiSitePreferencesStore(InMemoryPreferencesDataStore()),
                cookieStore = cookieStore,
                sessionGeneration = sessionGeneration,
                httpClientFactory = httpClientFactory,
            )

            val failed = CountDownLatch(1)
            val succeeded = CountDownLatch(1)
            var failure: Throwable? = null
            client.newCall(Request.Builder().url(server.url("/slow")).build()).enqueue(
                object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: IOException) {
                        failure = e
                        failed.countDown()
                    }

                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        response.close()
                        succeeded.countDown()
                    }
                },
            )
            assertTrue(dispatchStarted.await(3, TimeUnit.SECONDS))

            coordinator.logout(SiteId.V2EX)

            assertTrue("in-flight request should be cancelled", failed.await(3, TimeUnit.SECONDS))
            // onResponse never fired: the latch was not counted down.
            assertEquals(1, succeeded.count)
            assertNotNull(failure)
            assertEquals(1L, sessionGeneration.currentSessionGen(SiteId.V2EX))
        } finally {
            release.countDown()
            server.shutdown()
        }
    }

    @Test
    fun refreshAccount_advancesGenerationAndClearsCacheOnLoginSwitchAndExpiry() = runTest {
        val cacheStack = CacheStack(tempFolder.root)
        val sessionGeneration = SiteSessionGeneration()
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val site = FakeSite(SiteId.V2EX, "https://www.v2ex.com")
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = prefs,
            cookieStore = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = NoOpWebViewBridge(),
                sessionGeneration = sessionGeneration,
            ),
            sessionGeneration = sessionGeneration,
            cacheCoordinator = cacheStack.coordinator,
        )
        fun seedCache() {
            val epoch = cacheStack.epoch.currentEpoch(SiteId.V2EX)
            cacheStack.feed.put(SiteId.V2EX, "all", "1", PagedResult(listOf(card(SiteId.V2EX, "t1"))), epoch)
            cacheStack.topic.put(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"), epoch)
        }

        // 1. Logged out -> logged in: advance generation and clear caches.
        seedCache()
        site.accountProvider = { UserAccount(SiteId.V2EX, "u1", "alice") }
        val alice = coordinator.refreshAccount(SiteId.V2EX)
        assertEquals("alice", alice?.username)
        assertEquals(1L, sessionGeneration.currentSessionGen(SiteId.V2EX))
        assertNull(cacheStack.feed.getStale(SiteId.V2EX, "all", "1"))
        assertNull(cacheStack.topic.getStale(SiteId.V2EX, "t1"))

        // 2. Same user refresh: nothing changes, cache survives.
        seedCache()
        site.accountProvider = { UserAccount(SiteId.V2EX, "u1", "alice") }
        coordinator.refreshAccount(SiteId.V2EX)
        assertEquals(1L, sessionGeneration.currentSessionGen(SiteId.V2EX))
        assertNotNull(cacheStack.feed.getStale(SiteId.V2EX, "all", "1"))

        // 3. Username switch: advance generation and clear caches.
        seedCache()
        site.accountProvider = { UserAccount(SiteId.V2EX, "u2", "bob") }
        val bob = coordinator.refreshAccount(SiteId.V2EX)
        assertEquals("bob", bob?.username)
        assertEquals(2L, sessionGeneration.currentSessionGen(SiteId.V2EX))
        assertNull(cacheStack.feed.getStale(SiteId.V2EX, "all", "1"))
        assertEquals("bob", prefs.observeAccount(SiteId.V2EX).first()?.username)

        // 4. Session expired (server returns null): clear account, advance generation, clear caches.
        seedCache()
        site.accountProvider = { null }
        assertNull(coordinator.refreshAccount(SiteId.V2EX))
        assertEquals(3L, sessionGeneration.currentSessionGen(SiteId.V2EX))
        assertNull(prefs.observeAccount(SiteId.V2EX).first())
        assertNull(cacheStack.feed.getStale(SiteId.V2EX, "all", "1"))

        // 5. Network failure: retain cached account and generation.
        prefs.saveAccount(UserAccount(SiteId.V2EX, "u3", "carol"))
        site.accountProvider = { throw IllegalStateException("network down") }
        assertNull(coordinator.refreshAccount(SiteId.V2EX))
        assertEquals(3L, sessionGeneration.currentSessionGen(SiteId.V2EX))
        assertEquals("carol", prefs.observeAccount(SiteId.V2EX).first()?.username)
        seedCache()
        assertNotNull(cacheStack.feed.getStale(SiteId.V2EX, "all", "1"))
        assertFalse(cacheStack.feed.getStale(SiteId.V2EX, "all", "1")!!.items.isEmpty())
    }

    @Test
    fun refreshAccountWithResult_retriesAfterChallengeWhenAllowed_andReportsFailureOtherwise() = runTest {
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val challengeBridge = me.ghui.v2er.v4.core.network.ChallengeBridge()
        val site = FakeSite(SiteId.LINUX_DO, "https://linux.do")
        var attempts = 0
        site.accountProvider = {
            attempts++
            if (attempts == 1) {
                throw me.ghui.v2er.v4.core.forum.ForumError.ChallengeRequired(
                    siteId = SiteId.LINUX_DO,
                    challengeUrl = "https://linux.do/session/current.json",
                    reason = "cf",
                )
            }
            UserAccount(SiteId.LINUX_DO, "u1", "alice")
        }
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = prefs,
            cookieStore = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = NoOpWebViewBridge(),
            ),
            challengeBridge = challengeBridge,
        )

        // Without challenge retry: returns Failed immediately.
        val noRetry = coordinator.refreshAccountWithResult(SiteId.LINUX_DO, allowChallengeRetry = false)
        assertTrue(noRetry is AccountRefreshResult.Failed)
        assertNull(prefs.observeAccount(SiteId.LINUX_DO).first())

        // With challenge retry: suspends on ChallengeBridge, retries on completion, and saves account.
        attempts = 0
        val job = async {
            coordinator.refreshAccountWithResult(SiteId.LINUX_DO, allowChallengeRetry = true)
        }
        testScheduler.runCurrent()
        val pending = challengeBridge.pendingChallenge.value
        assertNotNull(pending)
        challengeBridge.completeChallenge(pending!!.id, true)
        val retried = job.await()
        assertTrue(retried is AccountRefreshResult.LoggedIn)
        assertEquals("alice", (retried as AccountRefreshResult.LoggedIn).account.username)
        assertEquals("alice", prefs.observeAccount(SiteId.LINUX_DO).first()?.username)
    }

    @Test
    fun refreshAccountWithResult_concurrentLoginRefreshesBothReportLoggedIn() = runTest {
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val sessionGeneration = SiteSessionGeneration()
        val site = FakeSite(SiteId.V2EX, "https://www.v2ex.com")
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var entered = 0
        site.accountProvider = {
            entered++
            if (entered == 2) gate.complete(Unit)
            gate.await()
            UserAccount(SiteId.V2EX, "u1", "alice")
        }
        val coordinator = SiteSessionCoordinator(
            siteRegistry = InMemorySiteRegistry(listOf(site)),
            preferencesStore = prefs,
            cookieStore = SiteCookieStore(
                persistence = InMemorySiteCookiePersistence(),
                webViewBridge = NoOpWebViewBridge(),
                sessionGeneration = sessionGeneration,
            ),
            sessionGeneration = sessionGeneration,
        )

        val first = async { coordinator.refreshAccountWithResult(SiteId.V2EX) }
        val second = async { coordinator.refreshAccountWithResult(SiteId.V2EX) }

        val r1 = first.await()
        val r2 = second.await()
        assertTrue(r1 is AccountRefreshResult.LoggedIn)
        assertTrue(r2 is AccountRefreshResult.LoggedIn)
        assertEquals("alice", (r1 as AccountRefreshResult.LoggedIn).account.username)
        assertEquals("alice", (r2 as AccountRefreshResult.LoggedIn).account.username)
    }

    private class FakeSite(siteId: SiteId, baseUrl: String) : ForumSite {
        var accountProvider: suspend () -> UserAccount? = { null }
        var logoutCalls: Int = 0
        var logoutHandler: suspend () -> Unit = {}

        override val descriptor: SiteDescriptor = SiteDescriptor(
            id = siteId,
            displayName = siteId.value,
            baseUrl = baseUrl,
            engineType = "fake",
        )

        override val feed: FeedSource = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = emptyList()

            override suspend fun getFeed(
                tabId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val topic: TopicSource = object : TopicSource {
            override suspend fun getTopicDetail(
                topicId: String,
                initialFloor: Int?,
            ): TopicDetailPage = error("unused")

            override suspend fun getMorePosts(
                topicId: String,
                cursor: PageCursor,
            ): PagedResult<PostItem> = error("unused")

            override suspend fun reply(draft: ReplyDraft): PostItem = error("unused")

            override suspend fun setBookmarked(
                topicId: String,
                bookmarked: Boolean,
            ): ActionFeedback = error("unused")

            override suspend fun likeTopic(topicId: String): ActionFeedback = error("unused")

            override suspend fun likePost(
                topicId: String,
                postId: String,
            ): ActionFeedback = error("unused")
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
            override val loginWebUrl: String = descriptor.baseUrl

            override suspend fun fetchCurrentAccount(): UserAccount? = accountProvider()

            override suspend fun logout() {
                logoutCalls += 1
                logoutHandler()
            }
        }
    }
}
