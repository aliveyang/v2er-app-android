package me.ghui.v2er.v3.core.data.cache

import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.TopicDetail
import me.ghui.v2er.v3.core.model.TopicPage
import me.ghui.v2er.v3.core.model.TopicSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CacheEpochAndMemoryCacheTest {

    @Test
    fun cacheEpochManager_advancesMonotonically() {
        val manager = CacheEpochManager()
        assertEquals(0L, manager.currentEpoch())
        assertEquals(0L, manager.epoch.value)

        val e1 = manager.advance()
        val e2 = manager.advance()

        assertEquals(1L, e1)
        assertEquals(2L, e2)
        assertEquals(2L, manager.currentEpoch())
        assertEquals(2L, manager.epoch.value)
    }

    @Test
    fun feedMemoryCache_clearsOnEpochAdvance_andRejectsStaleWrites() {
        val epochManager = CacheEpochManager()
        val cache = FeedMemoryCache(epochManager)

        val initialEpoch = epochManager.currentEpoch()
        val samplePage = NewsPage(
            items = listOf(TopicSummary(id = "100", title = "Hello", authorName = "alice")),
            page = 1,
        )
        cache.putNewsPage(HomeTab.ALL, 1, samplePage, initialEpoch)
        assertEquals(samplePage, cache.getNewsPage(HomeTab.ALL, 1))

        // Advance epoch -> cached entry must no longer be visible
        epochManager.advance()
        assertNull(cache.getNewsPage(HomeTab.ALL, 1))

        // Stale in-flight write with old epoch must be ignored
        cache.putNewsPage(HomeTab.TECH, 1, samplePage, expectedEpoch = initialEpoch)
        assertNull(cache.getNewsPage(HomeTab.TECH, 1))

        // Fresh write with current epoch succeeds
        val freshEpoch = epochManager.currentEpoch()
        cache.putNewsPage(HomeTab.TECH, 1, samplePage, expectedEpoch = freshEpoch)
        assertEquals(samplePage, cache.getNewsPage(HomeTab.TECH, 1))
    }

    @Test
    fun topicMemoryCache_clearsOnEpochAdvance_andInvalidatesSingleTopic() {
        val epochManager = CacheEpochManager()
        val cache = TopicMemoryCache(epochManager)

        val topic1Page1 = TopicPage(detail = TopicDetail(id = "101", title = "T1"), currentPage = 1)
        val topic1Page2 = TopicPage(detail = TopicDetail(id = "101", title = "T1"), currentPage = 2)
        val topic2Page1 = TopicPage(detail = TopicDetail(id = "202", title = "T2"), currentPage = 1)

        val epoch0 = epochManager.currentEpoch()
        cache.put("101", 1, topic1Page1, epoch0)
        cache.put("101", 2, topic1Page2, epoch0)
        cache.put("202", 1, topic2Page1, epoch0)

        // Per-topic invalidation removes all pages of topic 101 but keeps topic 202
        cache.invalidate("101")
        assertNull(cache.get("101", 1))
        assertNull(cache.get("101", 2))
        assertNotNull(cache.get("202", 1))

        // Epoch advance clears remaining entries and rejects stale writes
        epochManager.advance()
        assertNull(cache.get("202", 1))

        cache.put("202", 1, topic2Page1, expectedEpoch = epoch0)
        assertNull(cache.get("202", 1))
    }
}
