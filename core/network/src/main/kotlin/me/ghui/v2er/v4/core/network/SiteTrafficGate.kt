package me.ghui.v2er.v4.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Singleton

/**
 * Lightweight per-site traffic control:
 * - Limits concurrent read operations per site via a [Semaphore].
 * - Coalesces duplicate in-flight write actions sharing `(siteId, actionKey)` so rapid taps do not
 *   submit the same mutation twice, without serializing unrelated actions or sites.
 * - Enforces a per-site cooldown after 429/503 responses with explicit Retry-After support and
 *   exponential backoff (15s -> 30s -> 60s -> 120s) for consecutive default hits.
 */
@Singleton
class SiteTrafficGate internal constructor(
    private val clock: () -> Long,
    private val maxConcurrentReads: Int = DEFAULT_MAX_CONCURRENT_READS,
) {

    constructor() : this(System::currentTimeMillis)

    init {
        require(maxConcurrentReads > 0) { "maxConcurrentReads must be > 0, was $maxConcurrentReads" }
    }

    private data class WriteKey(
        val siteId: String,
        val actionKey: String,
    )

    private val readSemaphores = ConcurrentHashMap<String, Semaphore>()
    private val inFlightWrites = ConcurrentHashMap<WriteKey, CompletableDeferred<Any?>>()
    private val rateLimitStates = ConcurrentHashMap<String, RateLimitState>()

    private class RateLimitState {
        var cooldownUntilMs: Long = 0L
        var consecutiveHits: Int = 0
    }

    suspend fun <T> withReadPermit(siteId: SiteId, block: suspend () -> T): T =
        readSemaphores.getOrPut(siteId.value) { Semaphore(maxConcurrentReads) }
            .withPermit { block() }

    /**
     * Executes [block] once for concurrent callers with the same `(siteId, actionKey)`. Followers
     * await the leader's result. If the leader is cancelled while a follower is still active, the
     * follower automatically retries and becomes the new leader.
     */
    @Suppress("UNCHECKED_CAST")
    suspend fun <T> withWriteAction(
        siteId: SiteId,
        actionKey: String,
        block: suspend () -> T,
    ): T {
        val key = WriteKey(siteId.value, actionKey)
        while (true) {
            val existing = inFlightWrites[key]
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
            if (inFlightWrites.putIfAbsent(key, created) == null) {
                try {
                    val result = block()
                    // 先移除再 complete，避免完成后到达的新调用拿到已结束的旧结果。
                    inFlightWrites.remove(key, created)
                    created.complete(result)
                    return result
                } catch (t: Throwable) {
                    inFlightWrites.remove(key, created)
                    created.completeExceptionally(t)
                    throw t
                } finally {
                    inFlightWrites.remove(key, created)
                }
            }
        }
    }

    /**
     * Records a 429/503 rate limit hit for [siteId] and returns the cooldown duration in seconds.
     * Explicit [retryAfterSeconds] is clamped to `[1, 120]`; otherwise consecutive hits back off
     * `15s -> 30s -> 60s -> 120s`.
     */
    fun recordRateLimit(siteId: SiteId, retryAfterSeconds: Long? = null): Long {
        val state = rateLimitStates.getOrPut(siteId.value) { RateLimitState() }
        return synchronized(state) {
            val now = clock()
            clampCooldownLocked(state, now)
            val activeCooldown = now < state.cooldownUntilMs
            if (!activeCooldown) {
                state.consecutiveHits = (state.consecutiveHits + 1).coerceAtMost(BACKOFF_SECONDS.size)
            }
            val seconds = when {
                retryAfterSeconds != null ->
                    retryAfterSeconds.coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS)
                activeCooldown ->
                    (((state.cooldownUntilMs - now) + 999L) / 1_000L)
                        .coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS)
                else ->
                    BACKOFF_SECONDS[(state.consecutiveHits - 1).coerceAtMost(BACKOFF_SECONDS.lastIndex)]
            }
            if (!activeCooldown || retryAfterSeconds != null) {
                state.cooldownUntilMs = maxOf(state.cooldownUntilMs, now + seconds * 1_000L)
            }
            seconds
        }
    }

    fun remainingCooldownSeconds(siteId: SiteId): Long {
        val state = rateLimitStates[siteId.value] ?: return 0L
        val remainingMs = synchronized(state) {
            val now = clock()
            clampCooldownLocked(state, now)
            state.cooldownUntilMs - now
        }
        if (remainingMs <= 0L) return 0L
        return ((remainingMs + 999L) / 1_000L).coerceAtMost(MAX_COOLDOWN_SECONDS)
    }

    fun checkNotCoolingDown(siteId: SiteId) {
        val remaining = remainingCooldownSeconds(siteId)
        if (remaining > 0L) {
            throw ForumError.RateLimited(siteId, remaining)
        }
    }

    fun recordSuccess(siteId: SiteId) {
        val state = rateLimitStates[siteId.value] ?: return
        synchronized(state) {
            val now = clock()
            clampCooldownLocked(state, now)
            if (now >= state.cooldownUntilMs) {
                state.consecutiveHits = 0
                state.cooldownUntilMs = 0L
            }
        }
    }

    private fun clampCooldownLocked(state: RateLimitState, now: Long) {
        val maxUntil = now + MAX_COOLDOWN_SECONDS * 1_000L
        if (state.cooldownUntilMs > maxUntil) {
            state.cooldownUntilMs = maxUntil
        }
    }

    companion object {
        const val DEFAULT_MAX_CONCURRENT_READS = 4
        const val MIN_COOLDOWN_SECONDS = 1L
        const val MAX_COOLDOWN_SECONDS = 120L
        val BACKOFF_SECONDS: List<Long> = listOf(15L, 30L, 60L, 120L)

        fun parseRetryAfterSeconds(
            headers: Map<String, String>,
            nowMs: Long = System.currentTimeMillis(),
        ): Long? {
            val retryAfter = headers.entries
                .firstOrNull { it.key.equals("retry-after", ignoreCase = true) }
                ?.value
            parseRetryAfterValue(retryAfter, nowMs = nowMs)?.let { return it }
            val rateLimitReset = headers.entries
                .firstOrNull { it.key.equals("x-ratelimit-reset", ignoreCase = true) }
                ?.value
            return parseRateLimitResetValue(rateLimitReset, nowMs = nowMs)
        }

        fun parseRetryAfterValue(
            raw: String?,
            nowMs: Long = System.currentTimeMillis(),
        ): Long? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            trimmed.toLongOrNull()?.let { seconds ->
                return seconds.takeIf { it >= 0L }
            }
            return runCatching {
                java.time.ZonedDateTime.parse(
                    trimmed,
                    java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME,
                ).toInstant().toEpochMilli()
            }.getOrNull()?.let { targetMs ->
                val seconds = ((targetMs - nowMs) + 999L) / 1_000L
                seconds.takeIf { it > 0L }
            }
        }

        /**
         * Parses `X-RateLimit-Reset` values, handling both Unix epoch timestamps (seconds or
         * milliseconds) and relative delay seconds so epoch timestamps do not clamp to 120s.
         */
        fun parseRateLimitResetValue(
            raw: String?,
            nowMs: Long = System.currentTimeMillis(),
        ): Long? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            val numeric = trimmed.toLongOrNull()
            if (numeric != null) {
                if (numeric < 0L) return null
                return when {
                    numeric >= 1_000_000_000_000L -> {
                        val deltaSec = ((numeric - nowMs) + 999L) / 1_000L
                        deltaSec.coerceAtLeast(MIN_COOLDOWN_SECONDS)
                    }
                    numeric >= 1_000_000_000L -> {
                        val deltaSec = ((numeric * 1_000L - nowMs) + 999L) / 1_000L
                        deltaSec.coerceAtLeast(MIN_COOLDOWN_SECONDS)
                    }
                    else -> numeric
                }
            }
            return parseRetryAfterValue(trimmed, nowMs = nowMs)
        }
    }
}
