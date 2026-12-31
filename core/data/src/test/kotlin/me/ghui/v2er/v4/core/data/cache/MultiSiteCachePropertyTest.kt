package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.InlineSpan
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetail
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class MultiSiteCachePropertyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun card(siteId: SiteId, id: String) = TopicCard(
        siteId = siteId,
        id = id,
        title = "Topic $id",
        author = AuthorSummary("u1", "alice"),
    )

    private fun topicPage(siteId: SiteId, id: String, postCount: Int = 1): TopicDetailPage {
        val posts = (1..postCount).map { floor ->
            PostItem(
                id = "p_$floor",
                floor = floor,
                author = AuthorSummary("u$floor", "user$floor"),
                blocks = listOf(
                    ContentBlock.Paragraph(
                        listOf(
                            InlineSpan.Text("Reply line $floor with plain text "),
                            InlineSpan.Mention("alice"),
                            InlineSpan.Text(" and more details."),
                        ),
                    ),
                ),
            )
        }
        return TopicDetailPage(
            detail = TopicDetail(
                siteId = siteId,
                id = id,
                title = "Topic $id",
                author = AuthorSummary("u0", "op"),
                blocks = listOf(ContentBlock.Paragraph(listOf(InlineSpan.Text("Main body $id")))),
            ),
            posts = PagedResult(posts),
        )
    }

    @Test
    fun diskCache_isolatesSpecialCharSiteIds_andNeverSelfEvictsLatestUnderFixedClock() = runTest {
        val fixedClock = { 1_700_000_000_000L }
        val cache = MultiSiteDiskSnapshotCache(tempFolder.root, clock = fixedClock)

        // CE-6.1: SiteId("a.b"), SiteId("a_b"), SiteId("a:b") must have distinct directories.
        val sDot = SiteId("a.b")
        val sUnder = SiteId("a_b")
        val sColon = SiteId("a:b")
        assertNotEquals(cache.siteDir(sDot).absolutePath, cache.siteDir(sUnder).absolutePath)
        assertNotEquals(cache.siteDir(sDot).absolutePath, cache.siteDir(sColon).absolutePath)
        assertNotEquals(cache.siteDir(sUnder).absolutePath, cache.siteDir(sColon).absolutePath)

        cache.putFeed(sDot, "all", "1", PagedResult(listOf(card(sDot, "dot-1"))))
        cache.putFeed(sUnder, "all", "1", PagedResult(listOf(card(sUnder, "under-1"))))
        cache.clearSessionSnapshots(sDot)
        assertNull(cache.getFeed(sDot, "all", "1"))
        assertEquals("under-1", cache.getFeed(sUnder, "all", "1")?.items?.single()?.id)

        // CE-6.2: Under fixed clock (same-second writes), freshly written topic MUST be readable immediately.
        for (i in 0 until MultiSiteDiskSnapshotCache.MAX_TOPICS_PER_SITE + 10) {
            val id = "topic_${i.toString().padStart(2, '0')}"
            cache.putTopic(SiteId.V2EX, id, topicPage(SiteId.V2EX, id))
            assertNotNull("Freshly written $id was self-evicted!", cache.getTopic(SiteId.V2EX, id))
        }
        val topicFiles = File(cache.siteDir(SiteId.V2EX), MultiSiteDiskSnapshotCache.TOPIC_SUBDIR)
            .listFiles { f -> f.isFile && f.name.endsWith(".json") }
            .orEmpty()
        assertEquals(MultiSiteDiskSnapshotCache.MAX_TOPICS_PER_SITE, topicFiles.size)
    }

    @Test
    fun cacheCoordinator_onBookmarkToggled_invalidatesBothMemoryAndDiskBookmarks() = runTest {
        val disk = MultiSiteDiskSnapshotCache(tempFolder.root)
        val epoch = MultiSiteCacheEpochManager()
        val feed = MultiSiteFeedMemoryCache(epoch)
        val topic = MultiSiteTopicMemoryCache(epoch)
        val coordinator = MultiSiteCacheCoordinator(epoch, feed, topic, disk, MultiSiteInFlightDeduplicator(epoch))

        val bmPage = PagedResult(listOf(card(SiteId.V2EX, "t1")))
        val allPage = PagedResult(listOf(card(SiteId.V2EX, "t2")))
        feed.put(SiteId.V2EX, "bookmarks", "1", bmPage)
        disk.putFeed(SiteId.V2EX, "bookmarks", "1", bmPage)
        disk.putFeed(SiteId.V2EX, "all", "1", allPage)
        disk.putFeed(SiteId.LINUX_DO, "bookmarks", "1", PagedResult(listOf(card(SiteId.LINUX_DO, "l1"))))

        // CE-6.3: Bookmark toggle must invalidate disk bookmark feed too, leaving non-bookmark & other site intact.
        coordinator.onBookmarkToggled(SiteId.V2EX, "t1")

        assertNull(feed.getStale(SiteId.V2EX, "bookmarks", "1"))
        assertNull(disk.getFeed(SiteId.V2EX, "bookmarks", "1"))
        assertNotNull(disk.getFeed(SiteId.V2EX, "all", "1"))
        assertNotNull(disk.getFeed(SiteId.LINUX_DO, "bookmarks", "1"))
    }

    @Test
    fun memoryCaches_expiredGetFreshMiss_doesNotPromoteExpiredEntryToMru() {
        var now = 0L
        val epoch = MultiSiteCacheEpochManager()
        val feed = MultiSiteFeedMemoryCache(epoch) { now }
        val topic = MultiSiteTopicMemoryCache(epoch) { now }

        // CE-6.5 (Feed): p0 inserted at t=0, p1..p23 inserted at t=100s.
        feed.put(SiteId.V2EX, "tab", "p0", PagedResult(listOf(card(SiteId.V2EX, "t0"))))
        now = 100_000L
        for (i in 1 until MultiSiteFeedMemoryCache.MAX_ENTRIES_PER_SITE) {
            feed.put(SiteId.V2EX, "tab", "p$i", PagedResult(listOf(card(SiteId.V2EX, "t$i"))))
        }
        // At t=160s, p0 is expired (>150s), p1..p23 are fresh.
        now = 160_000L
        assertNull(feed.getFresh(SiteId.V2EX, "tab", "p0"))
        // Inserting p24 must evict expired p0, NOT fresh p1!
        feed.put(SiteId.V2EX, "tab", "p24", PagedResult(listOf(card(SiteId.V2EX, "t24"))))
        assertNull("Expired p0 should have been evicted", feed.getStale(SiteId.V2EX, "tab", "p0"))
        assertNotNull("Fresh p1 must NOT be evicted", feed.getFresh(SiteId.V2EX, "tab", "p1"))

        // CE-6.5 (Topic): same invariant.
        now = 0L
        topic.put(SiteId.V2EX, "t0", topicPage(SiteId.V2EX, "t0"))
        now = 50_000L
        for (i in 1 until MultiSiteTopicMemoryCache.MAX_TOPICS_PER_SITE) {
            topic.put(SiteId.V2EX, "t$i", topicPage(SiteId.V2EX, "t$i"))
        }
        now = 100_000L
        assertNull(topic.getFresh(SiteId.V2EX, "t0"))
        topic.put(SiteId.V2EX, "t_new", topicPage(SiteId.V2EX, "t_new"))
        assertNull("Expired t0 should have been evicted", topic.getStale(SiteId.V2EX, "t0"))
        assertNotNull("Fresh t1 must NOT be evicted", topic.getFresh(SiteId.V2EX, "t1"))
    }

    @Test
    fun deduplicator_isolatesColonSiteIds_andReevaluatesEpochOnFollowerRetry() = runTest {
        val epoch = MultiSiteCacheEpochManager()
        val dedup = MultiSiteInFlightDeduplicator(epoch)

        // CE-6.6b: SiteId("a:0") + epoch=1 + key="k" vs SiteId("a") + epoch=0 + key="1:k"
        val g1 = CompletableDeferred<Unit>()
        val g2 = CompletableDeferred<Unit>()
        val a = async { dedup.execute(SiteId("a:0"), 1L, "k") { g1.await(); "first" } }
        val b = async { dedup.execute(SiteId("a"), 0L, "1:k") { g2.await(); "second" } }
        g1.complete(Unit)
        g2.complete(Unit)
        assertEquals("first", a.await())
        assertEquals("second", b.await())

        // CE-6.6c: When epoch advances and leader is cancelled, follower retries under NEW epoch.
        val started = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val observedEpochs = mutableListOf<Long>()
        val leader = launch {
            dedup.execute(SiteId.V2EX, "feed:all") {
                observedEpochs += epoch.currentEpoch(SiteId.V2EX)
                started.complete(Unit)
                hold.await()
            }
        }
        started.await()
        val follower = async {
            dedup.execute(SiteId.V2EX, "feed:all") {
                observedEpochs += epoch.currentEpoch(SiteId.V2EX)
                "fresh"
            }
        }
        kotlinx.coroutines.yield()
        epoch.advance(SiteId.V2EX)
        leader.cancelAndJoin()
        assertEquals("fresh", follower.await())
        assertEquals(listOf(0L, 1L), observedEpochs)

        // CE-6.6a: sequential calls execute fresh block.
        val count = AtomicInteger(0)
        assertEquals(1, dedup.execute(SiteId.V2EX, "seq") { count.incrementAndGet() })
        assertEquals(2, dedup.execute(SiteId.V2EX, "seq") { count.incrementAndGet() })
    }

    @Test
    fun diskSnapshot_compactEncodingSignificantlyReducesPayloadSize() = runTest {
        val page = topicPage(SiteId.V2EX, "bench_100", postCount = 100)
        val verboseJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val compactJson = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        val verboseBytes = verboseJson.encodeToString(page).toByteArray().size
        val compactBytes = compactJson.encodeToString(page).toByteArray().size
        val ratio = verboseBytes.toDouble() / compactBytes.toDouble()

        val cache = MultiSiteDiskSnapshotCache(tempFolder.root)
        cache.putTopic(SiteId.V2EX, "bench_100", page)
        val storedFile = File(cache.siteDir(SiteId.V2EX), MultiSiteDiskSnapshotCache.TOPIC_SUBDIR)
            .listFiles()!!.single()
        val roundTripped = cache.getTopic(SiteId.V2EX, "bench_100")

        assertEquals(page, roundTripped)
        assertTrue(
            "Expected compact snapshot (${storedFile.length()}B) to be much smaller than verbose (${verboseBytes}B), ratio=$ratio",
            storedFile.length() < verboseBytes * 0.7,
        )
    }
}
