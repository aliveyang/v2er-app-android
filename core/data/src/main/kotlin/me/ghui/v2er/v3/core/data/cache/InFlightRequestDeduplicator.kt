package me.ghui.v2er.v3.core.data.cache

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coalesces concurrent identical read requests so only one network call executes per key.
 */
@Singleton
class InFlightRequestDeduplicator @Inject constructor() {

    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Any?>>()

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> execute(key: String, block: suspend () -> T): T {
        while (true) {
            val existing = inFlight[key]
            if (existing != null) {
                try {
                    return existing.await() as T
                } catch (e: CancellationException) {
                    if (currentCoroutineContext().isActive) {
                        // Leader caller was cancelled; retry so this still-active caller can run.
                        continue
                    }
                    throw e
                }
            }
            val created = CompletableDeferred<Any?>()
            if (inFlight.putIfAbsent(key, created) == null) {
                try {
                    val result = block()
                    created.complete(result)
                    return result
                } catch (t: Throwable) {
                    created.completeExceptionally(t)
                    throw t
                } finally {
                    inFlight.remove(key, created)
                }
            }
        }
    }
}
