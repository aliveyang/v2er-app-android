package me.ghui.v2er.v4.site.v2ex

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteTrafficGate
import javax.inject.Singleton

/**
 * 将 V2EX [ForumSite] 实例注册进 Hilt 多绑定集合，供 `SiteRegistry` 消费。
 */
@Module
@InstallIn(SingletonComponent::class)
object V2exSiteModule {

    @Provides
    @IntoSet
    @Singleton
    fun provideV2exSite(
        httpClientFactory: SiteHttpClientFactory,
        cookieStore: SiteCookieStore,
        challengeDetector: ChallengeDetector = ChallengeDetector(),
        trafficGate: SiteTrafficGate = SiteTrafficGate(),
    ): ForumSite {
        cookieStore.registerSiteHost(SiteId.V2EX, V2exSiteConfig.BASE_URL)
        cookieStore.registerSiteHost(SiteId.V2EX, V2exSiteConfig.ALT_BASE_URL)
        return V2exForumSite(
            httpClientFactory = httpClientFactory,
            cookieStore = cookieStore,
            challengeDetector = challengeDetector,
            trafficGate = trafficGate,
        )
    }
}
