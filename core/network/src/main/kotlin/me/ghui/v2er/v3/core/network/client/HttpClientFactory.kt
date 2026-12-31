package me.ghui.v2er.v3.core.network.client

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import okhttp3.ConnectionPool
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Builds and manages the three OkHttp 5 client presets (`apiClient`, `imageClient`, `uploadClient`)
 * with dynamic HTTP/SOCKS5 proxy (including IPv6 literals), DoH, and connection eviction.
 */
class HttpClientFactory(
    private val configProvider: NetworkConfigProvider,
    private val cookieJar: V2erCookieJar,
    private val enableVerboseLogging: Boolean = false,
    private val logger: (String) -> Unit = {},
) {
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

    private val dohHolder = AtomicReference<DohHolder?>(null)
    private val dohLock = Any()

    private val dynamicProxySelector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> =
            selectProxy(configProvider.currentConfig(), uri, getDefault())

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            if (!configProvider.currentConfig().hasValidProxy) {
                val fallback = getDefault()
                if (fallback != null && fallback !== this) {
                    runCatching { fallback.connectFailed(uri, sa, ioe) }
                }
            }
        }
    }

    private val dynamicDns: Dns = Dns { hostname ->
        val config = configProvider.currentConfig()
        if (config.hasValidProxy && normalizeProxyHost(config.proxyHost).equals(hostname, ignoreCase = true)) {
            return@Dns Dns.SYSTEM.lookup(hostname)
        }
        val dohUrl = config.dohUrl.trim()
        if (dohUrl.isEmpty()) {
            return@Dns Dns.SYSTEM.lookup(hostname)
        }
        val resolver = getOrCreateDohResolver(dohUrl, config)
        resolver?.lookup(hostname) ?: Dns.SYSTEM.lookup(hostname)
    }

    val sharedProxySelector: ProxySelector
        get() = dynamicProxySelector

    val sharedDns: Dns
        get() = dynamicDns

    private val defaultUaInterceptor = Interceptor { chain ->
        val req = chain.request()
        val withUa = if (req.header(V2exConstants.HEADER_USER_AGENT).isNullOrBlank()) {
            req.newBuilder()
                .header(V2exConstants.HEADER_USER_AGENT, V2exConstants.WAP_USER_AGENT)
                .build()
        } else {
            req
        }
        chain.proceed(withUa)
    }

    private fun createLoggingInterceptor(level: HttpLoggingInterceptor.Level): Interceptor? {
        if (!enableVerboseLogging) return null
        return HttpLoggingInterceptor { message ->
            logger(SensitiveLogRedactor.redact(message))
        }.apply {
            this.level = level
            redactHeader("Authorization")
            redactHeader("Cookie")
            redactHeader("Set-Cookie")
        }
    }

    private val captchaOnlyCookieJar: CookieJar = object : CookieJar {
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (url.encodedPath.contains("_captcha")) {
                cookieJar.saveFromResponse(url, cookies)
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            if (url.encodedPath.contains("_captcha")) {
                cookieJar.loadForRequest(url)
            } else {
                emptyList()
            }
    }

    val apiClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(API_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(API_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(API_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(API_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .cookieJar(cookieJar)
            .proxySelector(dynamicProxySelector)
            .dns(dynamicDns)
            .retryOnConnectionFailure(true)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(SiteRequestInterceptor(configProvider))
            .addInterceptor(defaultUaInterceptor)
            .apply {
                createLoggingInterceptor(HttpLoggingInterceptor.Level.BASIC)?.let { addInterceptor(it) }
            }
            .build()
    }

    val imageClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(IMAGE_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(IMAGE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(IMAGE_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(IMAGE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .connectionPool(ConnectionPool(10, 5, TimeUnit.MINUTES))
            .dispatcher(Dispatcher().apply { maxRequestsPerHost = 8 })
            .cookieJar(captchaOnlyCookieJar)
            .proxySelector(dynamicProxySelector)
            .dns(dynamicDns)
            .retryOnConnectionFailure(true)
            .followRedirects(false)
            .followSslRedirects(false)
            .addInterceptor(SiteRequestInterceptor(configProvider))
            .addInterceptor(defaultUaInterceptor)
            .build()
    }

    val uploadClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .proxySelector(dynamicProxySelector)
            .dns(dynamicDns)
            .retryOnConnectionFailure(true)
            .apply {
                createLoggingInterceptor(HttpLoggingInterceptor.Level.BASIC)?.let { addInterceptor(it) }
            }
            .build()
    }

    fun evictConnections() {
        apiClient.connectionPool.evictAll()
        imageClient.connectionPool.evictAll()
        uploadClient.connectionPool.evictAll()
        val oldDoh = dohHolder.getAndSet(null)
        oldDoh?.bootstrapClient?.connectionPool?.evictAll()
    }

    private fun getOrCreateDohResolver(url: String, config: NetworkExitConfig): DnsOverHttps? {
        val current = dohHolder.get()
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

        synchronized(dohLock) {
            val rechecked = dohHolder.get()
            if (rechecked != null && rechecked.matches(url, config)) {
                return rechecked.resolver
            }
            val fixedProxySelector = object : ProxySelector() {
                override fun select(uri: URI?): List<Proxy> = selectProxy(config, uri, getDefault())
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
            val prev = dohHolder.getAndSet(next)
            prev?.bootstrapClient?.connectionPool?.evictAll()
            return resolver
        }
    }

    companion object {
        const val API_CONNECT_TIMEOUT_SECONDS = 10L
        const val API_READ_TIMEOUT_SECONDS = 12L
        const val API_WRITE_TIMEOUT_SECONDS = 12L
        const val API_CALL_TIMEOUT_SECONDS = 25L

        const val IMAGE_CONNECT_TIMEOUT_SECONDS = 10L
        const val IMAGE_READ_TIMEOUT_SECONDS = 15L
        const val IMAGE_WRITE_TIMEOUT_SECONDS = 15L
        const val IMAGE_CALL_TIMEOUT_SECONDS = 30L

        const val UPLOAD_TIMEOUT_SECONDS = 60L

        internal fun normalizeProxyHost(rawHost: String): String {
            val trimmed = rawHost.trim()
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
