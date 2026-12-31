package me.ghui.v2er.v4.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.SiteCookieStore
import javax.inject.Singleton

/**
 * Coordinates the active site selection, per-site session persistence and per-site cookie store.
 */
@Singleton
class SiteSessionCoordinator(
    private val siteRegistry: SiteRegistry,
    private val preferencesStore: MultiSitePreferencesStore,
    private val cookieStore: SiteCookieStore,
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
        val fetched = try {
            site.auth.fetchCurrentAccount()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            // 网络异常时保留原有账号缓存。
            return null
        }
        if (fetched == null) {
            // 服务端正常返回未登录/会话过期：清理过期账号缓存。
            preferencesStore.clearAccount(siteId)
            return null
        }
        val normalized = fetched.copy(siteId = siteId)
        preferencesStore.saveAccount(normalized)
        return normalized
    }

    /**
     * Logs out [siteId] only: clears its auth state, persisted session and cookies without
     * touching any other site.
     */
    suspend fun logout(siteId: SiteId) {
        val site = siteRegistry.find(siteId)
        runCatching { site?.auth?.logout() }
        runCatching { cookieStore.clearSite(siteId) }
        preferencesStore.clearAccount(siteId)
    }
}
