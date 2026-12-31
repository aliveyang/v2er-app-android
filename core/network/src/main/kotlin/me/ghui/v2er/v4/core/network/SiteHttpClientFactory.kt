package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import java.net.ProxySelector
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/**
 * Builds and caches one isolated [OkHttpClient] per [SiteId]. Each client binds that site's
 * [okhttp3.CookieJar], isolated connection pool, and User-Agent interceptor driven by
 * [SiteUserAgentProvider], while optionally sharing app-level proxy/DoH routing.
 */
@Singleton
class SiteHttpClientFactory internal constructor(
    private val cookieStore: SiteCookieStore,
    private val userAgentProvider: SiteUserAgentProvider,
    private val proxySelector: ProxySelector?,
    private val dns: Dns?,
) {
    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
    ) : this(cookieStore, userAgentProvider, null, null)

    private val clients = ConcurrentHashMap<String, OkHttpClient>()

    fun clientFor(siteId: SiteId, baseUrl: String): OkHttpClient {
        cookieStore.registerSiteHost(siteId, baseUrl)
        return clients.getOrPut(siteId.value) {
            val userAgentInterceptor = Interceptor { chain ->
                val original = chain.request()
                val request = if (original.header(SiteImageInterceptor.HEADER_USER_AGENT).isNullOrBlank()) {
                    original.newBuilder()
                        .header(SiteImageInterceptor.HEADER_USER_AGENT, userAgentProvider.userAgentFor(siteId))
                        .build()
                } else {
                    original
                }
                chain.proceed(request)
            }
            OkHttpClient.Builder()
                .cookieJar(cookieStore.cookieJarFor(siteId))
                .apply {
                    proxySelector?.let { proxySelector(it) }
                    dns?.let { dns(it) }
                }
                .addInterceptor(userAgentInterceptor)
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(true)
                .followSslRedirects(false)
                .build()
        }
    }

    fun evictAll() {
        clients.values.forEach { client ->
            runCatching { client.connectionPool.evictAll() }
        }
    }

    /**
     * Wraps a base client (typically Coil's image client) with [SiteImageInterceptor] so images
     * served from a registered site host receive that site's cookies and User-Agent.
     *
     * Registered as a network interceptor so each redirect hop is evaluated independently
     * against its real request URL; manually injected site cookies are never carried over to a
     * cross-domain redirect target.
     */
    fun createMultiSiteImageClient(baseClient: OkHttpClient): OkHttpClient =
        baseClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .addNetworkInterceptor(SiteImageInterceptor(cookieStore, userAgentProvider))
            .build()

    companion object {
        const val CONNECT_TIMEOUT_SECONDS = 15L
        const val READ_TIMEOUT_SECONDS = 20L
        const val WRITE_TIMEOUT_SECONDS = 20L
        const val CALL_TIMEOUT_SECONDS = 45L
    }
}
