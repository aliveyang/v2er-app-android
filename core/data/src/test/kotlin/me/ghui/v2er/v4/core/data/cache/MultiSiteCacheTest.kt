package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardRef
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class MultiSiteCacheTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private fun card(siteId: SiteId, id: String, replies: Int = 0) = TopicCard(
        siteId = siteId,
        id = id,
        title = "Topic $id",
        author = AuthorSummary(id = "u1", username = "alice"),
        replyCount = replies,
    )

    private fun paged(vararg cards: TopicCard) = PagedResult(items = cards.toList())

    private fun topicPage(siteId: SiteId, topicId: String, title: String = "Topic $topicId") =
        TopicDetailPage(
            detail = TopicDetail(
                siteId = siteId,
                id = topicId,
                title = title,
                author = AuthorSummary(id = "u1", username = "alice"),
            ),
            posts = PagedResult(items = emptyList()),
        )

    @Test
    fun epochManager_isMonotonicAndIsolatedPerSite() {
        val manager = MultiSiteCacheEpochManager()

        assertEquals(0L, manager.currentEpoch(SiteId.V2EX))
        assertEquals(1L, manager.advance(SiteId.V2EX))
        assertEquals(2L, manager.advance(SiteId.V2EX))
        assertEquals(2L, manager.observeEpoch(SiteId.V2EX).value)
        assertEquals(0L, manager.currentEpoch(SiteId.LINUX_DO))
    }

    @Test
    fun feedCache_respectsTtlLruEpochAndSiteIsolation() {
        var now = 1_700_000_000_000L
        val epochManager = MultiSiteCacheEpochManager()
        val cache = MultiSiteFeedMemoryCache(epochManager) { now }
        val epoch = epochManager.currentEpoch(SiteId.V2EX)

        cache.put(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "t1", 3)), epoch)
        cache.put(SiteId.LINUX_DO, "latest", "1", paged(card(SiteId.LINUX_DO, "l1", 1)))
        assertEquals(3, cache.getFresh(SiteId.V2EX, "all", "1")!!.items.single().replyCount)
        assertNotNull(cache.getFresh(SiteId.LINUX_DO, "latest", "1"))

        now += MultiSiteFeedMemoryCache.FEED_TTL_MS + 1
        assertNull(cache.getFresh(SiteId.V2EX, "all", "1"))
        assertNotNull(cache.getStale(SiteId.V2EX, "all", "1"))

        // Epoch advance for one site only clears that site.
        epochManager.advance(SiteId.V2EX)
        assertNull(cache.getStale(SiteId.V2EX, "all", "1"))
        assertNotNull(cache.getStale(SiteId.LINUX_DO, "latest", "1"))
        // A write issued under an older epoch is dropped.
        cache.put(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "stale")), epoch)
        assertNull(cache.getStale(SiteId.V2EX, "all", "1"))

        // LRU bound is 24 entries per site.
        val currentEpoch = epochManager.currentEpoch(SiteId.V2EX)
        for (i in 0 until MultiSiteFeedMemoryCache.MAX_ENTRIES_PER_SITE + 1) {
            cache.put(
                SiteId.V2EX,
                "tab",
                "p$i",
                paged(card(SiteId.V2EX, "t$i")),
                currentEpoch,
            )
        }
        assertNull(cache.getStale(SiteId.V2EX, "tab", "p0"))
        assertNotNull(cache.getStale(SiteId.V2EX, "tab", "p1"))
        assertNotNull(cache.getStale(SiteId.V2EX, "tab", "p${MultiSiteFeedMemoryCache.MAX_ENTRIES_PER_SITE}"))
        assertNotNull(cache.getStale(SiteId.LINUX_DO, "latest", "1"))

        cache.invalidateSite(SiteId.V2EX)
        assertNull(cache.getStale(SiteId.V2EX, "tab", "p1"))
        assertNotNull(cache.getStale(SiteId.LINUX_DO, "latest", "1"))
    }

    @Test
    fun feedCache_bookmarksInvalidation_andReplyCountUpdates() {
        val epochManager = MultiSiteCacheEpochManager()
        val cache = MultiSiteFeedMemoryCache(epochManager)
        val epoch = epochManager.currentEpoch(SiteId.V2EX)

        cache.put(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "t1", 5), card(SiteId.V2EX, "t2", 1)), epoch)
        cache.put(SiteId.V2EX, "all", "2", paged(card(SiteId.V2EX, "t1", 5)), epoch)
        cache.put(SiteId.V2EX, "bookmarks", "1", paged(card(SiteId.V2EX, "t2", 1)), epoch)
        cache.put(SiteId.LINUX_DO, "bookmarks", "1", paged(card(SiteId.LINUX_DO, "l2", 0)))

        cache.invalidateBookmarks(SiteId.V2EX)
        assertNull(cache.getStale(SiteId.V2EX, "bookmarks", "1"))
        assertNotNull(cache.getStale(SiteId.V2EX, "all", "1"))
        assertNotNull(cache.getStale(SiteId.LINUX_DO, "bookmarks", "1"))

        val updated = cache.updateTopicReplyCount(SiteId.V2EX, "t1", 2)
        assertEquals(2, updated)
        assertEquals(7, cache.getStale(SiteId.V2EX, "all", "1")!!.items.first { it.id == "t1" }.replyCount)
        assertEquals(7, cache.getStale(SiteId.V2EX, "all", "2")!!.items.single().replyCount)
        assertEquals(1, cache.getStale(SiteId.V2EX, "all", "1")!!.items.first { it.id == "t2" }.replyCount)

        cache.updateTopicReplyCount(SiteId.V2EX, "t1", -100)
        assertEquals(0, cache.getStale(SiteId.V2EX, "all", "1")!!.items.first { it.id == "t1" }.replyCount)
    }

    @Test
    fun topicCache_respectsTtlLruEpochAndInvalidation() {
        var now = 1_700_000_000_000L
        val epochManager = MultiSiteCacheEpochManager()
        val cache = MultiSiteTopicMemoryCache(epochManager) { now }
        val epoch = epochManager.currentEpoch(SiteId.V2EX)

        cache.put(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"), epoch)
        cache.put(SiteId.LINUX_DO, "l1", topicPage(SiteId.LINUX_DO, "l1"))
        assertEquals("Topic t1", cache.getFresh(SiteId.V2EX, "t1")!!.detail.title)
        assertNotNull(cache.getFresh(SiteId.LINUX_DO, "l1"))

        now += MultiSiteTopicMemoryCache.TOPIC_TTL_MS + 1
        assertNull(cache.getFresh(SiteId.V2EX, "t1"))
        assertNotNull(cache.getStale(SiteId.V2EX, "t1"))

        cache.invalidateTopic(SiteId.V2EX, "t1")
        assertNull(cache.getStale(SiteId.V2EX, "t1"))
        assertNotNull(cache.getStale(SiteId.LINUX_DO, "l1"))

        val currentEpoch = epochManager.currentEpoch(SiteId.V2EX)
        for (i in 0 until MultiSiteTopicMemoryCache.MAX_TOPICS_PER_SITE + 1) {
            cache.put(
                SiteId.V2EX,
                "topic_$i",
                topicPage(SiteId.V2EX, "topic_$i"),
                currentEpoch,
            )
        }
        assertNull(cache.getStale(SiteId.V2EX, "topic_0"))
        assertNotNull(cache.getStale(SiteId.V2EX, "topic_1"))
        assertNotNull(cache.getStale(SiteId.V2EX, "topic_${MultiSiteTopicMemoryCache.MAX_TOPICS_PER_SITE}"))

        epochManager.advance(SiteId.V2EX)
        assertNull(cache.getStale(SiteId.V2EX, "topic_1"))
        assertNotNull(cache.getStale(SiteId.LINUX_DO, "l1"))

        cache.invalidateSite(SiteId.LINUX_DO)
        assertNull(cache.getStale(SiteId.LINUX_DO, "l1"))
    }

    @Test
    fun diskCache_atomicallyStoresSnapshots_partitionsSites_andPreservesNavigationOnSessionClear() = runTest {
        var now = 1_700_000_000_000L
        val cache = MultiSiteDiskSnapshotCache(tempFolder.root, json) { now }
        val groups = listOf(BoardGroup("分类", listOf(BoardRef("b1", "节点"))))

        cache.putFeed(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "t1")))
        cache.putBoardGroups(SiteId.V2EX, groups)
        cache.putTopic(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))

        cache.putFeed(SiteId.LINUX_DO, "latest", "1", paged(card(SiteId.LINUX_DO, "l1")))
        cache.putBoardGroups(SiteId.LINUX_DO, groups)
        cache.putTopic(SiteId.LINUX_DO, "l1", topicPage(SiteId.LINUX_DO, "l1"))

        assertEquals("t1", cache.getFeed(SiteId.V2EX, "all", "1")!!.items.single().id)
        assertEquals(groups, cache.getBoardGroups(SiteId.V2EX))
        assertEquals("Topic t1", cache.getTopic(SiteId.V2EX, "t1")!!.detail.title)
        assertEquals("l1", cache.getFeed(SiteId.LINUX_DO, "latest", "1")!!.items.single().id)

        val siteDir = File(File(tempFolder.root, MultiSiteDiskSnapshotCache.SNAPSHOT_DIR), SiteId.V2EX.value)
        assertTrue(siteDir.isDirectory)
        assertTrue(siteDir.listFiles().orEmpty().none { it.name.endsWith(MultiSiteDiskSnapshotCache.TMP_SUFFIX) })

        cache.clearSessionSnapshots(SiteId.V2EX)
        assertNull(cache.getFeed(SiteId.V2EX, "all", "1"))
        assertNull(cache.getTopic(SiteId.V2EX, "t1"))
        assertEquals(groups, cache.getBoardGroups(SiteId.V2EX))
        assertNotNull(cache.getFeed(SiteId.LINUX_DO, "latest", "1"))
        assertNotNull(cache.getTopic(SiteId.LINUX_DO, "l1"))
        assertEquals(groups, cache.getBoardGroups(SiteId.LINUX_DO))

        now += MultiSiteDiskSnapshotCache.NAVIGATION_DISK_MAX_AGE_MS + 1
        assertNull(cache.getBoardGroups(SiteId.V2EX))
    }

    @Test
    fun diskCache_expiresSnapshots_capsTopicsPerSite_andInvalidatesSingleTopic() = runTest {
        var now = 1_700_000_000_000L
        val cache = MultiSiteDiskSnapshotCache(tempFolder.root, json) { now }

        cache.putFeed(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "t1")))
        cache.putTopic(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        now += MultiSiteDiskSnapshotCache.DEFAULT_DISK_MAX_AGE_MS + 1
        assertNull(cache.getFeed(SiteId.V2EX, "all", "1"))
        assertNull(cache.getTopic(SiteId.V2EX, "t1"))

        for (i in 0 until MultiSiteDiskSnapshotCache.MAX_TOPICS_PER_SITE + 2) {
            now += 60_000L
            cache.putTopic(SiteId.V2EX, "topic_$i", topicPage(SiteId.V2EX, "topic_$i"))
        }
        assertNull(cache.getTopic(SiteId.V2EX, "topic_0"))
        assertNull(cache.getTopic(SiteId.V2EX, "topic_1"))
        assertNotNull(cache.getTopic(SiteId.V2EX, "topic_2"))
        assertNotNull(
            cache.getTopic(SiteId.V2EX, "topic_${MultiSiteDiskSnapshotCache.MAX_TOPICS_PER_SITE + 1}"),
        )

        cache.invalidateTopic(SiteId.V2EX, "topic_2")
        assertNull(cache.getTopic(SiteId.V2EX, "topic_2"))
        assertNotNull(cache.getTopic(SiteId.V2EX, "topic_3"))
    }

    @Test
    fun deduplicator_coalescesPerSiteAndEpoch_andFollowerRetriesAfterLeaderCancellation() = runTest {
        val manager = MultiSiteCacheEpochManager()
        val dedup = MultiSiteInFlightDeduplicator(manager)
        val release = CompletableDeferred<String>()
        val calls = AtomicInteger(0)
        val results = mutableListOf<String>()

        val jobs = (1..3).map {
            launch {
                val result = dedup.execute(SiteId.V2EX, 0L, "feed:all") {
                    calls.incrementAndGet()
                    release.await()
                }
                results += result
            }
        }
        runCurrent()
        assertEquals(1, calls.get())

        // Different epoch and different site are not coalesced.
        val otherEpoch = CompletableDeferred<String>()
        launch {
            otherEpoch.complete(dedup.execute(SiteId.V2EX, 1L, "feed:all") { "epoch1" })
        }
        val otherSite = CompletableDeferred<String>()
        launch {
            otherSite.complete(dedup.execute(SiteId.LINUX_DO, 0L, "feed:all") { "linuxdo" })
        }
        runCurrent()
        assertEquals("epoch1", otherEpoch.await())
        assertEquals("linuxdo", otherSite.await())

        release.complete("v2ex")
        advanceUntilIdle()
        jobs.forEach { it.join() }
        assertEquals(1, calls.get())
        assertEquals(3, results.size)
        assertTrue(results.all { it == "v2ex" })

        // Leader cancellation: active follower retries.
        val attempts = AtomicInteger(0)
        val leaderStarted = CompletableDeferred<Unit>()
        val leaderGate = CompletableDeferred<Unit>()
        val leader = launch {
            dedup.execute(SiteId.V2EX, 2L, "topic:9") {
                if (attempts.incrementAndGet() == 1) {
                    leaderStarted.complete(Unit)
                    leaderGate.await()
                    "leader"
                } else {
                    "unexpected"
                }
            }
        }
        runCurrent()
        leaderStarted.await()
        val followerResult = CompletableDeferred<String>()
        val follower = launch {
            val value = dedup.execute(SiteId.V2EX, 2L, "topic:9") {
                val attempt = attempts.incrementAndGet()
                if (attempt == 2) "follower" else "unexpected"
            }
            followerResult.complete(value)
        }
        runCurrent()
        leader.cancel()
        advanceUntilIdle()
        assertEquals("follower", followerResult.await())
        assertEquals(2, attempts.get())
        leader.join()
        follower.join()
    }

    @Test
    fun diskCache_dropsWritesFromStaleEpoch() = runTest {
        val manager = MultiSiteCacheEpochManager()
        val disk = MultiSiteDiskSnapshotCache(tempFolder.root, json)
        val staleEpoch = manager.currentEpoch(SiteId.V2EX)
        manager.advance(SiteId.V2EX)

        disk.putFeed(
            SiteId.V2EX,
            "all",
            "1",
            paged(card(SiteId.V2EX, "stale")),
            expectedEpoch = staleEpoch,
            epochManager = manager,
        )
        disk.putTopic(
            SiteId.V2EX,
            "t1",
            topicPage(SiteId.V2EX, "t1"),
            expectedEpoch = staleEpoch,
            epochManager = manager,
        )
        assertNull(disk.getFeed(SiteId.V2EX, "all", "1"))
        assertNull(disk.getTopic(SiteId.V2EX, "t1"))

        val currentEpoch = manager.currentEpoch(SiteId.V2EX)
        disk.putFeed(
            SiteId.V2EX,
            "all",
            "1",
            paged(card(SiteId.V2EX, "fresh")),
            expectedEpoch = currentEpoch,
            epochManager = manager,
        )
        disk.putTopic(
            SiteId.V2EX,
            "t1",
            topicPage(SiteId.V2EX, "t1"),
            expectedEpoch = currentEpoch,
            epochManager = manager,
        )
        assertEquals("fresh", disk.getFeed(SiteId.V2EX, "all", "1")!!.items.single().id)
        assertNotNull(disk.getTopic(SiteId.V2EX, "t1"))
    }

    @Test
    fun diskCache_concurrentWrites_useUniqueTempFilesAndStayReadable() = runTest {
        val disk = MultiSiteDiskSnapshotCache(tempFolder.root, json)
        val count = 12
        val jobs = (0 until count).map { index ->
            launch(Dispatchers.IO) {
                disk.putTopic(
                    SiteId.V2EX,
                    "topic_$index",
                    topicPage(SiteId.V2EX, "topic_$index"),
                )
            }
        }
        jobs.joinAll()

        val siteDir = File(File(tempFolder.root, MultiSiteDiskSnapshotCache.SNAPSHOT_DIR), SiteId.V2EX.value)
        val topicsDir = File(siteDir, MultiSiteDiskSnapshotCache.TOPIC_SUBDIR)
        assertTrue(
            topicsDir.listFiles().orEmpty().none {
                it.name.endsWith(MultiSiteDiskSnapshotCache.TMP_SUFFIX)
            },
        )
        for (index in 0 until count) {
            assertNotNull(disk.getTopic(SiteId.V2EX, "topic_$index"))
        }
    }

    @Test
    fun coordinator_onTopicReplied_emitsTopicReplyEvent() = runTest {
        var now = 1_700_000_000_000L
        val disk = MultiSiteDiskSnapshotCache(tempFolder.root, json) { now }
        val epochManager = MultiSiteCacheEpochManager()
        val feed = MultiSiteFeedMemoryCache(epochManager) { now }
        val topic = MultiSiteTopicMemoryCache(epochManager) { now }
        val coordinator = MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = feed,
            topicCache = topic,
            diskCache = disk,
            deduplicator = MultiSiteInFlightDeduplicator(epochManager),
        )
        val events = mutableListOf<MultiSiteCacheCoordinator.TopicReplyEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            coordinator.topicReplyEvents.collect { events += it }
        }
        runCurrent()

        coordinator.onTopicReplied(SiteId.V2EX, "t1", 3)
        runCurrent()

        assertEquals(
            listOf(MultiSiteCacheCoordinator.TopicReplyEvent(SiteId.V2EX, "t1", 3)),
            events,
        )
    }

    @Test
    fun coordinator_appliesWriteAfterReadAndSessionIsolation() = runTest {
        var now = 1_700_000_000_000L
        val disk = MultiSiteDiskSnapshotCache(tempFolder.root, json) { now }
        val epochManager = MultiSiteCacheEpochManager()
        val feed = MultiSiteFeedMemoryCache(epochManager) { now }
        val topic = MultiSiteTopicMemoryCache(epochManager) { now }
        val coordinator = MultiSiteCacheCoordinator(
            epochManager = epochManager,
            feedCache = feed,
            topicCache = topic,
            diskCache = disk,
            deduplicator = MultiSiteInFlightDeduplicator(epochManager),
        )
        val groups = listOf(BoardGroup("分类", listOf(BoardRef("b1", "节点"))))

        // Seed both sites.
        feed.put(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "t1", 5)))
        feed.put(SiteId.V2EX, "bookmarks", "1", paged(card(SiteId.V2EX, "t1", 5)))
        topic.put(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        disk.putFeed(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "t1", 5)))
        disk.putBoardGroups(SiteId.V2EX, groups)
        disk.putTopic(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))

        feed.put(SiteId.LINUX_DO, "latest", "1", paged(card(SiteId.LINUX_DO, "l1", 1)))
        topic.put(SiteId.LINUX_DO, "l1", topicPage(SiteId.LINUX_DO, "l1"))
        disk.putFeed(SiteId.LINUX_DO, "latest", "1", paged(card(SiteId.LINUX_DO, "l1", 1)))
        disk.putTopic(SiteId.LINUX_DO, "l1", topicPage(SiteId.LINUX_DO, "l1"))

        // Session change clears only V2EX memory + session snapshots, keeps navigation and other site.
        coordinator.onSessionChanged(SiteId.V2EX)
        assertEquals(1L, epochManager.currentEpoch(SiteId.V2EX))
        assertEquals(0L, epochManager.currentEpoch(SiteId.LINUX_DO))
        assertNull(feed.getStale(SiteId.V2EX, "all", "1"))
        assertNull(topic.getStale(SiteId.V2EX, "t1"))
        assertNull(disk.getFeed(SiteId.V2EX, "all", "1"))
        assertNull(disk.getTopic(SiteId.V2EX, "t1"))
        assertEquals(groups, disk.getBoardGroups(SiteId.V2EX))
        assertNotNull(feed.getStale(SiteId.LINUX_DO, "latest", "1"))
        assertNotNull(topic.getStale(SiteId.LINUX_DO, "l1"))
        assertNotNull(disk.getFeed(SiteId.LINUX_DO, "latest", "1"))
        assertNotNull(disk.getTopic(SiteId.LINUX_DO, "l1"))

        // Reply updates feed reply count and invalidates topic memory + disk.
        feed.put(SiteId.V2EX, "all", "1", paged(card(SiteId.V2EX, "t1", 5)))
        topic.put(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        disk.putTopic(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        coordinator.onTopicReplied(SiteId.V2EX, "t1", 2)
        assertEquals(7, feed.getStale(SiteId.V2EX, "all", "1")!!.items.single().replyCount)
        assertNull(topic.getStale(SiteId.V2EX, "t1"))
        assertNull(disk.getTopic(SiteId.V2EX, "t1"))

        // Bookmark toggle invalidates bookmark feed + topic, keeps other tabs.
        feed.put(SiteId.V2EX, "bookmarks", "1", paged(card(SiteId.V2EX, "t1", 5)))
        topic.put(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        disk.putTopic(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        coordinator.onBookmarkToggled(SiteId.V2EX, "t1")
        assertNull(feed.getStale(SiteId.V2EX, "bookmarks", "1"))
        assertNotNull(feed.getStale(SiteId.V2EX, "all", "1"))
        assertNull(topic.getStale(SiteId.V2EX, "t1"))
        assertNull(disk.getTopic(SiteId.V2EX, "t1"))

        // Like invalidates topic caches only.
        topic.put(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        disk.putTopic(SiteId.V2EX, "t1", topicPage(SiteId.V2EX, "t1"))
        coordinator.onTopicLiked(SiteId.V2EX, "t1")
        assertNull(topic.getStale(SiteId.V2EX, "t1"))
        assertNull(disk.getTopic(SiteId.V2EX, "t1"))
        assertNotNull(feed.getStale(SiteId.V2EX, "all", "1"))
    }
}
