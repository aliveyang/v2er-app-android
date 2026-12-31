package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.network.client.HttpClientFactory
import me.ghui.v2er.v3.core.network.client.NetworkConfigProvider
import me.ghui.v2er.v3.core.network.client.SensitiveLogRedactor
import me.ghui.v2er.v3.core.network.client.SiteEndpoint
import me.ghui.v2er.v3.core.network.client.SiteRequestInterceptor
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Singleton

/**
 * Raised when a response arrives after the site's session generation has advanced. It is an
 * [IOException] so OkHttp async calls report it through `onFailure` instead of crashing the process.
 */
class SessionGenerationChangedException(
    message: String = "Session generation changed",
) : IOException(message)

/**
 * Builds and caches one isolated [OkHttpClient] per [SiteId]. Each client binds that site's
 * [okhttp3.CookieJar], isolated connection pool, per-site [ProxySelector] / DoH [Dns], and
 * User-Agent interceptor driven by [SiteUserAgentProvider].
 */
@Singleton
class SiteHttpClientFactory internal constructor(
    private val cookieStore: SiteCookieStore,
    private val userAgentProvider: SiteUserAgentProvider,
    private val proxySelector: ProxySelector?,
    private val dns: Dns?,
    private val siteNetworkConfigProvider: SiteNetworkConfigProvider? = null,
    private val sessionGeneration: SiteSessionGeneration = SiteSessionGeneration(),
    private val enableVerboseLogging: Boolean = false,
    private val logger: (String) -> Unit = {},
) {
    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
    ) : this(cookieStore, userAgentProvider, null, null, null)

    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
        siteNetworkConfigProvider: SiteNetworkConfigProvider,
    ) : this(
        cookieStore,
        userAgentProvider,
        null,
        null,
        siteNetworkConfigProvider,
        SiteSessionGeneration(),
    )

    private data class DohHolder(
        val dohUrl: String,
        val proxyEnabled: Boolean,
        val proxyType: ProxyType,
        val proxyHost: String,
        val proxyPort: Int,
        val bootstrapClient: OkHttpClient,
        val resolver: DnsOverHttps,
    ) {
        fun matches(url: String, config: NetworkExitConfig): Boolean =
            dohUrl == url &&
                proxyEnabled == config.proxyEnabled &&
                proxyType == config.proxyType &&
                proxyHost == config.proxyHost &&
                proxyPort == config.proxyPort
    }

    private val clients = ConcurrentHashMap<String, OkHttpClient>()
    private val siteDohHolders = ConcurrentHashMap<String, AtomicReference<DohHolder?>>()
    private val siteDohLocks = ConcurrentHashMap<String, Any>()

    /**
     * Cookie-less client for third-party endpoints (for example `SoV2exService`). Reuses the base
     * proxy/DNS/timeouts but never attaches a site [CookieJar] or site interceptors.
     */
    val publicClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .apply {
                proxySelector?.let { proxySelector(it) }
                dns?.let { dns(it) }
                createLoggingInterceptor()?.let { addInterceptor(it) }
            }
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    fun clientFor(
        siteId: SiteId,
        baseUrl: String,
        supportsMirrorRewrite: Boolean = false,
    ): OkHttpClient {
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
            val effectiveProxySelector = siteNetworkConfigProvider?.let { createSiteProxySelector(siteId, it) }
                ?: proxySelector
            val effectiveDns = siteNetworkConfigProvider?.let { createSiteDns(siteId, it) }
                ?: dns
            val useSiteRequestInterceptor = supportsMirrorRewrite && siteNetworkConfigProvider != null
            val rawCookieJar = cookieStore.cookieJarFor(siteId)
            val effectiveCookieJar = if (useSiteRequestInterceptor) {
                createMirrorAwareCookieJar(siteId, rawCookieJar, siteNetworkConfigProvider!!)
            } else {
                rawCookieJar
            }
            OkHttpClient.Builder()
                .cookieJar(effectiveCookieJar)
                .apply {
                    effectiveProxySelector?.let { proxySelector(it) }
                    effectiveDns?.let { dns(it) }
                    addInterceptor(SessionGenerationInterceptor(siteId, sessionGeneration))
                    if (useSiteRequestInterceptor) {
                        addInterceptor(
                            SiteRequestInterceptor(
                                NetworkConfigProvider { siteNetworkConfigProvider!!.effectiveConfigFor(siteId) },
                            ),
                        )
                    }
                }
                .addInterceptor(userAgentInterceptor)
                .apply { createLoggingInterceptor()?.let { addInterceptor(it) } }
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(!useSiteRequestInterceptor)
                .followSslRedirects(false)
                .build()
        }
    }

    /**
     * Cancels all in-flight and queued requests belonging to [siteId]'s OkHttp dispatcher.
     */
    fun cancelRequestsFor(siteId: SiteId) {
        clients[siteId.value]?.dispatcher?.cancelAll()
    }

    fun evict(siteId: SiteId) {
        clients[siteId.value]?.let { client ->
            runCatching { client.connectionPool.evictAll() }
        }
        siteDohHolders[siteId.value]?.getAndSet(null)?.let { old ->
            runCatching { old.bootstrapClient.connectionPool.evictAll() }
        }
    }

    fun evictAll() {
        clients.values.forEach { client ->
            runCatching { client.connectionPool.evictAll() }
        }
        siteDohHolders.values.forEach { ref ->
            ref.getAndSet(null)?.let { old ->
                runCatching { old.bootstrapClient.connectionPool.evictAll() }
            }
        }
    }

    internal fun createMirrorAwareCookieJar(
        siteId: SiteId,
        delegate: CookieJar,
        provider: SiteNetworkConfigProvider,
    ): CookieJar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (!url.isHttps) return emptyList()
            val config = provider.effectiveConfigFor(siteId)
            val logicalUrl = SiteEndpoint.logicalUrl(url, config)
            return delegate.loadForRequest(logicalUrl)
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (!url.isHttps) return
            val config = provider.effectiveConfigFor(siteId)
            val logicalUrl = SiteEndpoint.logicalUrl(url, config)
            val normalizedCookies = if (logicalUrl.host.equals(url.host, ignoreCase = true)) {
                cookies
            } else {
                cookies.map { cookie ->
                    if (cookie.domain.equals(url.host, ignoreCase = true) ||
                        url.host.endsWith(".${cookie.domain}", ignoreCase = true)
                    ) {
                        Cookie.Builder()
                            .name(cookie.name)
                            .value(cookie.value)
                            .path(cookie.path)
                            .apply {
                                if (cookie.hostOnly) hostOnlyDomain(logicalUrl.host) else domain(logicalUrl.host)
                                if (cookie.persistent) expiresAt(cookie.expiresAt)
                                if (cookie.secure) secure()
                                if (cookie.httpOnly) httpOnly()
                            }
                            .build()
                    } else {
                        cookie
                    }
                }
            }
            delegate.saveFromResponse(logicalUrl, normalizedCookies)
        }
    }

    private fun createSiteProxySelector(
        siteId: SiteId,
        provider: SiteNetworkConfigProvider,
    ): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> =
            HttpClientFactory.selectProxy(provider.effectiveConfigFor(siteId), uri, getDefault())

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            if (!provider.effectiveConfigFor(siteId).hasValidProxy) {
                val fallback = getDefault()
                if (fallback != null && fallback !== this) {
                    runCatching { fallback.connectFailed(uri, sa, ioe) }
                }
            }
        }
    }

    private fun createHostRoutingProxySelector(
        provider: SiteNetworkConfigProvider,
        fallback: ProxySelector?,
    ): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val siteId = uri?.host?.let { cookieStore.findSiteIdForHost(it) }
            if (siteId != null) {
                return HttpClientFactory.selectProxy(
                    provider.effectiveConfigFor(siteId),
                    uri,
                    getDefault(),
                )
            }
            return fallback?.select(uri) ?: listOf(Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            val siteId = uri?.host?.let { cookieStore.findSiteIdForHost(it) }
            val config = siteId?.let { provider.effectiveConfigFor(it) }
            if (config == null || !config.hasValidProxy) {
                val fallbackSelector = fallback ?: getDefault()
                if (fallbackSelector != null && fallbackSelector !== this) {
                    runCatching { fallbackSelector.connectFailed(uri, sa, ioe) }
                }
            }
        }
    }

    private fun createSiteDns(
        siteId: SiteId,
        provider: SiteNetworkConfigProvider,
    ): Dns = Dns { hostname ->
        lookupSiteDns(siteId, provider.effectiveConfigFor(siteId), hostname)
    }

    private fun createHostRoutingDns(
        provider: SiteNetworkConfigProvider,
        fallback: Dns,
    ): Dns = Dns { hostname ->
        val siteId = cookieStore.findSiteIdForHost(hostname)
        if (siteId == null) {
            fallback.lookup(hostname)
        } else {
            lookupSiteDns(siteId, provider.effectiveConfigFor(siteId), hostname)
        }
    }

    private fun lookupSiteDns(
        siteId: SiteId,
        config: NetworkExitConfig,
        hostname: String,
    ): List<InetAddress> {
        if (config.hasValidProxy &&
            HttpClientFactory.normalizeProxyHost(config.proxyHost).equals(hostname, ignoreCase = true)
        ) {
            return Dns.SYSTEM.lookup(hostname)
        }
        val dohUrl = config.dohUrl.trim()
        if (dohUrl.isEmpty()) {
            return Dns.SYSTEM.lookup(hostname)
        }
        val resolver = getOrCreateSiteDohResolver(siteId, dohUrl, config)
        return resolver?.lookup(hostname) ?: Dns.SYSTEM.lookup(hostname)
    }

    private fun getOrCreateSiteDohResolver(
        siteId: SiteId,
        url: String,
        config: NetworkExitConfig,
    ): DnsOverHttps? {
        val holderRef = siteDohHolders.computeIfAbsent(siteId.value) { AtomicReference(null) }
        val current = holderRef.get()
        if (current != null && current.matches(url, config)) {
            return current.resolver
        }
        val endpoint = url.toHttpUrlOrNull() ?: return null
        if (!endpoint.isHttps) return null

        val bootstrapAddresses: List<InetAddress> = try {
            Dns.SYSTEM.lookup(endpoint.host)
        } catch (_: UnknownHostException) {
            return null
        }

        val lock = siteDohLocks.computeIfAbsent(siteId.value) { Any() }
        synchronized(lock) {
            val rechecked = holderRef.get()
            if (rechecked != null && rechecked.matches(url, config)) {
                return rechecked.resolver
            }
            val fixedProxySelector = object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> =
                    HttpClientFactory.selectProxy(config, uri, getDefault())

                override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
            }
            val bootstrap = OkHttpClient.Builder()
                .dns(Dns.SYSTEM)
                .proxySelector(fixedProxySelector)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .build()
            val resolver = DnsOverHttps.Builder()
                .client(bootstrap)
                .url(endpoint)
                .bootstrapDnsHosts(bootstrapAddresses)
                .includeIPv6(true)
                .build()
            val next = DohHolder(
                dohUrl = url,
                proxyEnabled = config.proxyEnabled,
                proxyType = config.proxyType,
                proxyHost = config.proxyHost,
                proxyPort = config.proxyPort,
                bootstrapClient = bootstrap,
                resolver = resolver,
            )
            val prev = holderRef.getAndSet(next)
            prev?.bootstrapClient?.connectionPool?.evictAll()
            return resolver
        }
    }

    /**
     * Builds an independent image [OkHttpClient] for Coil. It does not inherit v3 interceptors,
     * cookie jars, redirect policies or connection pool from any base client. Redirects are
     * followed but HTTPS -> HTTP downgrade redirects are rejected. Proxy/DoH routing is resolved
     * dynamically per target host via [siteNetworkConfigProvider], with unregistered hosts using
     * the base/default configuration.
     *
     * The optional [baseClient] parameter is kept for source compatibility only; its DNS and
     * proxy selector are used as the unmatched-host fallback when no per-site provider exists.
     */
    fun createMultiSiteImageClient(baseClient: OkHttpClient? = null): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(false)
            .connectionPool(
                ConnectionPool(IMAGE_MAX_IDLE_CONNECTIONS, IMAGE_KEEP_ALIVE_MINUTES, TimeUnit.MINUTES),
            )
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = IMAGE_MAX_REQUESTS_PER_HOST })
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        val provider = siteNetworkConfigProvider
        val fallbackProxySelector = proxySelector ?: baseClient?.proxySelector
        val fallbackDns = dns ?: baseClient?.dns ?: Dns.SYSTEM
        if (provider != null) {
            builder.proxySelector(createHostRoutingProxySelector(provider, fallbackProxySelector))
            builder.dns(createHostRoutingDns(provider, fallbackDns))
        } else {
            fallbackProxySelector?.let { builder.proxySelector(it) }
            builder.dns(fallbackDns)
        }
        builder.addNetworkInterceptor(
            SiteImageInterceptor(
                cookieStore = cookieStore,
                userAgentProvider = userAgentProvider,
                siteNetworkConfigProvider = provider,
            ),
        )
        createLoggingInterceptor()?.let { builder.addNetworkInterceptor(it) }
        return builder.build()
    }

    private fun createLoggingInterceptor(): Interceptor? {
        if (!enableVerboseLogging) return null
        return HttpLoggingInterceptor { message ->
            logger(SensitiveLogRedactor.redact(message))
        }.apply {
            level = HttpLoggingInterceptor.Level.HEADERS
            redactHeader("Authorization")
            redactHeader("Cookie")
            redactHeader("Set-Cookie")
        }
    }

    private class SessionGenerationInterceptor(
        private val siteId: SiteId,
        private val sessionGeneration: SiteSessionGeneration,
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val original = chain.request()
            val existingTag = original.tag(RequestSessionTag::class.java)
            val tag = existingTag ?: RequestSessionTag(
                siteId = siteId,
                sessionGen = sessionGeneration.currentSessionGen(siteId),
                clearanceGen = sessionGeneration.currentClearanceGen(siteId),
            )
            val request = if (existingTag == null) {
                original.newBuilder()
                    .tag(RequestSessionTag::class.java, tag)
                    .build()
            } else {
                original
            }
            sessionGeneration.setThreadRequestTag(tag)
            val response = try {
                chain.proceed(request)
            } finally {
                sessionGeneration.clearThreadRequestTag()
            }
            if (tag.sessionGen != sessionGeneration.currentSessionGen(siteId)) {
                response.close()
                throw SessionGenerationChangedException()
            }
            return response
        }
    }

    companion object {
        const val CONNECT_TIMEOUT_SECONDS = 15L
        const val READ_TIMEOUT_SECONDS = 20L
        const val WRITE_TIMEOUT_SECONDS = 20L
        const val CALL_TIMEOUT_SECONDS = 45L

        const val IMAGE_MAX_IDLE_CONNECTIONS = 10
        const val IMAGE_KEEP_ALIVE_MINUTES = 5L
        const val IMAGE_MAX_REQUESTS_PER_HOST = 8
    }
}
