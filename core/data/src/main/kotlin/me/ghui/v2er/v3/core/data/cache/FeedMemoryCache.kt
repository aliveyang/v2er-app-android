package me.ghui.v2er.v3.core.data.cache

import me.ghui.v2er.v3.core.model.DailyHotItem
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.XnaPage
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thread-safe, epoch-aware, LRU-bounded and TTL-aware in-memory cache for feed and discovery pages.
 * Automatically clears when [CacheEpochManager.epoch] advances.
 */
@Singleton
class FeedMemoryCache @Inject constructor(
    private val epochManager: CacheEpochManager,
) {
    private data class TimedEntry<T>(
        val value: T,
        val cachedAtMs: Long = System.currentTimeMillis(),
    ) {
        fun isFresh(ttlMs: Long): Boolean =
            ttlMs <= 0L || (System.currentTimeMillis() - cachedAtMs) <= ttlMs
    }

    private fun <K, V> lruMap(maxSize: Int): LinkedHashMap<K, V> =
        object : LinkedHashMap<K, V>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
                size > maxSize
        }

    private val lock = Any()
    private var cachedEpoch: Long = epochManager.currentEpoch()

    private val newsPages = lruMap<Pair<HomeTab, Int>, TimedEntry<NewsPage>>(MAX_NEWS_PAGES)
    private val recentPages = lruMap<Int, TimedEntry<NewsPage>>(MAX_PAGED_ENTRIES)
    private val xnaPages = lruMap<Int, TimedEntry<XnaPage>>(MAX_PAGED_ENTRIES)
    private val specialCarePages = lruMap<Int, TimedEntry<NewsPage>>(MAX_PAGED_ENTRIES)
    private val starredTopicPages = lruMap<Int, TimedEntry<NewsPage>>(MAX_PAGED_ENTRIES)
    private var nodesNav: TimedEntry<List<NodeNavGroup>>? = null
    private var dailyHot: TimedEntry<List<DailyHotItem>>? = null
    private var starredNodes: TimedEntry<List<StarredNodeItem>>? = null

    fun getNewsPage(
        tab: HomeTab,
        page: Int,
        maxAgeMs: Long = FEED_TTL_MS,
    ): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        newsPages[tab to page]?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun getNewsPageStale(tab: HomeTab, page: Int = 1): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        newsPages[tab to page]?.value
    }

    fun putNewsPage(tab: HomeTab, page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            newsPages[tab to page] = TimedEntry(data)
        }
    }

    fun getRecentPage(page: Int, maxAgeMs: Long = FEED_TTL_MS): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        recentPages[page]?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun putRecentPage(page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            recentPages[page] = TimedEntry(data)
        }
    }

    fun getXnaPage(page: Int, maxAgeMs: Long = FEED_TTL_MS): XnaPage? = synchronized(lock) {
        ensureEpochLocked()
        xnaPages[page]?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun putXnaPage(page: Int, data: XnaPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            xnaPages[page] = TimedEntry(data)
        }
    }

    fun getNodesNav(maxAgeMs: Long = NODES_NAV_TTL_MS): List<NodeNavGroup>? = synchronized(lock) {
        ensureEpochLocked()
        nodesNav?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun putNodesNav(data: List<NodeNavGroup>, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            nodesNav = TimedEntry(data)
        }
    }

    fun getDailyHot(maxAgeMs: Long = DAILY_HOT_TTL_MS): List<DailyHotItem>? = synchronized(lock) {
        ensureEpochLocked()
        dailyHot?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun putDailyHot(data: List<DailyHotItem>, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            dailyHot = TimedEntry(data)
        }
    }

    fun getSpecialCare(page: Int, maxAgeMs: Long = FEED_TTL_MS): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        specialCarePages[page]?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun putSpecialCare(page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            specialCarePages[page] = TimedEntry(data)
        }
    }

    fun getStarredTopics(page: Int, maxAgeMs: Long = FEED_TTL_MS): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        starredTopicPages[page]?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun putStarredTopics(page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            starredTopicPages[page] = TimedEntry(data)
        }
    }

    fun invalidateStarredTopics() {
        synchronized(lock) {
            starredTopicPages.clear()
        }
    }

    fun getStarredNodes(maxAgeMs: Long = FEED_TTL_MS): List<StarredNodeItem>? = synchronized(lock) {
        ensureEpochLocked()
        starredNodes?.takeIf { it.isFresh(maxAgeMs) }?.value
    }

    fun putStarredNodes(data: List<StarredNodeItem>, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            starredNodes = TimedEntry(data)
        }
    }

    fun invalidateStarredNodes() {
        synchronized(lock) {
            starredNodes = null
        }
    }

    fun clear() {
        synchronized(lock) {
            clearInternalLocked()
            cachedEpoch = epochManager.currentEpoch()
        }
    }

    private fun ensureEpochLocked() {
        val current = epochManager.currentEpoch()
        if (cachedEpoch != current) {
            clearInternalLocked()
            cachedEpoch = current
        }
    }

    private fun clearInternalLocked() {
        newsPages.clear()
        recentPages.clear()
        xnaPages.clear()
        specialCarePages.clear()
        starredTopicPages.clear()
        nodesNav = null
        dailyHot = null
        starredNodes = null
    }

    companion object {
        private const val MAX_NEWS_PAGES = 24
        private const val MAX_PAGED_ENTRIES = 10
        const val FEED_TTL_MS = 150_000L // 2.5 minutes
        const val DAILY_HOT_TTL_MS = 10 * 60_000L // 10 minutes
        const val NODES_NAV_TTL_MS = 24 * 60 * 60_000L // 24 hours
    }
}
