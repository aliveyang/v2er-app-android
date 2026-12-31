package me.ghui.v2er.v4.core.network

import android.content.Context
import dagger.BindsOptionalOf
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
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
        fun provideJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            encodeDefaults = true
        }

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
            persistDebounceMs = SiteCookieStore.DEFAULT_PERSIST_DEBOUNCE_MS,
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
            sessionGeneration: SiteSessionGeneration,
            optionalSiteNetworkConfigProvider: Optional<SiteNetworkConfigProvider>,
        ): SiteHttpClientFactory {
            val perSiteProvider = optionalSiteNetworkConfigProvider.orElse(null)
            return SiteHttpClientFactory(
                cookieStore = cookieStore,
                userAgentProvider = userAgentProvider,
                proxySelector = null,
                dns = null,
                siteNetworkConfigProvider = perSiteProvider,
                sessionGeneration = sessionGeneration,
            )
        }
    }
}
