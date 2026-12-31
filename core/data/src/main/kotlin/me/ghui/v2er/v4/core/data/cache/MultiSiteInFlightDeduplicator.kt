package me.ghui.v2er.v4.core.data.cache

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Any?>>()

    suspend fun <T> execute(
        siteId: SiteId,
        key: String,
        block: suspend () -> T,
    ): T = execute(siteId, epochManager?.currentEpoch(siteId) ?: 0L, key, block)

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> execute(
        siteId: SiteId,
        epoch: Long,
        key: String,
        block: suspend () -> T,
    ): T {
        val fullKey = "${siteId.value}:$epoch:$key"
        while (true) {
            val existing = inFlight[fullKey]
            if (existing != null) {
                try {
                    return existing.await() as T
                } catch (cancel: CancellationException) {
                    if (currentCoroutineContext().isActive) {
                        continue
                    }
                    throw cancel
                }
            }
            val created = CompletableDeferred<Any?>()
            if (inFlight.putIfAbsent(fullKey, created) == null) {
                try {
                    val result = block()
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
