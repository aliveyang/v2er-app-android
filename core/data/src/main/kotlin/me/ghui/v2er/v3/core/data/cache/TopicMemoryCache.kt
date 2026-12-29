package me.ghui.v2er.v3.core.data.cache

import me.ghui.v2er.v3.core.model.TopicPage
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thread-safe, epoch-aware, LRU-bounded in-memory cache for topic pages.
 * Automatically clears when [CacheEpochManager.epoch] advances and supports per-topic invalidation.
 */
@Singleton
class TopicMemoryCache @Inject constructor(
    private val epochManager: CacheEpochManager,
) {
    private val lock = Any()
    private var cachedEpoch: Long = epochManager.currentEpoch()

    // LRU map: topicId -> (page -> TopicPage)
    private val topics = object : LinkedHashMap<String, MutableMap<Int, TopicPage>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, MutableMap<Int, TopicPage>>?): Boolean =
            size > MAX_CACHED_TOPICS
    }

    fun get(topicId: String, page: Int = 1): TopicPage? = synchronized(lock) {
        ensureEpochLocked()
        topics[topicId]?.get(page)
    }

    fun put(
        topicId: String,
        page: Int,
        topicPage: TopicPage,
        expectedEpoch: Long = epochManager.currentEpoch(),
    ) {
        if (topicId.isBlank()) return
        synchronized(lock) {
            if (expectedEpoch != epochManager.currentEpoch()) return
            ensureEpochLocked()
            val pages = topics.getOrPut(topicId) { HashMap() }
            pages[page] = topicPage
        }
    }

    fun invalidate(topicId: String) {
        if (topicId.isBlank()) return
        synchronized(lock) {
            ensureEpochLocked()
            topics.remove(topicId)
        }
    }

    fun clear() {
        synchronized(lock) {
            topics.clear()
            cachedEpoch = epochManager.currentEpoch()
        }
    }

    private fun ensureEpochLocked() {
        val current = epochManager.currentEpoch()
        if (cachedEpoch != current) {
            topics.clear()
            cachedEpoch = current
        }
    }

    companion object {
        const val MAX_CACHED_TOPICS = 50
    }
}
