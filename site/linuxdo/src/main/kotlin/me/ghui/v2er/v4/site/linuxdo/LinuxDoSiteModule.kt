package me.ghui.v2er.v4.site.linuxdo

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
    ): ForumSite {
        cookieStore.registerSiteHost(SiteId.LINUX_DO, LinuxDoSiteConfig.BASE_URL)
        return DiscourseForumSite(
            config = LinuxDoSiteConfig.config,
            httpClientFactory = httpClientFactory,
            challengeDetector = challengeDetector,
            cookieStore = cookieStore,
        )
    }
}
