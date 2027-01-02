package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Atomic disk snapshot cache partitioned per [SiteId] under `cacheDir/v4_snapshots_v2/${siteDir}/`.
 *
 * Layout per site:
 * - `feed_*.json` — home feed snapshots
 * - `boards_nav.json` — public board/category navigation snapshot (retained across sessions)
 * - `topics/topic_*.json` — topic detail snapshots, capped at [MAX_TOPICS_PER_SITE] per site
 *
 * Writes serialize outside the per-site mutex and always go through a `.tmp` file followed by an
 * atomic move with a safe fallback.
 */
@OptIn(ExperimentalSerializationApi::class)
class MultiSiteDiskSnapshotCache(
    private val cacheDir: File,
    json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = false
    },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    // 统一省略默认值字段，结合 ContentBlock 短 @SerialName 显著压缩磁盘体积与编解码耗时。
    private val snapshotJson: Json = Json(json) {
        ignoreUnknownKeys = true
        encodeDefaults = false
    }

    @Serializable
    private data class SnapshotEnvelope<T>(
        val savedAtMs: Long,
        val data: T,
    )

    private val rootDir: File by lazy {
        File(cacheDir, SNAPSHOT_DIR).apply { mkdirs() }
    }

    private val siteMutexes = ConcurrentHashMap<String, Mutex>()
    private val siteWriteGenerations = ConcurrentHashMap<String, AtomicLong>()
    private val createdDirs = ConcurrentHashMap.newKeySet<String>()
    private val topicWriteSeq = AtomicLong(0L)
    // Per-site in-memory index: topic file name -> (savedAtMs, monotonicWriteSeq), guarded by siteMutex.
    private val topicIndexBySite = ConcurrentHashMap<String, LinkedHashMap<String, Pair<Long, Long>>>()

    private fun siteMutex(siteId: SiteId): Mutex =
        siteMutexes.computeIfAbsent(siteId.value) { Mutex() }

    private fun siteWriteGeneration(siteId: SiteId): AtomicLong =
        siteWriteGenerations.computeIfAbsent(siteId.value) { AtomicLong(0L) }

    fun siteDir(siteId: SiteId): File {
        val dir = File(rootDir, siteDirectorySegment(siteId.value))
        ensureDir(dir)
        return dir
    }

    private fun topicsDir(siteId: SiteId): File {
        val dir = File(siteDir(siteId), TOPIC_SUBDIR)
        ensureDir(dir)
        return dir
    }

    private fun ensureDir(dir: File) {
        val path = dir.path
        if (createdDirs.contains(path) && dir.isDirectory) return
        if (dir.mkdirs() || dir.isDirectory) {
            createdDirs.add(path)
        }
    }

    suspend fun getFeed(
        siteId: SiteId,
        tabId: String,
        pageKey: String = DEFAULT_PAGE_KEY,
        maxAgeMs: Long = DEFAULT_DISK_MAX_AGE_MS,
    ): PagedResult<TopicCard>? = readSnapshot(
        siteId = siteId,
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
        val savedAt = clock()
        val encoded = encodeSnapshotBytes(
            dataSerializer = PagedResult.serializer(TopicCard.serializer()),
            savedAtMs = savedAt,
            data = result,
        ) ?: return
        siteMutex(siteId).withLock {
            if (expectedEpoch != null &&
                epochManager != null &&
                expectedEpoch != epochManager.currentEpoch(siteId)
            ) {
                return@withLock
            }
            val file = feedFile(siteId, tabId, pageKey)
            writeSnapshotBytes(
                siteId = siteId,
                file = file,
                bytes = encoded,
                savedAtMs = savedAt,
            )
            trimFeedsLocked(siteId)
        }
    }

    suspend fun getBoardGroups(
        siteId: SiteId,
        maxAgeMs: Long = NAVIGATION_DISK_MAX_AGE_MS,
    ): List<BoardGroup>? = readSnapshot(
        siteId = siteId,
        file = navigationFile(siteId),
        dataSerializer = ListSerializer(BoardGroup.serializer()),
        maxAgeMs = maxAgeMs,
    )

    suspend fun putBoardGroups(siteId: SiteId, groups: List<BoardGroup>) {
        val savedAt = clock()
        val encoded = encodeSnapshotBytes(
            dataSerializer = ListSerializer(BoardGroup.serializer()),
            savedAtMs = savedAt,
            data = groups,
        ) ?: return
        siteMutex(siteId).withLock {
            writeSnapshotBytes(
                siteId = siteId,
                file = navigationFile(siteId),
                bytes = encoded,
                savedAtMs = savedAt,
            )
        }
    }

    suspend fun getTopic(
        siteId: SiteId,
        topicId: String,
        maxAgeMs: Long = DEFAULT_DISK_MAX_AGE_MS,
    ): TopicDetailPage? {
        if (topicId.isBlank()) return null
        return readSnapshot(
            siteId = siteId,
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
        val savedAt = clock()
        val encoded = encodeSnapshotBytes(
            dataSerializer = TopicDetailPage.serializer(),
            savedAtMs = savedAt,
            data = page,
        ) ?: return
        siteMutex(siteId).withLock {
            if (expectedEpoch != null &&
                epochManager != null &&
                expectedEpoch != epochManager.currentEpoch(siteId)
            ) {
                return@withLock
            }
            val file = topicFile(siteId, topicId)
            writeSnapshotBytes(
                siteId = siteId,
                file = file,
                bytes = encoded,
                savedAtMs = savedAt,
            )
            recordTopicAndTrimLocked(siteId, file.name, savedAt)
        }
    }

    suspend fun invalidateTopic(siteId: SiteId, topicId: String) {
        if (topicId.isBlank()) return
        siteMutex(siteId).withLock {
            withContext(ioDispatcher) {
                val file = topicFile(siteId, topicId)
                runCatching { file.delete() }
                topicIndexBySite[siteId.value]?.remove(file.name)
            }
        }
    }

    /**
     * Invalidates bookmark/starred feed snapshots on disk for [siteId] only.
     */
    suspend fun invalidateBookmarks(siteId: SiteId) {
        siteMutex(siteId).withLock {
            withContext(ioDispatcher) {
                runCatching {
                    val dir = siteDir(siteId)
                    dir.listFiles()?.forEach { file ->
                        if (file.isFile && isBookmarkFeedFileName(file.name)) {
                            file.delete()
                        }
                    }
                }
            }
        }
    }

    /**
     * Clears session-scoped snapshots (feed snapshots and topic snapshots) for [siteId] only,
     * while retaining the public board/category navigation snapshot and other sites untouched.
     */
    suspend fun clearSessionSnapshots(siteId: SiteId) {
        siteMutex(siteId).withLock {
            withContext(ioDispatcher) {
                runCatching {
                    val dir = siteDir(siteId)
                    dir.listFiles()?.forEach { file ->
                        if (file.isFile && file.name.startsWith(FEED_PREFIX)) {
                            file.delete()
                        }
                    }
                    topicsDir(siteId).listFiles()?.forEach { it.delete() }
                    topicIndexBySite.remove(siteId.value)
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
        siteId: SiteId,
        file: File,
        dataSerializer: KSerializer<T>,
        maxAgeMs: Long,
    ): T? {
        val observedWriteGen = siteWriteGeneration(siteId).get()
        val observedMeta = withContext(ioDispatcher) {
            if (!file.exists() || !file.isFile) return@withContext null
            file.lastModified() to file.length()
        } ?: return null
        val (observedModified, observedLength) = observedMeta

        var shouldDeleteCorrupted = false
        val result = withContext(ioDispatcher) {
            val now = clock()
            if (maxAgeMs > 0L) {
                // 文件系统 mtime 可能按秒截断；留 2s 容差做零解析快速过期淘汰，边界内交由信封精确校验。
                if (observedModified > 0L && now - observedModified > maxAgeMs + MTIME_FAST_PATH_TOLERANCE_MS) {
                    return@withContext null
                }
            }
            val fileLength = file.length()
            if (fileLength <= 0L || fileLength > MAX_SNAPSHOT_FILE_BYTES) {
                shouldDeleteCorrupted = true
                return@withContext null
            }
            val decoded = runCatching {
                val envelope = BufferedInputStream(FileInputStream(file), IO_BUFFER_BYTES).use { stream ->
                    snapshotJson.decodeFromStream(
                        SnapshotEnvelope.serializer(dataSerializer),
                        stream,
                    )
                }
                // 防护系统墙钟大幅回拨导致过期缓存被长期误判为新鲜。
                val clockSkewedBack = envelope.savedAtMs - now > CLOCK_SKEW_TOLERANCE_MS
                if (clockSkewedBack || (maxAgeMs > 0L && now - envelope.savedAtMs > maxAgeMs)) {
                    null
                } else {
                    envelope.data
                }
            }
            if (decoded.exceptionOrNull() is kotlinx.serialization.SerializationException) {
                shouldDeleteCorrupted = true
            }
            decoded.getOrNull()
        }

        if (shouldDeleteCorrupted) {
            // 在单站点互斥锁内结合写代际、mtime 与文件长度二次确认未被并发写入替换，避免秒级 mtime 碰撞误删新文件。
            siteMutex(siteId).withLock {
                if (siteWriteGeneration(siteId).get() != observedWriteGen) return@withLock
                withContext(ioDispatcher) {
                    if (file.exists() &&
                        file.lastModified() == observedModified &&
                        file.length() == observedLength
                    ) {
                        runCatching { file.delete() }
                        if (file.name.startsWith(TOPIC_PREFIX)) {
                            topicIndexBySite[siteId.value]?.remove(file.name)
                        }
                    }
                }
            }
        }
        return result
    }

    private suspend fun <T> encodeSnapshotBytes(
        dataSerializer: KSerializer<T>,
        savedAtMs: Long,
        data: T,
    ): ByteArray? = withContext(Dispatchers.Default) {
        runCatching {
            val buffer = ByteArrayOutputStream(DEFAULT_ENCODE_BUFFER_BYTES)
            snapshotJson.encodeToStream(
                SnapshotEnvelope.serializer(dataSerializer),
                SnapshotEnvelope(savedAtMs = savedAtMs, data = data),
                buffer,
            )
            buffer.toByteArray().takeIf { it.size <= MAX_SNAPSHOT_FILE_BYTES }
        }.getOrNull()
    }

    private suspend fun writeSnapshotBytes(
        siteId: SiteId,
        file: File,
        bytes: ByteArray,
        savedAtMs: Long,
    ) = withContext(ioDispatcher) {
        runCatching {
            file.parentFile?.let(::ensureDir)
            val tmp = File(file.parentFile, "${file.name}.${UUID.randomUUID()}$TMP_SUFFIX")
            try {
                BufferedOutputStream(FileOutputStream(tmp), IO_BUFFER_BYTES).use { out ->
                    out.write(bytes)
                }
                val moved = moveAtomically(tmp, file)
                // 仅在原子/替换移动成功时更新 mtime 与写代际；禁止回退原地截断覆写，避免并发读线程读到半截 JSON。
                if (moved) {
                    siteWriteGeneration(siteId).incrementAndGet()
                    runCatching { file.setLastModified(savedAtMs) }
                }
            } finally {
                if (tmp.exists()) {
                    runCatching { tmp.delete() }
                }
            }
        }
    }

    private suspend fun trimFeedsLocked(siteId: SiteId) = withContext(ioDispatcher) {
        runCatching {
            val dir = siteDir(siteId)
            val feeds = dir.listFiles { f ->
                f.isFile && f.name.startsWith(FEED_PREFIX) && f.name.endsWith(".json")
            }.orEmpty()
            if (feeds.size <= MAX_FEEDS_PER_SITE) return@runCatching
            feeds.sortedWith(compareByDescending<File> { it.lastModified() }.thenByDescending { it.name })
                .drop(MAX_FEEDS_PER_SITE)
                .forEach { old -> runCatching { old.delete() } }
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

    private suspend fun recordTopicAndTrimLocked(
        siteId: SiteId,
        fileName: String,
        savedAtMs: Long,
    ) = withContext(ioDispatcher) {
        runCatching {
            val dir = topicsDir(siteId)
            val index = topicIndexBySite.getOrPut(siteId.value) {
                val seeded = LinkedHashMap<String, Pair<Long, Long>>()
                val existing = dir.listFiles { f ->
                    f.isFile && f.name.startsWith(TOPIC_PREFIX) && f.name.endsWith(".json")
                }.orEmpty()
                existing.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
                    .forEach { file ->
                        seeded[file.name] = file.lastModified() to topicWriteSeq.incrementAndGet()
                    }
                seeded
            }
            index.remove(fileName)
            index[fileName] = savedAtMs to topicWriteSeq.incrementAndGet()
            if (index.size <= MAX_TOPICS_PER_SITE) return@runCatching
            // 始终按 (savedAtMs, writeSeq) 保留最新的 MAX_TOPICS_PER_SITE 篇，
            // 同秒/固定时钟连续写入绝不会把刚写入的最新 Topic 误删。
            val toEvict = index.entries
                .sortedWith(
                    compareByDescending<Map.Entry<String, Pair<Long, Long>>> { it.value.first }
                        .thenByDescending { it.value.second },
                )
                .drop(MAX_TOPICS_PER_SITE)
                .map { it.key }
            for (evictedName in toEvict) {
                index.remove(evictedName)
                runCatching { File(dir, evictedName).delete() }
            }
        }
    }

    private fun isBookmarkFeedFileName(name: String): Boolean {
        if (!name.startsWith(FEED_PREFIX) || !name.endsWith(".json")) return false
        val lower = name.lowercase()
        return lower.contains("bookmark") || lower.contains("starred")
    }

    private fun siteDirectorySegment(raw: String): String {
        val safe = safeSegment(raw)
        if (safe == raw && !raw.contains(HASH_MARKER)) {
            return raw
        }
        return "${safe}${HASH_MARKER}${sha256Prefix16(raw)}"
    }

    private fun safeSegment(raw: String): String = raw.replace(SAFE_SEGMENT_REGEX, "_")

    private fun fileSafeKey(raw: String): String {
        val prefix = safeSegment(raw).take(MAX_FILE_KEY_PREFIX_LENGTH)
        return "${prefix}_${sha256Prefix16(raw)}"
    }

    private fun sha256Prefix16(raw: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            val b = digest[i].toInt() and 0xFF
            sb.append(HEX_CHARS[b ushr 4])
            sb.append(HEX_CHARS[b and 0x0F])
        }
        return sb.toString()
    }

    companion object {
        const val SNAPSHOT_DIR = "v4_snapshots_v3"
        const val TOPIC_SUBDIR = "topics"
        const val FEED_PREFIX = "feed_"
        const val TOPIC_PREFIX = "topic_"
        const val NAVIGATION_FILE_NAME = "boards_nav.json"
        const val TMP_SUFFIX = ".tmp"
        const val DEFAULT_PAGE_KEY = "1"
        const val MAX_TOPICS_PER_SITE = 20
        const val MAX_FEEDS_PER_SITE = 32
        const val MAX_SNAPSHOT_FILE_BYTES = 8 * 1024 * 1024
        const val DEFAULT_DISK_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000L
        const val NAVIGATION_DISK_MAX_AGE_MS = 24L * 60 * 60 * 1000L

        private const val HASH_MARKER = "__h_"
        private const val MAX_FILE_KEY_PREFIX_LENGTH = 64
        private const val CLOCK_SKEW_TOLERANCE_MS = 5L * 60 * 1000L
        private const val IO_BUFFER_BYTES = 16 * 1024
        private const val DEFAULT_ENCODE_BUFFER_BYTES = 4 * 1024
        private const val MTIME_FAST_PATH_TOLERANCE_MS = 2_000L
        private val SAFE_SEGMENT_REGEX = Regex("[^A-Za-z0-9_\\-]")
        private val HEX_CHARS = charArrayOf(
            '0', '1', '2', '3', '4', '5', '6', '7',
            '8', '9', 'a', 'b', 'c', 'd', 'e', 'f',
        )
    }
}
