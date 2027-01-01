package me.ghui.v2er.v4.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import java.util.UUID
import javax.inject.Singleton

/**
 * Coordinates network requests blocked by a Cloudflare challenge with the UI-owned WebView
 * challenge screen.
 *
 * Concurrent requests for the same [SiteId] share a single pending challenge and all resume with
 * the same outcome. Requests for different sites queue behind the currently exposed challenge.
 */
@Singleton
class ChallengeBridge(
    private val sessionGeneration: SiteSessionGeneration = SiteSessionGeneration(),
) {

    data class ChallengeRequest(
        val id: String,
        val siteId: SiteId,
        val url: String,
        val reason: String,
    )

    private val lock = Any()
    private val activeBySite = LinkedHashMap<String, CompletableDeferred<Boolean>>()
    private val activeRequests = LinkedHashMap<String, ChallengeRequest>()
    private val waiterCounts = LinkedHashMap<String, Int>()

    private val _pendingChallenge = MutableStateFlow<ChallengeRequest?>(null)
    val pendingChallenge: StateFlow<ChallengeRequest?> = _pendingChallenge.asStateFlow()

    /**
     * Suspends until the UI calls [completeChallenge] for this site's challenge, returning
     * whether the challenge succeeded.
     */
    suspend fun requestChallenge(siteId: SiteId, url: String, reason: String): Boolean =
        requestChallenge(siteId, url, reason, usedClearanceGen = null)

    /**
     * Variant that carries the clearance generation the failed request was issued under. When that
     * generation is older than the site's current clearance generation the 403 is a stale artifact
     * of the previous clearance: no challenge UI is shown and the caller is told to retry silently.
     */
    suspend fun requestChallenge(
        siteId: SiteId,
        url: String,
        reason: String,
        usedClearanceGen: Long? = null,
    ): Boolean {
        if (usedClearanceGen != null &&
            usedClearanceGen < sessionGeneration.currentClearanceGen(siteId)
        ) {
            return true
        }
        val deferred: CompletableDeferred<Boolean>
        val requestId: String
        synchronized(lock) {
            // 在锁内复查 clearanceGen，消除并发过盾完成与新请求入队之间的 TOCTOU 窗口。
            if (usedClearanceGen != null &&
                usedClearanceGen < sessionGeneration.currentClearanceGen(siteId)
            ) {
                return true
            }
            val existing = activeBySite[siteId.value]
            if (existing != null) {
                deferred = existing
                requestId = activeRequests[siteId.value]?.id.orEmpty()
                waiterCounts[siteId.value] = (waiterCounts[siteId.value] ?: 0) + 1
            } else {
                val created = CompletableDeferred<Boolean>()
                val request = ChallengeRequest(
                    id = UUID.randomUUID().toString(),
                    siteId = siteId,
                    url = url,
                    reason = reason,
                )
                activeBySite[siteId.value] = created
                activeRequests[siteId.value] = request
                waiterCounts[siteId.value] = 1
                _pendingChallenge.value = activeRequests.values.firstOrNull()
                deferred = created
                requestId = request.id
            }
        }
        return try {
            deferred.await()
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            synchronized(lock) {
                if (activeRequests[siteId.value]?.id == requestId) {
                    val remaining = (waiterCounts[siteId.value] ?: 1) - 1
                    if (remaining <= 0) {
                        waiterCounts.remove(siteId.value)
                        activeRequests.remove(siteId.value)
                        activeBySite.remove(siteId.value)?.complete(false)
                        _pendingChallenge.value = activeRequests.values.firstOrNull()
                    } else {
                        waiterCounts[siteId.value] = remaining
                    }
                }
            }
            throw cancel
        }
    }

    suspend fun requestChallenge(error: ForumError.ChallengeRequired): Boolean =
        requestChallenge(error.siteId, error.challengeUrl, error.reason)

    fun completeChallenge(requestId: String, succeeded: Boolean) {
        val deferred: CompletableDeferred<Boolean>?
        synchronized(lock) {
            val siteEntry = activeRequests.entries.firstOrNull { it.value.id == requestId }
                ?: return
            activeRequests.remove(siteEntry.key)
            waiterCounts.remove(siteEntry.key)
            deferred = activeBySite.remove(siteEntry.key)
            _pendingChallenge.value = activeRequests.values.firstOrNull()
        }
        deferred?.complete(succeeded)
    }

    /**
     * Cancels any pending challenge queued for [siteId] (e.g. on logout) and advances the queue
     * so other sites are not blocked.
     */
    fun cancelSite(siteId: SiteId) {
        val deferred: CompletableDeferred<Boolean>?
        synchronized(lock) {
            activeRequests.remove(siteId.value) ?: return
            waiterCounts.remove(siteId.value)
            deferred = activeBySite.remove(siteId.value)
            _pendingChallenge.value = activeRequests.values.firstOrNull()
        }
        deferred?.complete(false)
    }
}
