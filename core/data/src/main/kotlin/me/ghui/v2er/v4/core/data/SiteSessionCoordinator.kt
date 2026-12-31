package me.ghui.v2er.v4.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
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
) {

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
        val previous = preferencesStore.observeAccount(siteId).first()
        val fetched = try {
            site.auth.fetchCurrentAccount()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // 网络异常时保留原有账号缓存。
            return null
        }
        if (fetched == null) {
            // 服务端正常返回未登录/会话过期：清理过期账号缓存并让旧会话请求与缓存失效。
            preferencesStore.clearAccount(siteId)
            if (previous != null) {
                notifySessionChanged(siteId)
            }
            return null
        }
        val normalized = fetched.copy(siteId = siteId)
        val sessionChanged = previous == null ||
            previous.username != normalized.username ||
            previous.userId != normalized.userId
        if (sessionChanged) {
            sessionGeneration?.advanceSessionGen(siteId)
        }
        preferencesStore.saveAccount(normalized)
        if (sessionChanged) {
            cacheCoordinator?.onSessionChanged(siteId)
        }
        return normalized
    }

    /**
     * Logs out [siteId] only: advances that site's session generation, cancels its in-flight
     * requests, clears its auth state, persisted session, cookies and caches without touching
     * any other site.
     */
    suspend fun logout(siteId: SiteId) {
        sessionGeneration?.advanceSessionGen(siteId)
        try {
            httpClientFactory?.cancelRequestsFor(siteId)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
        val site = siteRegistry.find(siteId)
        try {
            site?.auth?.logout()
        } catch (c: CancellationException) {
            throw c
        } catch (_: Throwable) {
        }
        if (site == null) {
            try {
                cookieStore.clearSite(siteId)
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
            }
        }
        preferencesStore.clearAccount(siteId)
        cacheCoordinator?.onSessionChanged(siteId)
    }

    private suspend fun notifySessionChanged(siteId: SiteId) {
        sessionGeneration?.advanceSessionGen(siteId)
        cacheCoordinator?.onSessionChanged(siteId)
    }
}
