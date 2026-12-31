package me.ghui.v2er.v4.feature.forum

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.SavedStateHandle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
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
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.FeedSource
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SearchQuery
import me.ghui.v2er.v4.core.forum.SearchSource
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class ForumStateMachinePropertyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `feed loadMore cancels in-flight SWR background refresh so page 2 is not wiped`() = runTest {
        val swrGate = CompletableDeferred<Unit>()
        var now = 1_000L
        val epochManager = MultiSiteCacheEpochManager()
        val cache = MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = MultiSiteFeedMemoryCache(epochManager, clock = { now }),
            topicCache = MultiSiteTopicMemoryCache(epochManager, clock = { now }),
            diskCache = MultiSiteDiskSnapshotCache(tempFolder.newFolder("feed_swr"), ioDispatcher = testDispatcher),
            deduplicator = MultiSiteInFlightDeduplicator(epochManager),
        )
        cache.feedCache.put(
            siteId = SiteId.V2EX,
            tabId = "all",
            pageKey = "initial",
            result = PagedResult(
                items = listOf(card("1")),
                nextCursor = PageCursor.PageNumber(2),
            ),
        )
        now += MultiSiteFeedMemoryCache.FEED_TTL_MS + 1L

        val site = TestSite(tabs = listOf(FeedTab(id = "all", title = "全部")))
        site.feedHandler = { _, cursor, _ ->
            if (cursor == PageCursor.Initial) {
                swrGate.await()
                PagedResult(items = listOf(card("swr-stale-page1")), nextCursor = PageCursor.PageNumber(2))
            } else {
                PagedResult(items = listOf(card("2")), nextCursor = null)
            }
        }
        val env = TestEnv(listOf(site))
        val vm = ForumFeedViewModel(
            siteRegistry = env.registry,
            sessionCoordinator = env.session,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
            cacheCoordinator = cache,
            sessionGeneration = env.gen,
        )
        runCurrent()
        assertEquals(listOf("1"), vm.state.value.topics.map { it.id })

        // User scrolls to page 2 while SWR background refresh is still suspended on swrGate.
        vm.loadMore()
        runCurrent()
        swrGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("1", "2"), vm.state.value.topics.map { it.id })
        assertNull(vm.state.value.nextCursor)
    }

    @Test
    fun `feed non-empty refresh error preserves topics clears errorMessage and emits notice`() = runTest {
        var failNext = false
        val site = TestSite(tabs = listOf(FeedTab(id = "all", title = "全部")))
        site.feedHandler = { _, _, _ ->
            if (failNext) throw IOException("network down")
            PagedResult(items = listOf(card("1")))
        }
        val env = TestEnv(listOf(site))
        val vm = ForumFeedViewModel(env.registry, env.session, env.prefs, env.bridge)
        advanceUntilIdle()

        assertEquals(listOf("1"), vm.state.value.topics.map { it.id })
        assertNull(vm.state.value.errorMessage)

        failNext = true
        vm.refresh()
        advanceUntilIdle()

        val state = vm.state.value
        assertEquals(listOf("1"), state.topics.map { it.id })
        assertNull(state.errorMessage)
        assertNotNull(state.notice)
        assertFalse(state.isRefreshing)
        assertFalse(state.isLoading)
    }

    @Test
    fun `topic user mutation cancels in-flight SWR refresh so bookmark is not clobbered`() = runTest {
        val swrGate = CompletableDeferred<Unit>()
        var now = 1_000L
        val epochManager = MultiSiteCacheEpochManager()
        val cache = MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = MultiSiteFeedMemoryCache(epochManager, clock = { now }),
            topicCache = MultiSiteTopicMemoryCache(epochManager, clock = { now }),
            diskCache = MultiSiteDiskSnapshotCache(tempFolder.newFolder("topic_swr"), ioDispatcher = testDispatcher),
            deduplicator = MultiSiteInFlightDeduplicator(epochManager),
        )
        cache.topicCache.put(SiteId.V2EX, "100", topicPage("100", bookmarked = false))
        now += MultiSiteTopicMemoryCache.TOPIC_TTL_MS + 1L

        val site = TestSite()
        site.topicDetailHandler = { _, _ ->
            swrGate.await()
            topicPage("100", bookmarked = false)
        }
        val env = TestEnv(listOf(site))
        val vm = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(mapOf("siteId" to SiteId.V2EX.value, "topicId" to "100")),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
            cacheCoordinator = cache,
            sessionGeneration = env.gen,
        )
        runCurrent()
        assertFalse(vm.state.value.isBookmarked)

        vm.toggleBookmark()
        runCurrent()
        assertTrue(vm.state.value.isBookmarked)

        // Even after SWR gate completes, stale page with bookmarked=false MUST NOT clobber true!
        swrGate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.isBookmarked)
    }

    @Test
    fun `topic reply sheet error is isolated from unrelated bookmark notices and fine-grained locks work`() = runTest {
        val likeGate = CompletableDeferred<Unit>()
        val site = TestSite()
        site.topicDetailHandler = { _, _ -> topicPage("100", bookmarked = false) }
        site.likePostHandler = { _, _ ->
            likeGate.await()
            ActionFeedback(success = true, message = "已赞回帖")
        }
        site.replyHandler = { throw IOException("reply failed") }

        val env = TestEnv(listOf(site))
        val vm = ForumTopicViewModel(
            savedStateHandle = SavedStateHandle(mapOf("siteId" to SiteId.V2EX.value, "topicId" to "100")),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )
        advanceUntilIdle()

        // Start liking post p1 (suspended) -> bookmark must NOT be blocked by fine-grained locks!
        vm.likePost("p1")
        runCurrent()
        assertTrue("p1" in vm.state.value.likingPostIds)
        assertFalse(vm.state.value.isBookmarking)

        vm.toggleBookmark()
        runCurrent()
        assertTrue(vm.state.value.isBookmarked)
        assertEquals("已收藏", vm.state.value.noticeMessage)
        assertNull(vm.state.value.replyErrorMessage)

        // Open reply sheet and fail submit -> replyErrorMessage is set without being hijacked by bookmark notice
        vm.openReplyComposer()
        vm.onReplyTextChange("hello")
        vm.submitReply()
        runCurrent()
        assertTrue(vm.state.value.isReplySheetOpen)
        assertNotNull(vm.state.value.replyErrorMessage)

        likeGate.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.likingPostIds.isEmpty())
    }

    @Test
    fun `paged list controller cancelled load cannot clear newer load spinner`() = runTest {
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        var calls = 0
        val controller = PagedListController<String>(
            scope = this,
            itemKey = { it },
            fetchPage = { _, _ ->
                calls++
                if (calls == 1) {
                    firstGate.await()
                    PagedResult(items = listOf("stale"))
                } else {
                    secondGate.await()
                    PagedResult(items = listOf("fresh"))
                }
            },
        )

        controller.load(forceRefresh = false)
        runCurrent()
        assertTrue(controller.phase.value is PagedContentPhase.LoadingInitial)

        // Start a second load while the first is suspended -> first is cancelled, spinner MUST remain LoadingInitial
        controller.load(forceRefresh = false)
        runCurrent()
        assertTrue(controller.phase.value is PagedContentPhase.LoadingInitial)

        secondGate.complete(Unit)
        advanceUntilIdle()
        val ready = controller.phase.value as PagedContentPhase.Ready
        assertEquals(listOf("fresh"), ready.items)
    }

    @Test
    fun `search re-searching same query discards stale first response via searchSeq`() = runTest {
        val firstGate = CompletableDeferred<Unit>()
        var calls = 0
        val site = TestSite()
        site.searchHandler = { _, _ ->
            calls++
            if (calls == 1) {
                firstGate.await()
                PagedResult(items = listOf(card("stale-same-query")))
            } else {
                PagedResult(items = listOf(card("fresh-same-query")))
            }
        }
        val env = TestEnv(listOf(site))
        val vm = ForumSearchViewModel(
            savedStateHandle = SavedStateHandle(mapOf("siteId" to SiteId.V2EX.value)),
            siteRegistry = env.registry,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
        )

        vm.onQueryChange("kotlin")
        vm.search()
        runCurrent()

        // Re-search the EXACT same query while first call is still in-flight
        vm.search()
        runCurrent()
        assertEquals(listOf("fresh-same-query"), vm.state.value.results.map { it.id })

        firstGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("fresh-same-query"), vm.state.value.results.map { it.id })
    }

    @Test
    fun `feed stale epoch clears loading spinner instead of hanging`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val epochManager = MultiSiteCacheEpochManager()
        val cache = MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = MultiSiteFeedMemoryCache(epochManager),
            topicCache = MultiSiteTopicMemoryCache(epochManager),
            diskCache = MultiSiteDiskSnapshotCache(tempFolder.newFolder("stale_epoch"), ioDispatcher = testDispatcher),
            deduplicator = MultiSiteInFlightDeduplicator(epochManager),
        )
        val site = TestSite(tabs = listOf(FeedTab(id = "all", title = "全部")))
        site.feedHandler = { _, _, _ ->
            gate.await()
            PagedResult(items = listOf(card("old-epoch")))
        }
        val env = TestEnv(listOf(site))
        val vm = ForumFeedViewModel(
            siteRegistry = env.registry,
            sessionCoordinator = env.session,
            preferencesStore = env.prefs,
            challengeBridge = env.bridge,
            cacheCoordinator = cache,
            sessionGeneration = env.gen,
        )
        runCurrent()
        assertTrue(vm.state.value.isLoading)

        // Advance epoch while feed load is in-flight (e.g. clearGlobalCache or network config update)
        epochManager.advance(SiteId.V2EX)
        gate.complete(Unit)
        advanceUntilIdle()

        assertFalse(vm.state.value.isLoading)
        assertFalse(vm.state.value.isRefreshing)
    }

    @Test
    fun `paged list controller invalidateAndReload refreshes in place without orphaning observers`() = runTest {
        var version = 1
        val controller = PagedListController<String>(
            scope = this,
            itemKey = { it },
            fetchPage = { _, _ -> PagedResult(items = listOf("v$version")) },
        )
        controller.ensureLoaded()
        advanceUntilIdle()
        assertEquals(listOf("v1"), (controller.phase.value as PagedContentPhase.Ready).items)

        version = 2
        controller.invalidateAndReload()
        advanceUntilIdle()
        assertEquals(listOf("v2"), (controller.phase.value as PagedContentPhase.Ready).items)
    }

    // ---------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------

    private fun card(id: String) = TopicCard(
        siteId = SiteId.V2EX,
        id = id,
        title = "Topic $id",
        author = AuthorSummary(id = "u1", username = "alice"),
    )

    private fun topicPage(topicId: String, bookmarked: Boolean) = TopicDetailPage(
        detail = TopicDetail(
            siteId = SiteId.V2EX,
            id = topicId,
            title = "Topic $topicId",
            author = AuthorSummary(id = "u1", username = "alice"),
            interaction = TopicInteractionState(isBookmarked = bookmarked),
        ),
        posts = PagedResult(
            items = listOf(
                PostItem(
                    id = "p1",
                    floor = 1,
                    author = AuthorSummary(id = "u2", username = "bob"),
                ),
            ),
        ),
    )

    private class TestEnv(sites: List<ForumSite>) {
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val registry = InMemorySiteRegistry(sites)
        val gen = SiteSessionGeneration()
        val bridge = ChallengeBridge(gen)
        val cookieStore = SiteCookieStore(InMemorySiteCookiePersistence())
        val session = SiteSessionCoordinator(registry, prefs, cookieStore, gen)
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> get() = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    private class TestSite(
        private val tabs: List<FeedTab> = emptyList(),
    ) : ForumSite {
        override val descriptor = SiteDescriptor(
            id = SiteId.V2EX,
            displayName = "V2EX",
            baseUrl = "https://www.v2ex.com",
            engineType = "v2ex",
            capabilities = SiteCapabilities(
                supportsSearch = true,
                supportsBookmark = true,
                supportsLike = true,
                supportsQuoteReply = true,
            ),
        )

        var feedHandler: suspend (String, PageCursor, Boolean) -> PagedResult<TopicCard> =
            { _, _, _ -> PagedResult(items = emptyList()) }
        var topicDetailHandler: suspend (String, Int?) -> TopicDetailPage =
            { id, _ ->
                TopicDetailPage(
                    detail = TopicDetail(SiteId.V2EX, id, "T", AuthorSummary("1", "a")),
                    posts = PagedResult(emptyList()),
                )
            }
        var likePostHandler: suspend (String, String) -> ActionFeedback =
            { _, _ -> ActionFeedback(success = true) }
        var replyHandler: suspend (ReplyDraft) -> PostItem = {
            PostItem(id = "r1", floor = 2, author = AuthorSummary("1", "alice"))
        }
        var searchHandler: suspend (SearchQuery, PageCursor) -> PagedResult<TopicCard> =
            { _, _ -> PagedResult(emptyList()) }

        override val feed: FeedSource = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = tabs
            override suspend fun getFeed(
                tabId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = feedHandler(tabId, cursor, forceRefresh)
        }

        override val topic: TopicSource = object : TopicSource {
            override suspend fun getTopicDetail(topicId: String, initialFloor: Int?): TopicDetailPage =
                topicDetailHandler(topicId, initialFloor)

            override suspend fun getMorePosts(topicId: String, cursor: PageCursor): PagedResult<PostItem> =
                PagedResult(emptyList())

            override suspend fun reply(draft: ReplyDraft): PostItem = replyHandler(draft)
            override suspend fun setBookmarked(topicId: String, bookmarked: Boolean): ActionFeedback =
                ActionFeedback(success = true)

            override suspend fun likeTopic(topicId: String): ActionFeedback =
                ActionFeedback(success = true)

            override suspend fun likePost(topicId: String, postId: String): ActionFeedback =
                likePostHandler(topicId, postId)
        }

        override val boards: BoardSource = object : BoardSource {
            override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> = emptyList()
            override suspend fun getBoardTopics(
                boardId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(emptyList())
        }

        override val search: SearchSource = object : SearchSource {
            override suspend fun search(query: SearchQuery, cursor: PageCursor): PagedResult<TopicCard> =
                searchHandler(query, cursor)
        }

        override val auth: AuthSource = object : AuthSource {
            override val loginWebUrl: String = "https://www.v2ex.com/signin"
            override suspend fun fetchCurrentAccount(): UserAccount? = null
            override suspend fun logout() = Unit
        }
    }
}
