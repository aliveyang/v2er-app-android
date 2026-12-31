package me.ghui.v2er.v4.site.linuxdo

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import kotlinx.coroutines.flow.firstOrNull
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.cache.MultiSiteCacheCoordinator
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteTrafficGate
import me.ghui.v2er.v4.engine.discourse.DiscourseForumSite
import javax.inject.Singleton

/**
 * Registers the Linux.do [ForumSite] instance into the Hilt multi-binding set consumed by
 * `SiteRegistry`.
 */
@Module
@InstallIn(SingletonComponent::class)
object LinuxDoSiteModule {

    @Provides
    @IntoSet
    @Singleton
    fun provideLinuxDoSite(
        httpClientFactory: SiteHttpClientFactory,
        challengeDetector: ChallengeDetector,
        cookieStore: SiteCookieStore,
        trafficGate: SiteTrafficGate = SiteTrafficGate(),
        preferencesStore: MultiSitePreferencesStore? = null,
        cacheCoordinator: MultiSiteCacheCoordinator? = null,
    ): ForumSite {
        cookieStore.registerSiteHost(SiteId.LINUX_DO, LinuxDoSiteConfig.BASE_URL)
        val cachedUsernameProvider: (suspend () -> String?)? = preferencesStore?.let { store ->
            suspend { store.observeAccount(SiteId.LINUX_DO).firstOrNull()?.username }
        }
        val boardGroupsDiskCacheLoad: (suspend () -> List<BoardGroup>?)? = cacheCoordinator?.let {
            coordinator ->
            suspend { coordinator.diskCache.getBoardGroups(SiteId.LINUX_DO) }
        }
        val boardGroupsDiskCacheSave: (suspend (List<BoardGroup>) -> Unit)? =
            cacheCoordinator?.let { coordinator ->
                val saver: suspend (List<BoardGroup>) -> Unit = { groups ->
                    coordinator.diskCache.putBoardGroups(SiteId.LINUX_DO, groups)
                }
                saver
            }
        return DiscourseForumSite(
            config = LinuxDoSiteConfig.config,
            httpClientFactory = httpClientFactory,
            challengeDetector = challengeDetector,
            cookieStore = cookieStore,
            trafficGate = trafficGate,
            cachedUsernameProvider = cachedUsernameProvider,
            boardGroupsDiskCacheLoad = boardGroupsDiskCacheLoad,
            boardGroupsDiskCacheSave = boardGroupsDiskCacheSave,
        )
    }
}
