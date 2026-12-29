package me.ghui.v2er.v3.core.data.repository

import kotlinx.coroutines.CancellationException
import me.ghui.v2er.v3.core.data.cache.CacheEpochManager
import me.ghui.v2er.v3.core.data.cache.DiskSnapshotCache
import me.ghui.v2er.v3.core.data.cache.FeedMemoryCache
import me.ghui.v2er.v3.core.data.cache.InFlightRequestDeduplicator
import me.ghui.v2er.v3.core.model.NodeDetail
import me.ghui.v2er.v3.core.model.NodeOption
import me.ghui.v2er.v3.core.model.NodeTopicPage
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import javax.inject.Inject
import javax.inject.Singleton

interface NodeRepository {
    suspend fun getNodeDetail(nodeName: String, forceRefresh: Boolean = false): NodeDetail
    suspend fun getNodeTopics(nodeName: String, page: Int = 1, forceRefresh: Boolean = false): NodeTopicPage
    suspend fun getAllNodes(forceRefresh: Boolean = false): List<NodeOption>
    suspend fun starNode(url: String, referer: String = ""): Boolean
    suspend fun ignoreNode(nodeId: String, once: String, nodeName: String = ""): NodeTopicPage
    suspend fun unignoreNode(nodeId: String, once: String, nodeName: String = ""): NodeTopicPage
}

@Singleton
class DefaultNodeRepository @Inject constructor(
    private val htmlService: V2exHtmlService,
    private val jsonService: V2exJsonService,
    private val diskSnapshotCache: DiskSnapshotCache,
    private val deduplicator: InFlightRequestDeduplicator,
    private val feedMemoryCache: FeedMemoryCache,
    private val cacheEpochManager: CacheEpochManager,
) : NodeRepository {

    private data class TimedEntry<T>(
        val value: T,
        val cachedAtMs: Long = System.currentTimeMillis(),
    ) {
        fun isFresh(ttlMs: Long): Boolean = (System.currentTimeMillis() - cachedAtMs) <= ttlMs
    }

    private val lock = Any()
    private var cachedEpoch: Long = cacheEpochManager.currentEpoch()
    private var allNodesCache: TimedEntry<List<NodeOption>>? = null
    private val nodeDetailCache = object : LinkedHashMap<String, TimedEntry<NodeDetail>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TimedEntry<NodeDetail>>?): Boolean =
            size > MAX_CACHED_NODES
    }
    private val nodeFirstPageCache = object : LinkedHashMap<String, TimedEntry<NodeTopicPage>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TimedEntry<NodeTopicPage>>?): Boolean =
            size > MAX_CACHED_NODES
    }

    override suspend fun getNodeDetail(nodeName: String, forceRefresh: Boolean): NodeDetail {
        val key = nodeName.trim().lowercase()
        if (!forceRefresh && key.isNotEmpty()) {
            synchronized(lock) {
                ensureEpochLocked()
                nodeDetailCache[key]?.takeIf { it.isFresh(NODE_TTL_MS) }?.let { return it.value }
            }
        }
        val epoch = cacheEpochManager.currentEpoch()
        val detail = if (jsonService.hasApiV2Token()) {
            try {
                jsonService.fetchNodeV2(nodeName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                jsonService.fetchNodeDetail(nodeName)
            }
        } else {
            jsonService.fetchNodeDetail(nodeName)
        }
        if (key.isNotEmpty() && epoch == cacheEpochManager.currentEpoch()) {
            synchronized(lock) {
                ensureEpochLocked()
                nodeDetailCache[key] = TimedEntry(detail)
            }
        }
        return detail
    }

    override suspend fun getNodeTopics(
        nodeName: String,
        page: Int,
        forceRefresh: Boolean,
    ): NodeTopicPage {
        val safePage = page.coerceAtLeast(1)
        val key = nodeName.trim().lowercase()
        if (!forceRefresh && safePage == 1 && key.isNotEmpty()) {
            synchronized(lock) {
                ensureEpochLocked()
                nodeFirstPageCache[key]?.takeIf { it.isFresh(NODE_TTL_MS) }?.let { return it.value }
            }
        }
        val epoch = cacheEpochManager.currentEpoch()
        // HTML is primary so node star/ignore metadata (`once`, `favoriteUrl`, `nodeId`) is present.
        val result = try {
            htmlService.fetchNodeTopics(nodeName, safePage)
        } catch (e: CancellationException) {
            throw e
        } catch (htmlError: Exception) {
            if (jsonService.hasApiV2Token()) {
                val items = jsonService.fetchNodeTopicsV2(nodeName, safePage)
                NodeTopicPage(
                    nodeName = nodeName,
                    items = items,
                    page = safePage,
                    hasMore = items.size >= 20,
                )
            } else {
                throw htmlError
            }
        }
        if (safePage == 1 && key.isNotEmpty() && epoch == cacheEpochManager.currentEpoch()) {
            synchronized(lock) {
                ensureEpochLocked()
                nodeFirstPageCache[key] = TimedEntry(result)
            }
        }
        return result
    }

    override suspend fun getAllNodes(forceRefresh: Boolean): List<NodeOption> {
        if (!forceRefresh) {
            synchronized(lock) {
                ensureEpochLocked()
                allNodesCache?.takeIf { it.isFresh(ALL_NODES_TTL_MS) }?.let { return it.value }
            }
            diskSnapshotCache.getAllNodes(ALL_NODES_TTL_MS)?.let { disk ->
                synchronized(lock) {
                    ensureEpochLocked()
                    allNodesCache = TimedEntry(disk)
                }
                return disk
            }
        }
        return deduplicator.execute("all_nodes:$forceRefresh") {
            val epoch = cacheEpochManager.currentEpoch()
            val result = jsonService.fetchAllNodeOptions()
            if (epoch == cacheEpochManager.currentEpoch()) {
                synchronized(lock) {
                    ensureEpochLocked()
                    allNodesCache = TimedEntry(result)
                }
                diskSnapshotCache.putAllNodes(result)
            }
            result
        }
    }

    override suspend fun starNode(url: String, referer: String): Boolean {
        val ok = htmlService.starNode(favoritePathOrUrl = url)
        invalidateNodeByReferer(referer)
        feedMemoryCache.invalidateStarredNodes()
        return ok
    }

    override suspend fun ignoreNode(
        nodeId: String,
        once: String,
        nodeName: String,
    ): NodeTopicPage {
        val result = htmlService.ignoreNode(nodeId = nodeId, once = once, nodeName = nodeName)
        invalidateNode(nodeName)
        return result
    }

    override suspend fun unignoreNode(
        nodeId: String,
        once: String,
        nodeName: String,
    ): NodeTopicPage {
        val result = htmlService.unignoreNode(nodeId = nodeId, once = once, nodeName = nodeName)
        invalidateNode(nodeName)
        return result
    }

    private fun invalidateNode(nodeName: String) {
        val key = nodeName.trim().lowercase()
        if (key.isEmpty()) return
        synchronized(lock) {
            nodeDetailCache.remove(key)
            nodeFirstPageCache.remove(key)
        }
    }

    private fun invalidateNodeByReferer(referer: String) {
        val marker = "/go/"
        val idx = referer.indexOf(marker)
        if (idx < 0) return
        val name = referer.substring(idx + marker.length)
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore('/')
        invalidateNode(name)
    }

    private fun ensureEpochLocked() {
        val current = cacheEpochManager.currentEpoch()
        if (cachedEpoch != current) {
            allNodesCache = null
            nodeDetailCache.clear()
            nodeFirstPageCache.clear()
            cachedEpoch = current
        }
    }

    private companion object {
        const val MAX_CACHED_NODES = 30
        const val NODE_TTL_MS = 2 * 60_000L
        const val ALL_NODES_TTL_MS = 24 * 60 * 60_000L
    }
}
