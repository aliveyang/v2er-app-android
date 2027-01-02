package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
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
import java.lang.ref.WeakReference
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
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
    ) : this(
        cookieStore = cookieStore,
        userAgentProvider = userAgentProvider,
        proxySelector = null,
        dns = null,
        siteNetworkConfigProvider = null,
        sessionGeneration = cookieStore.sessionGenerationRef ?: SiteSessionGeneration(),
    )

    constructor(
        cookieStore: SiteCookieStore,
        userAgentProvider: SiteUserAgentProvider,
        siteNetworkConfigProvider: SiteNetworkConfigProvider,
    ) : this(
        cookieStore = cookieStore,
        userAgentProvider = userAgentProvider,
        proxySelector = null,
        dns = null,
        siteNetworkConfigProvider = siteNetworkConfigProvider,
        sessionGeneration = cookieStore.sessionGenerationRef ?: SiteSessionGeneration(),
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

    private data class ClientKey(
        val siteId: String,
        val supportsMirrorRewrite: Boolean,
    )

    private val clients = ConcurrentHashMap<ClientKey, OkHttpClient>()
    private val imageClients = CopyOnWriteArrayList<WeakReference<OkHttpClient>>()
    private val siteDohHolders = ConcurrentHashMap<String, AtomicReference<DohHolder?>>()
    private val siteDohLocks = ConcurrentHashMap<String, Any>()

    /**
     * Cookie-less client for third-party endpoints (for example `SoV2exService`). Reuses the base
     * proxy/DNS/timeouts but never attaches a site [CookieJar] or site interceptors.
     */
    private val publicClientLazy: Lazy<OkHttpClient> = lazy {
        val effectiveProxySelector = proxySelector
            ?: siteNetworkConfigProvider?.let { createGlobalProxySelector(it) }
        val effectiveDns = dns
            ?: siteNetworkConfigProvider?.let { createGlobalDns(it) }
        OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .apply {
                effectiveProxySelector?.let { proxySelector(it) }
                effectiveDns?.let { dns(it) }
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

    val publicClient: OkHttpClient
        get() = publicClientLazy.value

    fun clientFor(
        siteId: SiteId,
        baseUrl: String,
        supportsMirrorRewrite: Boolean = false,
    ): OkHttpClient {
        cookieStore.registerSiteHost(siteId, baseUrl)
        return clients.getOrPut(ClientKey(siteId.value, supportsMirrorRewrite)) {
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
                    val redirectConfigProvider = if (useSiteRequestInterceptor) {
                        NetworkConfigProvider { siteNetworkConfigProvider!!.effectiveConfigFor(siteId) }
                    } else {
                        NetworkConfigProvider { NetworkExitConfig() }
                    }
                    addInterceptor(SiteRequestInterceptor(redirectConfigProvider))
                }
                .addInterceptor(userAgentInterceptor)
                .apply { createLoggingInterceptor()?.let { addInterceptor(it) } }
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
        }
    }

    /**
     * Cancels all in-flight and queued requests belonging to [siteId]'s OkHttp dispatcher.
     */
    fun cancelRequestsFor(siteId: SiteId) {
        for ((key, client) in clients) {
            if (key.siteId == siteId.value) {
                client.dispatcher.cancelAll()
            }
        }
    }

    fun evict(siteId: SiteId) {
        for ((key, client) in clients) {
            if (key.siteId == siteId.value) {
                runCatching { client.connectionPool.evictAll() }
            }
        }
        evictImageClients()
        siteDohHolders[siteId.value]?.getAndSet(null)?.let { old ->
            shutdownBootstrapClient(old.bootstrapClient)
        }
    }

    fun evictAll() {
        clients.values.forEach { client ->
            runCatching { client.connectionPool.evictAll() }
        }
        if (publicClientLazy.isInitialized()) {
            runCatching { publicClient.connectionPool.evictAll() }
        }
        evictImageClients()
        siteDohHolders.values.forEach { ref ->
            ref.getAndSet(null)?.let { old ->
                shutdownBootstrapClient(old.bootstrapClient)
            }
        }
    }

    private fun shutdownBootstrapClient(client: OkHttpClient) {
        runCatching { client.connectionPool.evictAll() }
        runCatching { client.dispatcher.executorService.shutdown() }
    }

    private fun evictImageClients() {
        val dead = mutableListOf<WeakReference<OkHttpClient>>()
        for (ref in imageClients) {
            val client = ref.get()
            if (client == null) {
                dead += ref
            } else {
                runCatching { client.connectionPool.evictAll() }
            }
        }
        if (dead.isNotEmpty()) {
            imageClients.removeAll(dead.toSet())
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
            val fallbackHost = cookieStore.canonicalHostFor(siteId)
            val logicalUrl = if (fallbackHost != null) {
                SiteEndpoint.logicalUrl(url, config, fallbackHost = fallbackHost)
            } else {
                SiteEndpoint.logicalUrl(url, config)
            }
            return delegate.loadForRequest(logicalUrl)
        }

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (!url.isHttps) return
            val config = provider.effectiveConfigFor(siteId)
            val fallbackHost = cookieStore.canonicalHostFor(siteId)
            val logicalUrl = if (fallbackHost != null) {
                SiteEndpoint.logicalUrl(url, config, fallbackHost = fallbackHost)
            } else {
                SiteEndpoint.logicalUrl(url, config)
            }
            val normalizedCookies = if (logicalUrl.host.equals(url.host, ignoreCase = true) &&
                logicalUrl.encodedPath == url.encodedPath
            ) {
                cookies
            } else {
                cookies.map { cookie ->
                    if (cookie.domain.equals(url.host, ignoreCase = true) ||
                        url.host.endsWith(".${cookie.domain}", ignoreCase = true)
                    ) {
                        val logicalPath = SiteEndpoint.logicalCookiePath(cookie.path, config)
                        Cookie.Builder()
                            .name(cookie.name)
                            .value(cookie.value)
                            .path(logicalPath)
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

    private fun createGlobalProxySelector(
        provider: SiteNetworkConfigProvider,
    ): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> =
            selectProxy(provider.globalConfig(), uri, getDefault())

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            if (!provider.globalConfig().hasValidProxy) {
                val fallback = getDefault()
                if (fallback != null && fallback !== this) {
                    runCatching { fallback.connectFailed(uri, sa, ioe) }
                }
            }
        }
    }

    private fun createGlobalDns(
        provider: SiteNetworkConfigProvider,
    ): Dns = Dns { hostname ->
        lookupSiteDns(GLOBAL_DOH_SITE_ID, provider.globalConfig(), hostname)
    }

    private fun createSiteProxySelector(
        siteId: SiteId,
        provider: SiteNetworkConfigProvider,
    ): ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> =
            selectProxy(provider.effectiveConfigFor(siteId), uri, getDefault())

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
                return selectProxy(
                    provider.effectiveConfigFor(siteId),
                    uri,
                    getDefault(),
                )
            }
            return fallback?.select(uri) ?: selectProxy(provider.globalConfig(), uri, getDefault())
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            val siteId = uri?.host?.let { cookieStore.findSiteIdForHost(it) }
            val config = siteId?.let { provider.effectiveConfigFor(it) } ?: provider.globalConfig()
            if (!config.hasValidProxy) {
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
        fallback: Dns?,
    ): Dns = Dns { hostname ->
        val siteId = cookieStore.findSiteIdForHost(hostname)
        if (siteId == null) {
            fallback?.lookup(hostname) ?: lookupSiteDns(GLOBAL_DOH_SITE_ID, provider.globalConfig(), hostname)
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
            normalizeProxyHost(config.proxyHost).equals(hostname, ignoreCase = true)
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

        val bootstrapAddresses: List<InetAddress> = if (config.hasValidProxy) {
            // 配置代理时尽量尝试系统解析作为 bootstrap 加速，解析失败时不直接放弃，交给代理通道连接 DoH。
            runCatching { Dns.SYSTEM.lookup(endpoint.host) }.getOrDefault(emptyList())
        } else {
            try {
                Dns.SYSTEM.lookup(endpoint.host)
            } catch (_: UnknownHostException) {
                return null
            }
        }

        val lock = siteDohLocks.computeIfAbsent(siteId.value) { Any() }
        synchronized(lock) {
            val rechecked = holderRef.get()
            if (rechecked != null && rechecked.matches(url, config)) {
                return rechecked.resolver
            }
            val fixedProxySelector = object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> =
                    selectProxy(config, uri, getDefault())

                override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
            }
            val bootstrap = OkHttpClient.Builder()
                .dns(Dns.SYSTEM)
                .proxySelector(fixedProxySelector)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .callTimeout(8, TimeUnit.SECONDS)
                .build()
            val resolverBuilder = DnsOverHttps.Builder()
                .client(bootstrap)
                .url(endpoint)
                .includeIPv6(true)
            if (bootstrapAddresses.isNotEmpty()) {
                resolverBuilder.bootstrapDnsHosts(bootstrapAddresses)
            }
            val resolver = resolverBuilder.build()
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
            prev?.let { shutdownBootstrapClient(it.bootstrapClient) }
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
    fun createMultiSiteImageClient(baseClient: OkHttpClient? = null): OkHttpClient =
        createMultiSiteImageClient(baseClient = baseClient, enforcePublicAddresses = true)

    internal fun createMultiSiteImageClient(
        baseClient: OkHttpClient? = null,
        enforcePublicAddresses: Boolean,
    ): OkHttpClient {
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
        val fallbackDns = dns ?: baseClient?.dns
        val rawDns = if (provider != null) {
            builder.proxySelector(createHostRoutingProxySelector(provider, fallbackProxySelector))
            createHostRoutingDns(provider, fallbackDns)
        } else {
            fallbackProxySelector?.let { builder.proxySelector(it) }
            fallbackDns ?: Dns.SYSTEM
        }
        val proxyBypassHostsProvider: () -> Set<String> = {
            buildSet {
                provider?.globalConfig()?.takeIf { it.hasValidProxy }
                    ?.let { add(normalizeProxyHost(it.proxyHost)) }
                val knownSites = buildSet {
                    add(SiteId.V2EX)
                    add(SiteId.LINUX_DO)
                    addAll(cookieStore.registeredSiteIds())
                }
                for (siteId in knownSites) {
                    provider?.effectiveConfigFor(siteId)?.takeIf { it.hasValidProxy }
                        ?.let { add(normalizeProxyHost(it.proxyHost)) }
                }
            }
        }
        val effectiveDns = if (enforcePublicAddresses) {
            ImageNetworkGuard.wrapDns(rawDns, proxyBypassHostsProvider)
        } else {
            rawDns
        }
        fun validateImageTargetUrl(url: okhttp3.HttpUrl) {
            ImageNetworkGuard.validateTargetUrl(url)
            val normalizedHost = url.host.trim().lowercase(java.util.Locale.ROOT).trimEnd('.')
            val bypassHosts = proxyBypassHostsProvider()
            if (bypassHosts.any { it.equals(normalizedHost, ignoreCase = true) }) {
                // 允许 OkHttp 连接私网/本地域名代理本身，但禁止图片请求把该域名当作目标地址绕过 DNS 守卫；
                // 混合解析包含任意私网地址即拒绝，防止双栈/多记录绕过。
                val resolved = runCatching { rawDns.lookup(normalizedHost) }.getOrNull()
                if (resolved.isNullOrEmpty() || resolved.any(ImageNetworkGuard::isBlockedAddress)) {
                    throw BlockedImageTargetException("Blocked proxy host target for image request: $normalizedHost")
                }
            }
        }
        builder.dns(effectiveDns)
        builder.addInterceptor { chain ->
            val request = chain.request()
            if (enforcePublicAddresses) {
                validateImageTargetUrl(request.url)
            }
            val initialSiteId = cookieStore.findSiteIdForHost(request.url.host)
            val tagged = request.newBuilder()
                .tag(ImageInitialSiteTag::class.java, ImageInitialSiteTag(initialSiteId))
                .build()
            chain.proceed(tagged)
        }
        if (enforcePublicAddresses) {
            // 对每一跳（含重定向目标）在发包前校验目标 URL，防止 HTTP 代理或 bypassHosts 绕过 DNS 拦截。
            builder.addNetworkInterceptor { chain ->
                validateImageTargetUrl(chain.request().url)
                chain.proceed(chain.request())
            }
        }
        builder.addNetworkInterceptor(
            SiteImageInterceptor(
                cookieStore = cookieStore,
                userAgentProvider = userAgentProvider,
                siteNetworkConfigProvider = provider,
            ),
        )
        createLoggingInterceptor()?.let { builder.addNetworkInterceptor(it) }
        val built = builder.build()
        imageClients.removeIf { it.get() == null }
        imageClients.add(WeakReference(built))
        return built
    }

    private fun createLoggingInterceptor(): Interceptor? {
        if (!enableVerboseLogging) return null
        return HttpLoggingInterceptor { message ->
            logger(SensitiveLogRedactor.redact(message))
        }.apply {
            level = HttpLoggingInterceptor.Level.HEADERS
            redactHeader("Authorization")
            redactHeader("Proxy-Authorization")
            redactHeader("User-Api-Key")
            redactHeader("Api-Key")
            redactHeader("X-Api-Key")
            redactHeader("X-CSRF-Token")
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
            val previousTag = sessionGeneration.pushThreadRequestTag(tag)
            val response = try {
                chain.proceed(request)
            } finally {
                sessionGeneration.restoreThreadRequestTag(previousTag)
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

        private val GLOBAL_DOH_SITE_ID = SiteId("__global__")

        internal fun normalizeProxyHost(rawHost: String): String {
            val trimmed = rawHost.trim().trimEnd('.')
            return if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length > 2) {
                trimmed.substring(1, trimmed.length - 1)
            } else {
                trimmed
            }
        }

        internal fun selectProxy(
            config: NetworkExitConfig,
            uri: URI?,
            fallbackSelector: ProxySelector?,
        ): List<Proxy> {
            if (!config.hasValidProxy) {
                if (fallbackSelector != null) {
                    val proxies = runCatching { fallbackSelector.select(uri) }.getOrNull()
                    if (!proxies.isNullOrEmpty()) return proxies
                }
                return listOf(Proxy.NO_PROXY)
            }
            val type = when (config.proxyType) {
                ProxyType.HTTP -> Proxy.Type.HTTP
                ProxyType.SOCKS5 -> Proxy.Type.SOCKS
            }
            val host = normalizeProxyHost(config.proxyHost)
            val address = InetSocketAddress.createUnresolved(host, config.proxyPort)
            return listOf(Proxy(type, address))
        }
    }
}
