package me.ghui.v2er.v4.core.data.cache

import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Singleton

/**
 * Thread-safe, per-site partitioned, epoch-aware, LRU-bounded and TTL-aware in-memory cache for
 * topic detail pages keyed by `(siteId, topicId)`.
 */
@Singleton
class MultiSiteTopicMemoryCache(
    private val epochManager: MultiSiteCacheEpochManager,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private data class TimedEntry(
        val page: TopicDetailPage,
        val cachedAtMs: Long,
    ) {
        fun isFresh(ttlMs: Long, now: Long): Boolean =
            ttlMs <= 0L || (now >= cachedAtMs && now - cachedAtMs <= ttlMs)
    }

    private class SiteState {
        val lock = Any()
        var cachedEpoch: Long = -1L
        val topics = LinkedHashMap<String, TimedEntry>(16, 0.75f, false)
    }

    private val siteStates = ConcurrentHashMap<String, SiteState>()

    fun getFresh(
        siteId: SiteId,
        topicId: String,
        maxAgeMs: Long = TOPIC_TTL_MS,
    ): TopicDetailPage? {
        if (topicId.isBlank()) return null
        val state = stateFor(siteId)
        return synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            val entry = state.topics[topicId] ?: return@synchronized null
            val now = clock()
            if (!entry.isFresh(maxAgeMs, now)) return@synchronized null
            state.topics.remove(topicId)
            state.topics[topicId] = entry
            entry.page
        }
    }

    fun getStale(siteId: SiteId, topicId: String): TopicDetailPage? {
        if (topicId.isBlank()) return null
        val state = stateFor(siteId)
        return synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            state.topics[topicId]?.page
        }
    }

    fun put(
        siteId: SiteId,
        topicId: String,
        page: TopicDetailPage,
        expectedEpoch: Long = epochManager.currentEpoch(siteId),
    ) {
        if (topicId.isBlank()) return
        val state = stateFor(siteId)
        synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            if (expectedEpoch != state.cachedEpoch) return
            state.topics.remove(topicId)
            state.topics[topicId] = TimedEntry(page, clock())
            while (state.topics.size > MAX_TOPICS_PER_SITE) {
                val eldestKey = state.topics.keys.firstOrNull() ?: break
                state.topics.remove(eldestKey)
            }
        }
    }

    fun invalidateTopic(siteId: SiteId, topicId: String) {
        if (topicId.isBlank()) return
        val state = siteStates[siteId.value] ?: return
        synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            state.topics.remove(topicId)
        }
    }

    fun invalidateSite(siteId: SiteId) {
        siteStates[siteId.value]?.let { state ->
            synchronized(state.lock) {
                state.topics.clear()
                state.cachedEpoch = epochManager.currentEpoch(siteId)
            }
        }
    }

    fun clear() {
        siteStates.clear()
    }

    private fun stateFor(siteId: SiteId): SiteState =
        siteStates.getOrPut(siteId.value) { SiteState() }

    private fun ensureEpochLocked(siteId: SiteId, state: SiteState) {
        val current = epochManager.currentEpoch(siteId)
        if (state.cachedEpoch != current) {
            state.topics.clear()
            state.cachedEpoch = current
        }
    }

    companion object {
        const val MAX_TOPICS_PER_SITE = 50
        const val TOPIC_TTL_MS = 90_000L
    }
}
