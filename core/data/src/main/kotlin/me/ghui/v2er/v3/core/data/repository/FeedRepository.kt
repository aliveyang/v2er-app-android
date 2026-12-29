package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.data.cache.DiskSnapshotCache
import me.ghui.v2er.v3.core.data.cache.FeedMemoryCache
import me.ghui.v2er.v3.core.data.cache.InFlightRequestDeduplicator
import me.ghui.v2er.v3.core.data.preferences.HistoryDataStore
import me.ghui.v2er.v3.core.model.DailyHotItem
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.StarredNodeItem
import me.ghui.v2er.v3.core.model.VshareVersionInfo
import me.ghui.v2er.v3.core.model.XnaPage
import me.ghui.v2er.v3.core.network.thirdparty.VshareService
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import javax.inject.Inject
import javax.inject.Singleton

interface FeedRepository {
    val readTopicIds: Flow<Set<String>> get() = emptyFlow()

    suspend fun getCachedNewsPage(tab: HomeTab): NewsPage? = null
    suspend fun getNewsPage(tab: HomeTab, page: Int = 1, forceRefresh: Boolean = false): NewsPage
    suspend fun getRecentPage(page: Int = 1, forceRefresh: Boolean = false): NewsPage
    suspend fun getXnaPage(page: Int = 1, forceRefresh: Boolean = false): XnaPage
    suspend fun getNodesNav(forceRefresh: Boolean = false): List<NodeNavGroup>
    suspend fun getDailyHot(forceRefresh: Boolean = false): List<DailyHotItem>
    suspend fun getSpecialCare(page: Int = 1, forceRefresh: Boolean = false): NewsPage
    suspend fun getStarredTopics(page: Int = 1, forceRefresh: Boolean = false): NewsPage
    suspend fun getStarredNodes(forceRefresh: Boolean = false): List<StarredNodeItem>
    suspend fun getVshareVersion(): VshareVersionInfo
    fun clearCache()
}

@Singleton
class DefaultFeedRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
    private val vshareService: VshareService,
    private val feedMemoryCache: FeedMemoryCache,
    private val diskSnapshotCache: DiskSnapshotCache,
    private val deduplicator: InFlightRequestDeduplicator,
    private val cacheEpochManager: CacheEpochManager,
    private val notificationRepository: NotificationRepository,
    private val historyDataStore: HistoryDataStore,
) : FeedRepository {

    override val readTopicIds: Flow<Set<String>> = historyDataStore.readTopicIds

    override suspend fun getCachedNewsPage(tab: HomeTab): NewsPage? {
        feedMemoryCache.getNewsPageStale(tab, page = 1)?.let { return it }
        return diskSnapshotCache.getNewsPage(tab)
    }

    override suspend fun getNewsPage(
        tab: HomeTab,
        page: Int,
        forceRefresh: Boolean,
    ): NewsPage {
        val safePage = page.coerceAtLeast(1)
        if (!forceRefresh) {
            feedMemoryCache.getNewsPage(tab, safePage)?.let { return it }
        }
        val key = "news:${tab.tabKey}:$safePage:$forceRefresh"
        return deduplicator.execute(key) {
            val epoch = cacheEpochManager.currentEpoch()
            val result = if (safePage <= 1) {
                htmlService.fetchHomeNews(tab)
            } else {
                htmlService.fetchRecentNews(safePage)
            }
            feedMemoryCache.putNewsPage(tab, safePage, result, epoch)
            if (safePage <= 1 && epoch == cacheEpochManager.currentEpoch()) {
                diskSnapshotCache.putNewsPage(tab, result)
            }
            if (result.unreadCount >= 0) {
                notificationRepository.updateUnreadCount(result.unreadCount)
            }
            result
        }
    }

    override suspend fun getRecentPage(page: Int, forceRefresh: Boolean): NewsPage {
        val safePage = page.coerceAtLeast(1)
        if (!forceRefresh) {
            feedMemoryCache.getRecentPage(safePage)?.let { return it }
        }
        val epoch = cacheEpochManager.currentEpoch()
        val result = htmlService.fetchRecentNews(safePage)
        feedMemoryCache.putRecentPage(safePage, result, epoch)
        if (result.unreadCount >= 0) {
            notificationRepository.updateUnreadCount(result.unreadCount)
        }
        return result
    }

    override suspend fun getXnaPage(page: Int, forceRefresh: Boolean): XnaPage {
        val safePage = page.coerceAtLeast(1)
        if (!forceRefresh) {
            feedMemoryCache.getXnaPage(safePage)?.let { return it }
        }
        val epoch = cacheEpochManager.currentEpoch()
        val result = htmlService.fetchXna(safePage)
        feedMemoryCache.putXnaPage(safePage, result, epoch)
        return result
    }

    override suspend fun getNodesNav(forceRefresh: Boolean): List<NodeNavGroup> {
        if (!forceRefresh) {
            feedMemoryCache.getNodesNav()?.let { return it }
            diskSnapshotCache.getNodesNav()?.let { disk ->
                feedMemoryCache.putNodesNav(disk)
                return disk
            }
        }
        return deduplicator.execute("nodes_nav:$forceRefresh") {
            val epoch = cacheEpochManager.currentEpoch()
            val result = htmlService.fetchNodeNav()
            feedMemoryCache.putNodesNav(result, epoch)
            if (epoch == cacheEpochManager.currentEpoch()) {
                diskSnapshotCache.putNodesNav(result)
            }
            result
        }
    }

    override suspend fun getDailyHot(forceRefresh: Boolean): List<DailyHotItem> {
        if (!forceRefresh) {
            feedMemoryCache.getDailyHot()?.let { return it }
            diskSnapshotCache.getDailyHot(maxAgeMs = FeedMemoryCache.DAILY_HOT_TTL_MS)?.let { disk ->
                feedMemoryCache.putDailyHot(disk)
                return disk
            }
        }
        return deduplicator.execute("daily_hot:$forceRefresh") {
            val epoch = cacheEpochManager.currentEpoch()
            val result = jsonService.fetchDailyHot()
            feedMemoryCache.putDailyHot(result, epoch)
            if (epoch == cacheEpochManager.currentEpoch()) {
                diskSnapshotCache.putDailyHot(result)
            }
            result
        }
    }

    override suspend fun getSpecialCare(page: Int, forceRefresh: Boolean): NewsPage {
        val safePage = page.coerceAtLeast(1)
        if (!forceRefresh) {
            feedMemoryCache.getSpecialCare(safePage)?.let { return it }
        }
        val epoch = cacheEpochManager.currentEpoch()
        val result = htmlService.fetchFollowingTopics(safePage)
        feedMemoryCache.putSpecialCare(safePage, result, epoch)
        return result
    }

    override suspend fun getStarredTopics(page: Int, forceRefresh: Boolean): NewsPage {
        val safePage = page.coerceAtLeast(1)
        if (!forceRefresh) {
            feedMemoryCache.getStarredTopics(safePage)?.let { return it }
        }
        val epoch = cacheEpochManager.currentEpoch()
        val result = htmlService.fetchStarredTopics(safePage)
        feedMemoryCache.putStarredTopics(safePage, result, epoch)
        return result
    }

    override suspend fun getStarredNodes(forceRefresh: Boolean): List<StarredNodeItem> {
        if (!forceRefresh) {
            feedMemoryCache.getStarredNodes()?.let { return it }
        }
        val epoch = cacheEpochManager.currentEpoch()
        val result = htmlService.fetchStarredNodes()
        feedMemoryCache.putStarredNodes(result, epoch)
        return result
    }

    override suspend fun getVshareVersion(): VshareVersionInfo = vshareService.fetchVersionInfo()

    override fun clearCache() {
        feedMemoryCache.clear()
    }
}
