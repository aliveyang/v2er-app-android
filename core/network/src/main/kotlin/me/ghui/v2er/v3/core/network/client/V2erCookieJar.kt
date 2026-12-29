package me.ghui.v2er.v3.core.network.client

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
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

    override fun getCookie(url: String): String? =
        runCatching { manager?.getCookie(url) }.getOrNull()

    override fun setCookie(url: String, cookieHeader: String) {
        runCatching { manager?.setCookie(url, cookieHeader) }
    }

    override fun removeAllCookies() {
        runCatching {
            manager?.removeAllCookies(null)
            manager?.flush()
        }
    }

    override fun flush() {
        runCatching { manager?.flush() }
    }
}

/**
 * OkHttp [CookieJar] backed by an in-memory store synchronized with Android WebView's
 * [CookieManager], with support for mirror-origin cookie mirroring and clearing.
 */
class V2erCookieJar(
    private val configProvider: NetworkConfigProvider,
    private val webViewBridge: WebViewCookieBridge = AndroidWebViewCookieBridge(),
) : CookieJar {

    private val lock = Any()
    private val store = LinkedHashMap<String, MutableMap<String, Cookie>>()
    private val generation = AtomicLong(0L)

    fun cookieGeneration(): Long = generation.get()

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val config = configProvider.currentConfig()
        if (!SiteEndpoint.isTrustedCookieUrl(url, config)) return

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
                        webViewBridge.setCookie(officialUrl.toString(), officialCookie.toString())
                    }
                }
                webViewBridge.setCookie(url.toString(), cookie.toString())
            }
            webViewBridge.flush()
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val config = configProvider.currentConfig()
        if (!SiteEndpoint.isTrustedCookieUrl(url, config)) return emptyList()

        synchronized(lock) {
            val result = LinkedHashMap<String, Cookie>()
            val now = System.currentTimeMillis()

            // 1. Load from WebView CookieManager first (captures OAuth WebView logins)
            val rawWebViewHeader = webViewBridge.getCookie(url.toString())
            if (!rawWebViewHeader.isNullOrBlank()) {
                rawWebViewHeader.split(';').forEach { part ->
                    val trimmed = part.trim()
                    if (trimmed.contains('=')) {
                        Cookie.parse(url, trimmed)?.let { parsed ->
                            result[parsed.name] = parsed
                        }
                    }
                }
            }

            // 2. Overlay in-memory cookies (more recent / includes mirror cookies)
            val originKey = originKey(url)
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

        synchronized(lock) {
            val mirrorOriginKey = originKey(mirror)
            val mirrorEntries = store.getOrPut(mirrorOriginKey) { LinkedHashMap() }
            val mirrorTarget = mirror.newBuilder().encodedPath(basePath).build()

            for (source in sources) {
                val sourceCookies = loadForRequest(source)
                for (cookie in sourceCookies) {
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
                    webViewBridge.setCookie(mirrorTarget.toString(), mirrored.toString())
                }
            }
            webViewBridge.flush()
        }
    }

    /**
     * Clears cookies associated with a previously configured mirror origin.
     */
    fun clearMirrorCookies(oldMirrorOrigin: String) {
        val mirror = oldMirrorOrigin.trim().toHttpUrlOrNull() ?: return
        synchronized(lock) {
            val key = originKey(mirror)
            val removed = store.remove(key)
            val basePath = mirror.encodedPath.ifEmpty { "/" }
            val namesToExpire = buildSet {
                add("A2")
                add("PB3_SESSION")
                removed?.values?.forEach { add(it.name) }
            }
            for (name in namesToExpire) {
                val expired = "$name=; Path=$basePath; Max-Age=0; Secure; HttpOnly"
                webViewBridge.setCookie(mirror.toString(), expired)
                if (basePath != "/") {
                    webViewBridge.setCookie(
                        mirror.newBuilder().encodedPath("/").build().toString(),
                        "$name=; Path=/; Max-Age=0; Secure; HttpOnly",
                    )
                }
            }
            webViewBridge.flush()
        }
    }

    fun clearAll() {
        synchronized(lock) {
            generation.incrementAndGet()
            store.clear()
            webViewBridge.removeAllCookies()
        }
    }

    private fun originKey(url: HttpUrl): String =
        "${url.scheme.lowercase(Locale.ROOT)}://${url.host.lowercase(Locale.ROOT)}:${url.port}"

    private fun cookieKey(cookie: Cookie): String = "${cookie.name}\n${cookie.path}"

    companion object {
        fun isLoginCookie(name: String): Boolean = name == "A2" || name == "PB3_SESSION"
    }
}
