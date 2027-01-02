package me.ghui.v2er.v4.core.data

import android.webkit.WebStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.ghui.v2er.v3.core.model.suspendRunCatching
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Singleton

/** 账号刷新结果，用于区分「已登录」「明确未登录/会话失效」与「网络/验证失败」。 */
sealed interface AccountRefreshResult {
    data class LoggedIn(val account: UserAccount) : AccountRefreshResult
    data object LoggedOut : AccountRefreshResult
    data class Failed(val error: Throwable) : AccountRefreshResult
}

/**
 * Coordinates the active site selection, per-site session persistence and per-site cookie store.
 */
@Singleton
class SiteSessionCoordinator(
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val cookieStore: SiteCookieStore,
    private val sessionGeneration: SiteSessionGeneration? = null,
    private val httpClientFactory: SiteHttpClientFactory? = null,
    private val cacheCoordinator: MultiSiteCacheCoordinator? = null,
    private val challengeBridge: ChallengeBridge? = null,
    private val webStorageCleaner: (String) -> Unit = ::clearWebStorageForBaseUrl,
) {
    private val siteSessionMutexes = ConcurrentHashMap<String, Mutex>()

    private fun sessionMutex(siteId: SiteId): Mutex =
        siteSessionMutexes.computeIfAbsent(siteId.value) { Mutex() }

    /**
     * Emits the currently selected site; if the persisted [SiteId] is not registered, falls back
     * to the first registered site.
     */
    val activeSite: Flow<ForumSite> = preferencesStore.activeSiteId.map { siteId ->
        siteRegistry.find(siteId)
            ?: siteRegistry.sites.firstOrNull()
            ?: error("No ForumSite registered in SiteRegistry")
    }

    suspend fun switchSite(siteId: SiteId) {
        preferencesStore.setActiveSiteId(siteId)
        siteRegistry.find(siteId)?.descriptor?.baseUrl?.let { baseUrl ->
            runCatching { cookieStore.registerSiteHost(siteId, baseUrl) }
        }
    }

    fun updateSiteMirrorHost(siteId: SiteId, mirrorOrigin: String?) {
        cookieStore.setSiteMirrorHost(siteId, mirrorOrigin?.takeIf { it.isNotBlank() })
    }

    fun evictSiteNetwork(siteId: SiteId) {
        httpClientFactory?.evict(siteId)
    }

    suspend fun refreshAccount(siteId: SiteId): UserAccount? =
        (refreshAccountWithResult(siteId, allowChallengeRetry = false) as? AccountRefreshResult.LoggedIn)?.account

    suspend fun refreshAccountWithResult(
        siteId: SiteId,
        allowChallengeRetry: Boolean = false,
    ): AccountRefreshResult {
        val site = siteRegistry.find(siteId) ?: return AccountRefreshResult.LoggedOut
        val genBefore = sessionGeneration?.currentSessionGen(siteId)
        val fetched = try {
            fetchCurrentAccountWithOptionalChallenge(site, siteId, allowChallengeRetry)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Throwable) {
            // 网络或安全验证异常时保留原有账号缓存，但将失败结果透出给调用方。
            return AccountRefreshResult.Failed(error)
        }
        // 在站点互斥锁内二次校检 sessionGen，避免与并发 logout 产生 TOCTOU 竞态导致已登出账号复活；
        // 若期间另一并发登录已成功落盘，则直接回读最新账号，避免误报未登录。
        return sessionMutex(siteId).withLock {
            val previous = preferencesStore.observeAccount(siteId).first()
            if (genBefore != null && sessionGeneration?.currentSessionGen(siteId) != genBefore) {
                return@withLock if (previous != null) {
                    AccountRefreshResult.LoggedIn(previous)
                } else {
                    AccountRefreshResult.LoggedOut
                }
            }
            if (fetched == null) {
                // 服务端正常返回未登录/会话过期：先推进代际并失效缓存，再清理账号缓存，防止观察者抢用旧 epoch。
                if (previous != null) {
                    notifySessionChanged(siteId)
                }
                preferencesStore.clearAccount(siteId)
                return@withLock AccountRefreshResult.LoggedOut
            }
            val normalized = fetched.copy(siteId = siteId)
            val sessionChanged = previous == null ||
                previous.username != normalized.username ||
                previous.userId != normalized.userId
            if (sessionChanged) {
                sessionGeneration?.advanceSessionGen(siteId)
                cacheCoordinator?.onSessionChanged(siteId)
            }
            preferencesStore.saveAccount(normalized)
            AccountRefreshResult.LoggedIn(normalized)
        }
    }

    private suspend fun fetchCurrentAccountWithOptionalChallenge(
        site: ForumSite,
        siteId: SiteId,
        allowChallengeRetry: Boolean,
    ): UserAccount? {
        val usedClearanceGen = sessionGeneration?.currentClearanceGen(siteId)
        return try {
            site.auth.fetchCurrentAccount()
        } catch (challenge: ForumError.ChallengeRequired) {
            val bridge = challengeBridge
            if (!allowChallengeRetry || bridge == null) throw challenge
            val passed = bridge.requestChallenge(
                siteId = siteId,
                url = challenge.challengeUrl,
                reason = challenge.reason,
                usedClearanceGen = usedClearanceGen,
            )
            if (!passed) throw challenge
            site.auth.fetchCurrentAccount()
        }
    }

    /**
     * Logs out [siteId] only: advances that site's session generation, cancels its in-flight
     * requests and pending challenges, clears local session/cache/cookies/WebStorage immediately,
     * and notifies the remote site without touching any other site.
     */
    suspend fun logout(siteId: SiteId) {
        val site = siteRegistry.find(siteId)
        // 整个登出流程纳入单站点互斥锁，避免锁外执行 site.auth.logout() 时与并发重登竞态并误清刚建立的新会话 Cookie。
        sessionMutex(siteId).withLock {
            sessionGeneration?.advanceSessionGen(siteId)
            try {
                httpClientFactory?.cancelRequestsFor(siteId)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
            try {
                challengeBridge?.cancelSite(siteId)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
            try {
                cookieStore.clearSite(siteId)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
            val mirrorOrigin = suspendRunCatching {
                preferencesStore.observeSiteConfig(siteId).first().mirrorOrigin
            }.getOrNull().orEmpty()
            site?.descriptor?.baseUrl?.let { baseUrl ->
                runCatching { webStorageCleaner(baseUrl) }
                rootDomainUrlFor(baseUrl)?.let { rootUrl ->
                    runCatching { webStorageCleaner(rootUrl) }
                }
            }
            if (mirrorOrigin.isNotBlank()) {
                runCatching { webStorageCleaner(mirrorOrigin) }
            }
            cacheCoordinator?.onSessionChanged(siteId)
            preferencesStore.clearAccount(siteId)

            // 通知站点层清理内部内存态（如 CSRF/once/分类缓存）；该回调约定为轻量本地清理，不得在锁内发起慢网络 I/O。
            // 若此处被取消，上面已完成全部本地凭据与缓存清理，绝不残留已登录态。
            try {
                site?.auth?.logout()
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
            try {
                cookieStore.clearSite(siteId)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
            cacheCoordinator?.onSessionChanged(siteId)
            preferencesStore.clearAccount(siteId)
        }
    }

    private suspend fun notifySessionChanged(siteId: SiteId) {
        sessionGeneration?.advanceSessionGen(siteId)
        cacheCoordinator?.onSessionChanged(siteId)
    }

    private companion object {
        fun rootDomainUrlFor(baseUrl: String): String? = runCatching {
            val uri = URI(baseUrl.trim())
            val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return null
            val host = uri.host?.lowercase()?.takeIf { it.startsWith("www.") && it.count { c -> c == '.' } >= 2 }
                ?: return null
            val portSuffix = if (uri.port > 0) ":${uri.port}" else ""
            "$scheme://${host.removePrefix("www.")}$portSuffix"
        }.getOrNull()

        fun clearWebStorageForBaseUrl(baseUrl: String) {
            val origin = runCatching {
                val uri = URI(baseUrl.trim())
                val scheme = uri.scheme?.lowercase()?.takeIf { it == "http" || it == "https" } ?: return
                val host = uri.host?.takeIf { it.isNotBlank() } ?: return
                val portSuffix = if (uri.port > 0) ":${uri.port}" else ""
                "$scheme://$host$portSuffix"
            }.getOrNull() ?: return
            runCatching { WebStorage.getInstance().deleteOrigin(origin) }
        }
    }
}
