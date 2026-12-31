package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Atomic disk snapshot cache partitioned per [SiteId] under `cacheDir/v4_snapshots/${siteId}/`.
 *
 * Layout per site:
 * - `feed_*.json` — home feed snapshots
 * - `boards_nav.json` — public board/category navigation snapshot (retained across sessions)
 * - `topics/topic_*.json` — topic detail snapshots, capped at [MAX_TOPICS_PER_SITE] per site
 *
 * Writes always go through a `.tmp` file followed by an atomic move with a safe fallback.
 */
class MultiSiteDiskSnapshotCache(
    private val cacheDir: File,
    private val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {

    @Serializable
    private data class SnapshotEnvelope<T>(
        val savedAtMs: Long,
        val data: T,
    )

    private val rootDir: File by lazy {
        File(cacheDir, SNAPSHOT_DIR).apply { mkdirs() }
    }

    private val siteMutexes = ConcurrentHashMap<String, Mutex>()

    private fun siteMutex(siteId: SiteId): Mutex =
        siteMutexes.computeIfAbsent(siteId.value) { Mutex() }

    fun siteDir(siteId: SiteId): File =
        File(rootDir, safeSegment(siteId.value)).apply { mkdirs() }

    private fun topicsDir(siteId: SiteId): File =
        File(siteDir(siteId), TOPIC_SUBDIR).apply { mkdirs() }

    suspend fun getFeed(
        siteId: SiteId,
        tabId: String,
        pageKey: String = DEFAULT_PAGE_KEY,
        maxAgeMs: Long = DEFAULT_DISK_MAX_AGE_MS,
    ): PagedResult<TopicCard>? = readSnapshot(
        file = feedFile(siteId, tabId, pageKey),
        dataSerializer = PagedResult.serializer(TopicCard.serializer()),
        maxAgeMs = maxAgeMs,
    )

    suspend fun putFeed(
        siteId: SiteId,
        tabId: String,
        pageKey: String = DEFAULT_PAGE_KEY,
        result: PagedResult<TopicCard>,
        expectedEpoch: Long? = null,
        epochManager: MultiSiteCacheEpochManager? = null,
    ) {
        siteMutex(siteId).withLock {
            if (expectedEpoch != null &&
                epochManager != null &&
                expectedEpoch != epochManager.currentEpoch(siteId)
            ) {
                return@withLock
            }
            writeSnapshot(
                file = feedFile(siteId, tabId, pageKey),
                dataSerializer = PagedResult.serializer(TopicCard.serializer()),
                data = result,
            )
        }
    }

    suspend fun getBoardGroups(
        siteId: SiteId,
        maxAgeMs: Long = NAVIGATION_DISK_MAX_AGE_MS,
    ): List<BoardGroup>? = readSnapshot(
        file = navigationFile(siteId),
        dataSerializer = ListSerializer(BoardGroup.serializer()),
        maxAgeMs = maxAgeMs,
    )

    suspend fun putBoardGroups(siteId: SiteId, groups: List<BoardGroup>) {
        writeSnapshot(
            file = navigationFile(siteId),
            dataSerializer = ListSerializer(BoardGroup.serializer()),
            data = groups,
        )
    }

    suspend fun getTopic(
        siteId: SiteId,
        topicId: String,
        maxAgeMs: Long = DEFAULT_DISK_MAX_AGE_MS,
    ): TopicDetailPage? {
        if (topicId.isBlank()) return null
        return readSnapshot(
            file = topicFile(siteId, topicId),
            dataSerializer = TopicDetailPage.serializer(),
            maxAgeMs = maxAgeMs,
        )
    }

    suspend fun putTopic(
        siteId: SiteId,
        topicId: String,
        page: TopicDetailPage,
        expectedEpoch: Long? = null,
        epochManager: MultiSiteCacheEpochManager? = null,
    ) {
        if (topicId.isBlank()) return
        siteMutex(siteId).withLock {
            if (expectedEpoch != null &&
                epochManager != null &&
                expectedEpoch != epochManager.currentEpoch(siteId)
            ) {
                return@withLock
            }
            writeSnapshot(
                file = topicFile(siteId, topicId),
                dataSerializer = TopicDetailPage.serializer(),
                data = page,
            )
            trimTopicSnapshots(siteId)
        }
    }

    suspend fun invalidateTopic(siteId: SiteId, topicId: String) {
        if (topicId.isBlank()) return
        withContext(Dispatchers.IO) {
            runCatching { topicFile(siteId, topicId).delete() }
        }
    }

    /**
     * Clears session-scoped snapshots (feed snapshots and topic snapshots) for [siteId] only,
     * while retaining the public board/category navigation snapshot and other sites untouched.
     */
    suspend fun clearSessionSnapshots(siteId: SiteId) {
        siteMutex(siteId).withLock {
            withContext(Dispatchers.IO) {
                runCatching {
                    val dir = siteDir(siteId)
                    dir.listFiles()?.forEach { file ->
                        if (file.isFile && file.name.startsWith(FEED_PREFIX)) {
                            file.delete()
                        }
                    }
                    topicsDir(siteId).listFiles()?.forEach { it.delete() }
                }
            }
        }
    }

    private fun feedFile(siteId: SiteId, tabId: String, pageKey: String): File =
        File(siteDir(siteId), "$FEED_PREFIX${fileSafeKey(tabId)}_${fileSafeKey(pageKey)}.json")

    private fun navigationFile(siteId: SiteId): File =
        File(siteDir(siteId), NAVIGATION_FILE_NAME)

    private fun topicFile(siteId: SiteId, topicId: String): File =
        File(topicsDir(siteId), "$TOPIC_PREFIX${fileSafeKey(topicId)}.json")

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
            if (maxAgeMs > 0L && clock() - envelope.savedAtMs > maxAgeMs) {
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
                SnapshotEnvelope(savedAtMs = clock(), data = data),
            )
            val tmp = File(file.parentFile, "${file.name}.${UUID.randomUUID()}$TMP_SUFFIX")
            try {
                tmp.writeText(payload)
                val moved = moveAtomically(tmp, file)
                if (!moved) {
                    file.writeText(payload)
                }
                runCatching { file.setLastModified(clock()) }
            } finally {
                if (tmp.exists()) {
                    runCatching { tmp.delete() }
                }
            }
        }
    }

    private fun moveAtomically(source: File, target: File): Boolean {
        return try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
            true
        } catch (_: AtomicMoveNotSupportedException) {
            moveReplacing(source, target)
        } catch (_: Exception) {
            moveReplacing(source, target)
        }
    }

    private fun moveReplacing(source: File, target: File): Boolean =
        runCatching {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
            true
        }.getOrDefault(false)

    private suspend fun trimTopicSnapshots(siteId: SiteId) = withContext(Dispatchers.IO) {
        runCatching {
            val files = topicsDir(siteId).listFiles { f ->
                f.isFile && f.name.startsWith(TOPIC_PREFIX) && f.name.endsWith(".json")
            } ?: return@runCatching
            if (files.size <= MAX_TOPICS_PER_SITE) return@runCatching
            files.sortedWith(
                compareByDescending<File> { it.lastModified() }.thenBy { it.name },
            )
                .drop(MAX_TOPICS_PER_SITE)
                .forEach { it.delete() }
        }
    }

    private fun safeSegment(raw: String): String = raw.replace(Regex("[^A-Za-z0-9_\\-]"), "_")

    private fun fileSafeKey(raw: String): String =
        "${safeSegment(raw)}_${Integer.toHexString(raw.hashCode())}"

    companion object {
        const val SNAPSHOT_DIR = "v4_snapshots"
        const val TOPIC_SUBDIR = "topics"
        const val FEED_PREFIX = "feed_"
        const val TOPIC_PREFIX = "topic_"
        const val NAVIGATION_FILE_NAME = "boards_nav.json"
        const val TMP_SUFFIX = ".tmp"
        const val DEFAULT_PAGE_KEY = "1"
        const val MAX_TOPICS_PER_SITE = 20
        const val DEFAULT_DISK_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000L
        const val NAVIGATION_DISK_MAX_AGE_MS = 24L * 60 * 60 * 1000L
    }
}
