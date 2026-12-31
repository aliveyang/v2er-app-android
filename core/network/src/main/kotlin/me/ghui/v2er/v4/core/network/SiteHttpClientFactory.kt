package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.network.client.HttpClientFactory
import me.ghui.v2er.v3.core.network.client.NetworkConfigProvider
import me.ghui.v2er.v3.core.network.client.SiteEndpoint
import me.ghui.v2er.v3.core.network.client.SiteRequestInterceptor
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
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
) {
    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
    ) : this(cookieStore, userAgentProvider, null, null, null)

    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
        siteNetworkConfigProvider: SiteNetworkConfigProvider,
    ) : this(cookieStore, userAgentProvider, null, null, siteNetworkConfigProvider)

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
                    if (useSiteRequestInterceptor) {
                        addInterceptor(
                            SiteRequestInterceptor(
                                NetworkConfigProvider { siteNetworkConfigProvider!!.effectiveConfigFor(siteId) },
                            ),
                        )
                    }
                }
                .addInterceptor(userAgentInterceptor)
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

    private fun createMirrorAwareCookieJar(
        siteId: SiteId,
        delegate: CookieJar,
        provider: SiteNetworkConfigProvider,
    ): CookieJar = object : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val config = provider.effectiveConfigFor(siteId)
            val logicalUrl = SiteEndpoint.logicalUrl(url, config)
            return delegate.loadForRequest(logicalUrl)
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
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
                            .expiresAt(cookie.expiresAt)
                            .path(cookie.path)
                            .apply {
                                if (cookie.hostOnly) hostOnlyDomain(logicalUrl.host) else domain(logicalUrl.host)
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

    private fun createSiteDns(
        siteId: SiteId,
        provider: SiteNetworkConfigProvider,
    ): Dns = Dns { hostname ->
        val config = provider.effectiveConfigFor(siteId)
        if (config.hasValidProxy && HttpClientFactory.normalizeProxyHost(config.proxyHost).equals(hostname, ignoreCase = true)) {
            return@Dns Dns.SYSTEM.lookup(hostname)
        }
        val dohUrl = config.dohUrl.trim()
        if (dohUrl.isEmpty()) {
            return@Dns Dns.SYSTEM.lookup(hostname)
        }
        val resolver = getOrCreateSiteDohResolver(siteId, dohUrl, config)
        resolver?.lookup(hostname) ?: Dns.SYSTEM.lookup(hostname)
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
