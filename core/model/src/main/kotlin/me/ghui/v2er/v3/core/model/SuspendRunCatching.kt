package me.ghui.v2er.v3.core.model

import kotlin.coroutines.cancellation.CancellationException

/**
 * Coroutine-safe equivalent of [runCatching] that always rethrows [CancellationException].
 */
inline fun <T> suspendRunCatching(block: () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Result.failure(e)
    }
}
