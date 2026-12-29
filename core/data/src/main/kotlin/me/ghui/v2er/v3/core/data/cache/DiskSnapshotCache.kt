package me.ghui.v2er.v3.core.data.cache

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.model.DailyHotItem
import me.ghui.v2er.v3.core.model.HomeTab
import me.ghui.v2er.v3.core.model.NewsPage
import me.ghui.v2er.v3.core.model.NodeNavGroup
import me.ghui.v2er.v3.core.model.NodeOption
import me.ghui.v2er.v3.core.model.TopicPage
import java.io.File

/**
 * Lightweight atomic disk snapshot cache backed by kotlinx.serialization JSON files.
 * Provides instant cold-start content before background SWR revalidation completes.
 */
class DiskSnapshotCache(
    private val cacheDir: File,
    private val json: Json,
) {
    @Serializable
    private data class SnapshotEnvelope<T>(
        val savedAtMs: Long,
        val data: T,
    )

    private val rootDir: File by lazy {
        File(cacheDir, SNAPSHOT_DIR).apply { mkdirs() }
    }

    private val topicDir: File by lazy {
        File(rootDir, TOPIC_SUBDIR).apply { mkdirs() }
    }

    suspend fun getNewsPage(tab: HomeTab, maxAgeMs: Long = DEFAULT_DISK_MAX_AGE_MS): NewsPage? =
        readSnapshot(
            file = File(rootDir, "news_${sanitizeKey(tab.tabKey)}.json"),
            dataSerializer = NewsPage.serializer(),
            maxAgeMs = maxAgeMs,
        )

    suspend fun putNewsPage(tab: HomeTab, page: NewsPage) {
        writeSnapshot(
            file = File(rootDir, "news_${sanitizeKey(tab.tabKey)}.json"),
            dataSerializer = NewsPage.serializer(),
            data = page,
        )
    }

    suspend fun getNodesNav(maxAgeMs: Long = NODES_DISK_MAX_AGE_MS): List<NodeNavGroup>? =
        readSnapshot(
            file = File(rootDir, "nodes_nav.json"),
            dataSerializer = ListSerializer(NodeNavGroup.serializer()),
            maxAgeMs = maxAgeMs,
        )

    suspend fun putNodesNav(groups: List<NodeNavGroup>) {
        writeSnapshot(
            file = File(rootDir, "nodes_nav.json"),
            dataSerializer = ListSerializer(NodeNavGroup.serializer()),
            data = groups,
        )
    }

    suspend fun getAllNodes(maxAgeMs: Long = NODES_DISK_MAX_AGE_MS): List<NodeOption>? =
        readSnapshot(
            file = File(rootDir, "all_nodes.json"),
            dataSerializer = ListSerializer(NodeOption.serializer()),
            maxAgeMs = maxAgeMs,
        )

    suspend fun putAllNodes(nodes: List<NodeOption>) {
        writeSnapshot(
            file = File(rootDir, "all_nodes.json"),
            dataSerializer = ListSerializer(NodeOption.serializer()),
            data = nodes,
        )
    }

    suspend fun getDailyHot(maxAgeMs: Long = DEFAULT_DISK_MAX_AGE_MS): List<DailyHotItem>? =
        readSnapshot(
            file = File(rootDir, "daily_hot.json"),
            dataSerializer = ListSerializer(DailyHotItem.serializer()),
            maxAgeMs = maxAgeMs,
        )

    suspend fun putDailyHot(items: List<DailyHotItem>) {
        writeSnapshot(
            file = File(rootDir, "daily_hot.json"),
            dataSerializer = ListSerializer(DailyHotItem.serializer()),
            data = items,
        )
    }

    suspend fun getTopicPage(topicId: String, maxAgeMs: Long = DEFAULT_DISK_MAX_AGE_MS): TopicPage? {
        if (topicId.isBlank()) return null
        return readSnapshot(
            file = File(topicDir, "topic_${sanitizeKey(topicId)}.json"),
            dataSerializer = TopicPage.serializer(),
            maxAgeMs = maxAgeMs,
        )
    }

    suspend fun putTopicPage(topicId: String, page: TopicPage) {
        if (topicId.isBlank()) return
        writeSnapshot(
            file = File(topicDir, "topic_${sanitizeKey(topicId)}.json"),
            dataSerializer = TopicPage.serializer(),
            data = page,
        )
        trimTopicSnapshots()
    }

    suspend fun invalidateTopic(topicId: String) {
        if (topicId.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching { File(topicDir, "topic_${sanitizeKey(topicId)}.json").delete() }
        }
    }

    suspend fun clearSessionSnapshots() {
        withContext(Dispatchers.IO) {
            runCatching {
                rootDir.listFiles()?.forEach { file ->
                    if (file.isFile && file.name.startsWith("news_")) {
                        file.delete()
                    }
                }
                topicDir.listFiles()?.forEach { it.delete() }
            }
        }
    }

    private suspend fun <T> readSnapshot(
        file: File,
        dataSerializer: KSerializer<T>,
        maxAgeMs: Long,
    ): T? = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.isFile) return@withContext null
        runCatching {
            val raw = file.readText()
            if (raw.isBlank()) return@runCatching null
            val envelope = json.decodeFromString(
                SnapshotEnvelope.serializer(dataSerializer),
                raw,
            )
            if (maxAgeMs > 0L && System.currentTimeMillis() - envelope.savedAtMs > maxAgeMs) {
                null
            } else {
                envelope.data
            }
        }.getOrNull()
    }

    private suspend fun <T> writeSnapshot(
        file: File,
        dataSerializer: KSerializer<T>,
        data: T,
    ) = withContext(Dispatchers.IO) {
        runCatching {
            file.parentFile?.mkdirs()
            val payload = json.encodeToString(
                SnapshotEnvelope.serializer(dataSerializer),
                SnapshotEnvelope(savedAtMs = System.currentTimeMillis(), data = data),
            )
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(payload)
            if (!tmp.renameTo(file)) {
                file.writeText(payload)
                tmp.delete()
            }
        }
    }

    private suspend fun trimTopicSnapshots() = withContext(Dispatchers.IO) {
        runCatching {
            val files = topicDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?: return@runCatching
            if (files.size <= MAX_DISK_TOPICS) return@runCatching
            files.sortedByDescending { it.lastModified() }
                .drop(MAX_DISK_TOPICS)
                .forEach { it.delete() }
        }
    }

    private fun sanitizeKey(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_\\-]"), "_")

    companion object {
        private const val SNAPSHOT_DIR = "v2er_snapshots"
        private const val TOPIC_SUBDIR = "topics"
        private const val MAX_DISK_TOPICS = 20
        const val DEFAULT_DISK_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000L
        const val NODES_DISK_MAX_AGE_MS = 24L * 60 * 60 * 1000L
    }
}
