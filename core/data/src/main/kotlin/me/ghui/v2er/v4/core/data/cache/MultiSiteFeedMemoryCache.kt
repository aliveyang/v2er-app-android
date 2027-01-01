package me.ghui.v2er.v4.core.data.cache

import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Singleton

/**
 * Thread-safe, per-site partitioned, epoch-aware, LRU-bounded and TTL-aware in-memory cache for
 * feed pages keyed by `(siteId, tabId, pageKey)`.
 */
@Singleton
class MultiSiteFeedMemoryCache(
    private val epochManager: MultiSiteCacheEpochManager,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    private data class TimedEntry(
        val result: PagedResult<TopicCard>,
        val cachedAtMs: Long,
    ) {
        fun isFresh(ttlMs: Long, now: Long): Boolean =
            ttlMs <= 0L || (now >= cachedAtMs && now - cachedAtMs <= ttlMs)
    }

    private class SiteState {
        val lock = Any()
        var cachedEpoch: Long = -1L
        // 插入序 LinkedHashMap：仅在 fresh 命中或 put 时手动提权 MRU，
        // 避免 getFresh 读到已过期条目时反而把过期项提升为 MRU 而淘汰新鲜项。
        val entries = LinkedHashMap<Pair<String, String>, TimedEntry>(16, 0.75f, false)
    }

    private val siteStates = ConcurrentHashMap<String, SiteState>()

    fun getFresh(
        siteId: SiteId,
        tabId: String,
        pageKey: String,
        maxAgeMs: Long = FEED_TTL_MS,
    ): PagedResult<TopicCard>? {
        val state = stateFor(siteId)
        return synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            val key = tabId to pageKey
            val entry = state.entries[key] ?: return@synchronized null
            val now = clock()
            if (!entry.isFresh(maxAgeMs, now)) return@synchronized null
            // Fresh hit -> promote to MRU tail.
            state.entries.remove(key)
            state.entries[key] = entry
            entry.result
        }
    }

    fun getStale(
        siteId: SiteId,
        tabId: String,
        pageKey: String,
    ): PagedResult<TopicCard>? {
        val state = stateFor(siteId)
        return synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            state.entries[tabId to pageKey]?.result
        }
    }

    fun put(
        siteId: SiteId,
        tabId: String,
        pageKey: String,
        result: PagedResult<TopicCard>,
        expectedEpoch: Long = epochManager.currentEpoch(siteId),
    ) {
        val state = stateFor(siteId)
        synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            if (expectedEpoch != state.cachedEpoch) return
            val key = tabId to pageKey
            state.entries.remove(key)
            state.entries[key] = TimedEntry(result, clock())
            while (state.entries.size > MAX_ENTRIES_PER_SITE) {
                val eldestKey = state.entries.keys.firstOrNull() ?: break
                state.entries.remove(eldestKey)
            }
        }
    }

    fun invalidateSite(siteId: SiteId) {
        siteStates[siteId.value]?.let { state ->
            synchronized(state.lock) {
                state.entries.clear()
                state.cachedEpoch = epochManager.currentEpoch(siteId)
            }
        }
    }

    fun invalidateBookmarks(siteId: SiteId) {
        val state = siteStates[siteId.value] ?: return
        synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            val iterator = state.entries.keys.iterator()
            while (iterator.hasNext()) {
                val (tabId, _) = iterator.next()
                if (isBookmarkTab(tabId)) iterator.remove()
            }
        }
    }

    /**
     * Applies [delta] to the reply count of [topicId] across every cached feed page of [siteId].
     * Returns the number of cards updated.
     */
    fun updateTopicReplyCount(siteId: SiteId, topicId: String, delta: Int): Int {
        val state = siteStates[siteId.value] ?: return 0
        synchronized(state.lock) {
            ensureEpochLocked(siteId, state)
            var updated = 0
            for (entry in state.entries.entries) {
                val old = entry.value
                var changed = false
                val newItems = old.result.items.map { card ->
                    if (card.id == topicId) {
                        changed = true
                        card.copy(replyCount = (card.replyCount + delta).coerceAtLeast(0))
                    } else {
                        card
                    }
                }
                if (changed) {
                    entry.setValue(old.copy(result = old.result.copy(items = newItems)))
                    updated += 1
                }
            }
            return updated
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
            state.entries.clear()
            state.cachedEpoch = current
        }
    }

    private fun isBookmarkTab(tabId: String): Boolean {
        val normalized = tabId.trim().lowercase()
        return normalized.contains("bookmark") || normalized.contains("starred")
    }

    companion object {
        const val MAX_ENTRIES_PER_SITE = 24
        const val FEED_TTL_MS = 150_000L
    }
}
