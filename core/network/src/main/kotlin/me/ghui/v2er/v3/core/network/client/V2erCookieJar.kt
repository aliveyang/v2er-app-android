package me.ghui.v2er.v3.core.network.client

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Abstraction over Android [CookieManager] so [V2erCookieJar] can be unit-tested on the JVM.
 */
interface WebViewCookieBridge {
    fun getCookie(url: String): String?
    fun setCookie(url: String, cookieHeader: String)
    fun removeAllCookies()
    fun flush()
}

class AndroidWebViewCookieBridge : WebViewCookieBridge {
    private val manager: CookieManager? by lazy {
        runCatching { CookieManager.getInstance() }.getOrNull()
    }
    private val ioExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "v2er-cookie-io").apply { isDaemon = true }
    }
    private val flushLock = Any()
    private var pendingFlush: ScheduledFuture<*>? = null

    override fun getCookie(url: String): String? =
        runCatching {
            ioExecutor.submit<String?> {
                runCatching { manager?.getCookie(url) }.getOrNull()
            }.get(1_500L, TimeUnit.MILLISECONDS)
        }.getOrNull()

    override fun setCookie(url: String, cookieHeader: String) {
        ioExecutor.execute {
            runCatching { manager?.setCookie(url, cookieHeader) }
        }
    }

    override fun removeAllCookies() {
        synchronized(flushLock) {
            pendingFlush?.cancel(false)
            pendingFlush = null
        }
        ioExecutor.execute {
            runCatching {
                manager?.removeAllCookies(null)
                manager?.flush()
            }
        }
    }

    override fun flush() {
        synchronized(flushLock) {
            pendingFlush?.cancel(false)
            pendingFlush = ioExecutor.schedule(
                { runCatching { manager?.flush() } },
                FLUSH_DEBOUNCE_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    private companion object {
        const val FLUSH_DEBOUNCE_MS = 500L
    }
}

/**
 * OkHttp [CookieJar] backed by an in-memory store synchronized with Android WebView's
 * [CookieManager], with support for mirror-origin cookie mirroring and clearing.
 *
 * Hot path reads only from the in-memory store once an origin has been hydrated from WebView;
 * WebView writes and flushes are invoked outside the in-memory lock.
 */
class V2erCookieJar(
    private val configProvider: NetworkConfigProvider,
    private val webViewBridge: WebViewCookieBridge = AndroidWebViewCookieBridge(),
) : CookieJar {

    private val lock = Any()
    private val store = LinkedHashMap<String, MutableMap<String, Cookie>>()
    private val hydratedOrigins = HashSet<String>()
    private val generation = AtomicLong(0L)

    fun cookieGeneration(): Long = generation.get()

    /**
     * Explicitly pulls cookies from WebView [CookieManager] into the in-memory store
     * (e.g. during cold start warmup or immediately after Google OAuth WebView login).
     */
    fun syncFromWebView() {
        val urls = buildList {
            V2exConstants.BASE_URL.toHttpUrlOrNull()?.let { add(it) }
            V2exConstants.LOGIN_BASE_URL.toHttpUrlOrNull()?.let { add(it) }
            configProvider.currentConfig().mirrorOrigin.trim().toHttpUrlOrNull()?.let { add(it) }
        }.distinctBy { originKey(it) }

        for (url in urls) {
            val rawHeader = webViewBridge.getCookie(url.toString())
            synchronized(lock) {
                val originKey = originKey(url)
                hydratedOrigins.add(originKey)
                if (!rawHeader.isNullOrBlank()) {
                    val entries = store.getOrPut(originKey) { LinkedHashMap() }
                    parseWebViewHeaderInto(url, rawHeader, entries)
                }
            }
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val config = configProvider.currentConfig()
        if (!SiteEndpoint.isTrustedCookieUrl(url, config)) return

        val pendingWrites = ArrayList<Pair<String, String>>(cookies.size * 2)
        synchronized(lock) {
            val originKey = originKey(url)
            val entries = store.getOrPut(originKey) { LinkedHashMap() }
            val now = System.currentTimeMillis()
            val officialUrl = V2exConstants.BASE_URL.toHttpUrlOrNull()
            val isMirrorSave = officialUrl != null && !SiteEndpoint.isOfficialHost(url.host)
            for (cookie in cookies) {
                if (cookie.expiresAt <= now) {
                    entries.remove(cookieKey(cookie))
                } else {
                    entries[cookieKey(cookie)] = cookie
                    if (isMirrorSave && isLoginCookie(cookie.name)) {
                        val officialEntries = store.getOrPut(originKey(officialUrl)) { LinkedHashMap() }
                        val officialCookie = Cookie.Builder()
                            .name(cookie.name)
                            .value(cookie.value)
                            .hostOnlyDomain(officialUrl.host)
                            .path("/")
                            .secure()
                            .httpOnly()
                            .apply {
                                if (cookie.persistent) {
                                    expiresAt(cookie.expiresAt)
                                }
                            }
                            .build()
                        officialEntries[cookieKey(officialCookie)] = officialCookie
                        pendingWrites.add(officialUrl.toString() to officialCookie.toString())
                    }
                }
                pendingWrites.add(url.toString() to cookie.toString())
            }
        }

        enqueueWebViewWrites(pendingWrites)
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val config = configProvider.currentConfig()
        if (!SiteEndpoint.isTrustedCookieUrl(url, config)) return emptyList()

        val originKey = originKey(url)
        val needsHydration = synchronized(lock) { originKey !in hydratedOrigins }
        if (needsHydration) {
            val rawHeader = webViewBridge.getCookie(url.toString())
            synchronized(lock) {
                if (hydratedOrigins.add(originKey) && !rawHeader.isNullOrBlank()) {
                    val entries = store.getOrPut(originKey) { LinkedHashMap() }
                    parseWebViewHeaderInto(url, rawHeader, entries, overwriteExisting = false)
                }
            }
        }

        synchronized(lock) {
            val result = LinkedHashMap<String, Cookie>()
            val now = System.currentTimeMillis()
            val entries = store[originKey]
            if (entries != null) {
                val iterator = entries.entries.iterator()
                while (iterator.hasNext()) {
                    val cookie = iterator.next().value
                    if (cookie.expiresAt <= now) {
                        iterator.remove()
                    } else if (cookie.matches(url)) {
                        result[cookie.name] = cookie
                    }
                }
            }
            return result.values.sortedByDescending { it.path.length }
        }
    }

    fun hasLoginCookies(): Boolean {
        val officialUrl = V2exConstants.BASE_URL.toHttpUrlOrNull()
        if (officialUrl != null && loadForRequest(officialUrl).any { isLoginCookie(it.name) && it.value.isNotBlank() }) {
            return true
        }
        val mirrorUrl = configProvider.currentConfig().mirrorOrigin.trim().toHttpUrlOrNull()
        return mirrorUrl != null && loadForRequest(mirrorUrl).any { isLoginCookie(it.name) && it.value.isNotBlank() }
    }

    /**
     * Copies official V2EX login cookies (`A2`, `PB3_SESSION`) onto the configured HTTPS mirror origin.
     */
    fun mirrorLoginCookiesTo(mirrorOrigin: String) {
        val mirror = mirrorOrigin.trim().toHttpUrlOrNull() ?: return
        if (!mirror.isHttps) return
        val basePath = mirror.encodedPath.ifEmpty { "/" }

        val sources = listOfNotNull(
            V2exConstants.BASE_URL.toHttpUrlOrNull(),
            V2exConstants.LOGIN_BASE_URL.toHttpUrlOrNull(),
        )
        val sourceCookiesList = sources.flatMap { loadForRequest(it) }

        val pendingWrites = ArrayList<Pair<String, String>>()
        synchronized(lock) {
            val mirrorOriginKey = originKey(mirror)
            val mirrorEntries = store.getOrPut(mirrorOriginKey) { LinkedHashMap() }
            hydratedOrigins.add(mirrorOriginKey)
            val mirrorTarget = mirror.newBuilder().encodedPath(basePath).build()

            for (cookie in sourceCookiesList) {
                if (!isLoginCookie(cookie.name)) continue
                val mirrored = Cookie.Builder()
                    .name(cookie.name)
                    .value(cookie.value)
                    .hostOnlyDomain(mirror.host)
                    .path(basePath)
                    .secure()
                    .httpOnly()
                    .apply {
                        if (cookie.persistent) {
                            expiresAt(cookie.expiresAt)
                        }
                    }
                    .build()
                mirrorEntries[cookieKey(mirrored)] = mirrored
                pendingWrites.add(mirrorTarget.toString() to mirrored.toString())
            }
        }
        enqueueWebViewWrites(pendingWrites)
    }

    /**
     * Clears cookies associated with a previously configured mirror origin.
     */
    fun clearMirrorCookies(oldMirrorOrigin: String) {
        val mirror = oldMirrorOrigin.trim().toHttpUrlOrNull() ?: return
        val pendingWrites = ArrayList<Pair<String, String>>()
        synchronized(lock) {
            val key = originKey(mirror)
            val removed = store.remove(key)
            hydratedOrigins.add(key)
            val basePath = mirror.encodedPath.ifEmpty { "/" }
            val namesToExpire = buildSet {
                add("A2")
                add("PB3_SESSION")
                removed?.values?.forEach { add(it.name) }
            }
            for (name in namesToExpire) {
                val expired = "$name=; Path=$basePath; Max-Age=0; Secure; HttpOnly"
                pendingWrites.add(mirror.toString() to expired)
                if (basePath != "/") {
                    pendingWrites.add(
                        mirror.newBuilder().encodedPath("/").build().toString() to
                            "$name=; Path=/; Max-Age=0; Secure; HttpOnly",
                    )
                }
            }
        }
        enqueueWebViewWrites(pendingWrites)
    }

    fun clearAll() {
        val knownUrls = buildList {
            V2exConstants.BASE_URL.toHttpUrlOrNull()?.let { add(it) }
            V2exConstants.LOGIN_BASE_URL.toHttpUrlOrNull()?.let { add(it) }
            configProvider.currentConfig().mirrorOrigin.trim().toHttpUrlOrNull()?.let { add(it) }
        }
        synchronized(lock) {
            generation.incrementAndGet()
            store.clear()
            hydratedOrigins.clear()
            knownUrls.forEach { hydratedOrigins.add(originKey(it)) }
        }
        webViewBridge.removeAllCookies()
    }

    private fun enqueueWebViewWrites(writes: List<Pair<String, String>>) {
        if (writes.isEmpty()) return
        for ((targetUrl, header) in writes) {
            webViewBridge.setCookie(targetUrl, header)
        }
        webViewBridge.flush()
    }

    private fun parseWebViewHeaderInto(
        url: HttpUrl,
        rawHeader: String,
        target: MutableMap<String, Cookie>,
        overwriteExisting: Boolean = true,
    ) {
        rawHeader.split(';').forEach { part ->
            val trimmed = part.trim()
            if (trimmed.contains('=')) {
                Cookie.parse(url, trimmed)?.let { parsed ->
                    val key = cookieKey(parsed)
                    if (overwriteExisting || key !in target) {
                        target[key] = parsed
                    }
                }
            }
        }
    }

    private fun originKey(url: HttpUrl): String =
        "${url.scheme.lowercase(Locale.ROOT)}://${url.host.lowercase(Locale.ROOT)}:${url.port}"

    private fun cookieKey(cookie: Cookie): String = "${cookie.name}\n${cookie.path}"

    companion object {
        private const val FLUSH_DEBOUNCE_MS = 500L

        fun isLoginCookie(name: String): Boolean = name == "A2" || name == "PB3_SESSION"
    }
}
