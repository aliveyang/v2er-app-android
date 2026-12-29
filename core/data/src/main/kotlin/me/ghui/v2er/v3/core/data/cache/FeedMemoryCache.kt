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
 * Thread-safe, epoch-aware in-memory cache for feed and discovery pages.
 * Automatically clears when [CacheEpochManager.epoch] advances.
 */
@Singleton
class FeedMemoryCache @Inject constructor(
    private val epochManager: CacheEpochManager,
) {
    private val lock = Any()
    private var cachedEpoch: Long = epochManager.currentEpoch()

    private val newsPages = HashMap<Pair<HomeTab, Int>, NewsPage>()
    private val recentPages = HashMap<Int, NewsPage>()
    private val xnaPages = HashMap<Int, XnaPage>()
    private val specialCarePages = HashMap<Int, NewsPage>()
    private val starredTopicPages = HashMap<Int, NewsPage>()
    private var nodesNav: List<NodeNavGroup>? = null
    private var dailyHot: List<DailyHotItem>? = null
    private var starredNodes: List<StarredNodeItem>? = null

    fun getNewsPage(tab: HomeTab, page: Int): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        newsPages[tab to page]
    }

    fun putNewsPage(tab: HomeTab, page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            newsPages[tab to page] = data
        }
    }

    fun getRecentPage(page: Int): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        recentPages[page]
    }

    fun putRecentPage(page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            recentPages[page] = data
        }
    }

    fun getXnaPage(page: Int): XnaPage? = synchronized(lock) {
        ensureEpochLocked()
        xnaPages[page]
    }

    fun putXnaPage(page: Int, data: XnaPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            xnaPages[page] = data
        }
    }

    fun getNodesNav(): List<NodeNavGroup>? = synchronized(lock) {
        ensureEpochLocked()
        nodesNav
    }

    fun putNodesNav(data: List<NodeNavGroup>, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            nodesNav = data
        }
    }

    fun getDailyHot(): List<DailyHotItem>? = synchronized(lock) {
        ensureEpochLocked()
        dailyHot
    }

    fun putDailyHot(data: List<DailyHotItem>, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            dailyHot = data
        }
    }

    fun getSpecialCare(page: Int): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        specialCarePages[page]
    }

    fun putSpecialCare(page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            specialCarePages[page] = data
        }
    }

    fun getStarredTopics(page: Int): NewsPage? = synchronized(lock) {
        ensureEpochLocked()
        starredTopicPages[page]
    }

    fun putStarredTopics(page: Int, data: NewsPage, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            starredTopicPages[page] = data
        }
    }

    fun getStarredNodes(): List<StarredNodeItem>? = synchronized(lock) {
        ensureEpochLocked()
        starredNodes
    }

    fun putStarredNodes(data: List<StarredNodeItem>, expectedEpoch: Long = epochManager.currentEpoch()) {
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            starredNodes = data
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
}
