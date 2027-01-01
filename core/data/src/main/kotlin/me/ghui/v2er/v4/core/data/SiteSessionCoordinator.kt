package me.ghui.v2er.v4.core.data

import android.webkit.WebStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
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

    suspend fun refreshAccount(siteId: SiteId): UserAccount? {
        val site = siteRegistry.find(siteId) ?: return null
        val genBefore = sessionGeneration?.currentSessionGen(siteId)
        val previous = preferencesStore.observeAccount(siteId).first()
        val fetched = try {
            site.auth.fetchCurrentAccount()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // 网络异常时保留原有账号缓存。
            return null
        }
        // 在站点互斥锁内二次校检 sessionGen，避免与并发 logout 产生 TOCTOU 竞态导致已登出账号复活。
        return sessionMutex(siteId).withLock {
            if (genBefore != null && sessionGeneration?.currentSessionGen(siteId) != genBefore) {
                return@withLock null
            }
            if (fetched == null) {
                // 服务端正常返回未登录/会话过期：先推进代际并失效缓存，再清理账号缓存，防止观察者抢用旧 epoch。
                if (previous != null) {
                    notifySessionChanged(siteId)
                }
                preferencesStore.clearAccount(siteId)
                return@withLock null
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
            normalized
        }
    }

    /**
     * Logs out [siteId] only: advances that site's session generation, cancels its in-flight
     * requests and pending challenges, clears local session/cache/cookies/WebStorage immediately,
     * and notifies the remote site without touching any other site.
     */
    suspend fun logout(siteId: SiteId) {
        val site = siteRegistry.find(siteId)
        val logoutGen: Long?
        // 第一阶段：持锁立即推进代际、取消在途请求/过盾，并立即清理本地账号、缓存、Cookie 与 WebStorage，
        // 确保即便后续远端登出挂起时协程被取消，本地凭据也绝不残留复活。
        logoutGen = sessionMutex(siteId).withLock {
            val nextGen = sessionGeneration?.advanceSessionGen(siteId)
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
            site?.descriptor?.baseUrl?.let { baseUrl ->
                runCatching { webStorageCleaner(baseUrl) }
            }
            cacheCoordinator?.onSessionChanged(siteId)
            preferencesStore.clearAccount(siteId)
            nextGen
        }
        // 第二阶段：通知远端登出（不持锁）。结束后仅在期间未发生并发重新登录（sessionGen 未再推进）时执行二次收口。
        try {
            site?.auth?.logout()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
        sessionMutex(siteId).withLock {
            val stillSameLogout = logoutGen == null ||
                sessionGeneration?.currentSessionGen(siteId) == logoutGen
            if (!stillSameLogout) return@withLock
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
