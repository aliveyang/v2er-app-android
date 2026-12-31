package me.ghui.v2er.v4.core.network

import android.content.Context
import dagger.BindsOptionalOf
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import me.ghui.v2er.v3.core.network.client.HttpClientFactory
import me.ghui.v2er.v4.core.forum.SiteId
import java.util.Optional
import javax.inject.Singleton

/**
 * Hilt bindings for the v4 multi-site networking stack.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class V4NetworkModule {

    @BindsOptionalOf
    abstract fun bindOptionalSiteNetworkConfigProvider(): SiteNetworkConfigProvider

    companion object {

        private const val COOKIE_PREFS_NAME = "v4_site_cookies"
        private const val SECRET_PREFS_NAME = "v4_site_secrets"
        private const val V2EX_BASE_URL = "https://www.v2ex.com"
        private const val LINUXDO_BASE_URL = "https://linux.do"

        @Provides
        @Singleton
        fun provideSiteUserAgentProvider(): SiteUserAgentProvider = SiteUserAgentProvider()

        @Provides
        @Singleton
        fun provideSiteTrafficGate(): SiteTrafficGate = SiteTrafficGate()

        @Provides
        @Singleton
        fun provideSiteSessionGeneration(): SiteSessionGeneration = SiteSessionGeneration()

        @Provides
        @Singleton
        fun provideSiteCookieStore(
            @ApplicationContext context: Context,
            sessionGeneration: SiteSessionGeneration,
        ): SiteCookieStore = SiteCookieStore(
            persistence = EncryptedSiteCookiePersistence(
                context.getSharedPreferences(COOKIE_PREFS_NAME, Context.MODE_PRIVATE),
            ),
            webViewBridge = AndroidSiteWebViewBridge(),
            sessionGeneration = sessionGeneration,
        ).apply {
            registerSiteHost(SiteId.V2EX, V2EX_BASE_URL)
            registerSiteHost(SiteId.LINUX_DO, LINUXDO_BASE_URL)
        }

        @Provides
        @Singleton
        fun provideSiteSecretStore(
            @ApplicationContext context: Context,
        ): SiteSecretStore = SiteSecretStore(
            context.getSharedPreferences(SECRET_PREFS_NAME, Context.MODE_PRIVATE),
        )

        @Provides
        @Singleton
        fun provideChallengeBridge(
            sessionGeneration: SiteSessionGeneration,
        ): ChallengeBridge = ChallengeBridge(sessionGeneration)

        @Provides
        @Singleton
        fun provideSiteHttpClientFactory(
            cookieStore: SiteCookieStore,
            userAgentProvider: SiteUserAgentProvider,
            httpClientFactory: HttpClientFactory,
            sessionGeneration: SiteSessionGeneration,
            optionalSiteNetworkConfigProvider: Optional<SiteNetworkConfigProvider>,
        ): SiteHttpClientFactory {
            val perSiteProvider = optionalSiteNetworkConfigProvider.orElse(null)
            return if (perSiteProvider != null) {
                SiteHttpClientFactory(
                    cookieStore = cookieStore,
                    userAgentProvider = userAgentProvider,
                    proxySelector = httpClientFactory.sharedProxySelector,
                    dns = httpClientFactory.sharedDns,
                    siteNetworkConfigProvider = perSiteProvider,
                    sessionGeneration = sessionGeneration,
                )
            } else {
                SiteHttpClientFactory(
                    cookieStore = cookieStore,
                    userAgentProvider = userAgentProvider,
                    proxySelector = httpClientFactory.sharedProxySelector,
                    dns = httpClientFactory.sharedDns,
                    sessionGeneration = sessionGeneration,
                )
            }
        }
    }
}
