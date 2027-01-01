package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import me.ghui.v2er.v4.core.forum.SiteId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Singleton

/**
 * Coalesces concurrent identical read requests per `"${siteId.value}:$epoch:$key"` so only one
 * network call executes per key/epoch. When the leader is cancelled, an active follower retries
 * and becomes the new leader.
 */
@Singleton
class MultiSiteInFlightDeduplicator(
    private val epochManager: MultiSiteCacheEpochManager? = null,
) {

    private data class DedupKey(
        val siteId: String,
        val epoch: Long,
        val key: String,
    )

    private val inFlight = ConcurrentHashMap<DedupKey, CompletableDeferred<Any?>>()

    suspend fun <T> execute(
        siteId: SiteId,
        key: String,
        block: suspend () -> T,
    ): T = executeInternal(
        siteId = siteId,
        fixedEpoch = null,
        key = key,
        block = block,
    )

    suspend fun <T> execute(
        siteId: SiteId,
        epoch: Long,
        key: String,
        block: suspend () -> T,
    ): T = executeInternal(
        siteId = siteId,
        fixedEpoch = epoch,
        key = key,
        block = block,
    )

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> executeInternal(
        siteId: SiteId,
        fixedEpoch: Long?,
        key: String,
        block: suspend () -> T,
    ): T {
        while (true) {
            val effectiveEpoch = fixedEpoch ?: epochManager?.currentEpoch(siteId) ?: 0L
            val fullKey = DedupKey(siteId.value, effectiveEpoch, key)
            val existing = inFlight[fullKey]
            if (existing != null) {
                try {
                    return existing.await() as T
                } catch (cancel: CancellationException) {
                    if (cancel !is TimeoutCancellationException && currentCoroutineContext().isActive) {
                        continue
                    }
                    throw cancel
                }
            }
            val created = CompletableDeferred<Any?>()
            if (inFlight.putIfAbsent(fullKey, created) == null) {
                try {
                    val result = block()
                    // 先从 inFlight 移除再 complete，防止完成后到达的新调用拿到已结束的旧结果。
                    inFlight.remove(fullKey, created)
                    created.complete(result)
                    return result
                } catch (t: Throwable) {
                    inFlight.remove(fullKey, created)
                    created.completeExceptionally(t)
                    throw t
                } finally {
                    inFlight.remove(fullKey, created)
                }
            }
        }
    }
}
