package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import me.ghui.v2er.v4.core.forum.SiteId
import javax.inject.Singleton

/**
 * Coordinates the per-site v4 cache stack and exposes write-after-read consistency helpers.
 * Every operation is scoped to a single [SiteId] and never touches other sites.
 */
@Singleton
class MultiSiteCacheCoordinator(
    val epochManager: MultiSiteCacheEpochManager,
    val feedCache: MultiSiteFeedMemoryCache,
    val topicCache: MultiSiteTopicMemoryCache,
    val diskCache: MultiSiteDiskSnapshotCache,
    val deduplicator: MultiSiteInFlightDeduplicator,
) {

    data class TopicReplyEvent(
        val siteId: SiteId,
        val topicId: String,
        val replyDelta: Int,
    )

    private val _topicReplyEvents = MutableSharedFlow<TopicReplyEvent>(
        extraBufferCapacity = 16,
    )
    val topicReplyEvents: SharedFlow<TopicReplyEvent> = _topicReplyEvents.asSharedFlow()

    private val _bookmarkToggleEvents = MutableSharedFlow<SiteId>(
        extraBufferCapacity = 16,
    )
    val bookmarkToggleEvents: SharedFlow<SiteId> = _bookmarkToggleEvents.asSharedFlow()

    /**
     * Called after a site's session identity changes (login/logout/account switch/expiry): advances
     * that site's cache epoch, clears its in-memory caches and drops its session disk snapshots.
     */
    suspend fun onSessionChanged(siteId: SiteId) {
        epochManager.advance(siteId)
        feedCache.invalidateSite(siteId)
        topicCache.invalidateSite(siteId)
        diskCache.clearSessionSnapshots(siteId)
    }

    /**
     * After replying to [topicId]: invalidates the cached topic detail and bumps cached feed cards'
     * reply count so returning to the feed shows up-to-date numbers immediately.
     */
    suspend fun onTopicReplied(siteId: SiteId, topicId: String, replyDelta: Int = 1) {
        topicCache.invalidateTopic(siteId, topicId)
        feedCache.updateTopicReplyCount(siteId, topicId, replyDelta)
        diskCache.invalidateTopic(siteId, topicId)
        _topicReplyEvents.tryEmit(TopicReplyEvent(siteId, topicId, replyDelta))
    }

    suspend fun onBookmarkToggled(siteId: SiteId, topicId: String) {
        feedCache.invalidateBookmarks(siteId)
        topicCache.invalidateTopic(siteId, topicId)
        diskCache.invalidateBookmarks(siteId)
        diskCache.invalidateTopic(siteId, topicId)
        _bookmarkToggleEvents.tryEmit(siteId)
    }

    suspend fun onTopicLiked(siteId: SiteId, topicId: String) {
        topicCache.invalidateTopic(siteId, topicId)
        diskCache.invalidateTopic(siteId, topicId)
    }
}
