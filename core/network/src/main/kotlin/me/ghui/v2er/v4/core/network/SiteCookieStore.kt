package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import android.webkit.CookieManager
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Abstraction over Android's [CookieManager] so [SiteCookieStore] can be unit-tested on the JVM.
 * Implementations must never clear cookies globally: clearing is always scoped by URL/name.
 */
interface SiteWebViewBridge {
    fun getCookie(url: String): String?

    fun setCookie(url: String, cookieHeader: String)

    fun flush()
}

/**
 * Default Android implementation. All calls are defensive because [CookieManager.getInstance]
 * throws when WebView is unavailable (including in local JVM unit tests).
 */
class AndroidSiteWebViewBridge : SiteWebViewBridge {
    private val manager: CookieManager? by lazy {
        runCatching { CookieManager.getInstance() }.getOrNull()
    }

    override fun getCookie(url: String): String? =
        runCatching { manager?.getCookie(url) }.getOrNull()

    override fun setCookie(url: String, cookieHeader: String) {
        runCatching { manager?.setCookie(url, cookieHeader) }
    }

    override fun flush() {
        runCatching { manager?.flush() }
    }
}

/**
 * Persistence backend for per-site cookies. Values are serialized [Cookie.toString] strings.
 */
interface SiteCookiePersistence {
    fun load(siteId: SiteId): List<String>

    fun save(siteId: SiteId, cookies: List<String>)

    fun clear(siteId: SiteId)
}

class InMemorySiteCookiePersistence : SiteCookiePersistence {
    private val store = ConcurrentHashMap<String, List<String>>()

    override fun load(siteId: SiteId): List<String> =
        store[siteId.value].orEmpty()

    override fun save(siteId: SiteId, cookies: List<String>) {
        if (cookies.isEmpty()) {
            store.remove(siteId.value)
        } else {
            store[siteId.value] = cookies.toList()
        }
    }

    override fun clear(siteId: SiteId) {
        store.remove(siteId.value)
    }
}

class SharedPreferencesSiteCookiePersistence(
    private val preferences: SharedPreferences,
) : SiteCookiePersistence {

    override fun load(siteId: SiteId): List<String> =
        preferences.getStringSet(key(siteId), emptySet())?.toList().orEmpty()

    override fun save(siteId: SiteId, cookies: List<String>) {
        val editor = preferences.edit()
        if (cookies.isEmpty()) {
            editor.remove(key(siteId))
        } else {
            editor.putStringSet(key(siteId), cookies.toSet())
        }
        editor.apply()
    }

    override fun clear(siteId: SiteId) {
        preferences.edit().remove(key(siteId)).apply()
    }

    private fun key(siteId: SiteId): String = "${siteId.value}:cookies"
}

/**
 * Per-[SiteId] isolated cookie store.
 *
 * - In-memory [CookieJar]s are cached per site and never share cookies across sites.
 * - Cookies are persisted under a site-namespaced key and optionally mirrored to/from WebView.
 * - [clearSite] only removes the target site's cookies (memory, persistence and WebView entries
 *   for that site's registered base URL); other sites are untouched.
 * - Host lookups power the multi-site Coil image client so image requests can be authenticated
 *   with the cookie of the site that owns the image host.
 */
class SiteCookieStore(
    private val persistence: SiteCookiePersistence = InMemorySiteCookiePersistence(),
    private val webViewBridge: SiteWebViewBridge = AndroidSiteWebViewBridge(),
) {

    private val lock = Any()
    private val siteCookies = LinkedHashMap<String, MutableMap<String, Cookie>>()
    private val siteBaseUrls = LinkedHashMap<String, HttpUrl>()
    private val siteMirrorUrls = LinkedHashMap<String, HttpUrl>()
    private val siteMirrorAliases = LinkedHashMap<String, Set<String>>()
    private val hostToSite = LinkedHashMap<String, SiteId>()
    private val jars = ConcurrentHashMap<String, CookieJar>()
    private val hydratedSites = HashSet<String>()
    private val hydrationLocks = ConcurrentHashMap<String, Any>()
    private val persistenceLocks = ConcurrentHashMap<String, Any>()
    private val clearGenerations = HashMap<String, Long>()

    fun cookieJarFor(siteId: SiteId): CookieJar =
        jars.getOrPut(siteId.value) { SiteCookieJar(siteId) }

    fun registerSiteHost(siteId: SiteId, baseUrl: String) {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return
        val url = trimmed.toHttpUrlOrNull()
            ?: runCatching { "https://$trimmed".toHttpUrlOrNull() }.getOrNull()
            ?: return
        val host = url.host.lowercase(Locale.ROOT)
        val aliases = buildSet {
            add(host)
            if (host.startsWith("www.")) {
                add(host.removePrefix("www."))
            }
        }
        synchronized(lock) {
            siteBaseUrls[siteId.value] = url
            aliases.forEach { hostToSite[it] = siteId }
        }
        hydrate(siteId, url)
    }

    /**
     * Registers or clears an optional mirror origin for [siteId] without overwriting its
     * canonical [siteBaseUrls] entry.
     */
    fun setSiteMirrorHost(siteId: SiteId, mirrorOrigin: String?) {
        val trimmed = mirrorOrigin?.trim().orEmpty()
        val mirrorUrl = if (trimmed.isEmpty()) {
            null
        } else {
            trimmed.toHttpUrlOrNull()
                ?: runCatching { "https://$trimmed".toHttpUrlOrNull() }.getOrNull()
        }
        synchronized(lock) {
            val previousAliases = siteMirrorAliases.remove(siteId.value).orEmpty()
            val canonicalHost = siteBaseUrls[siteId.value]?.host?.lowercase(Locale.ROOT)
            val canonicalRoot = canonicalHost?.removePrefix("www.")
            for (alias in previousAliases) {
                if (alias != canonicalHost && alias != canonicalRoot && hostToSite[alias] == siteId) {
                    hostToSite.remove(alias)
                }
            }
            if (mirrorUrl != null) {
                val host = mirrorUrl.host.lowercase(Locale.ROOT)
                val aliases = buildSet {
                    add(host)
                    if (host.startsWith("www.")) add(host.removePrefix("www."))
                }
                siteMirrorUrls[siteId.value] = mirrorUrl
                siteMirrorAliases[siteId.value] = aliases
                aliases.forEach { hostToSite[it] = siteId }
            } else {
                siteMirrorUrls.remove(siteId.value)
            }
        }
    }

    fun findSiteIdForHost(host: String): SiteId? {
        val normalized = host.trim().lowercase(Locale.ROOT).removeSuffix(".")
        if (normalized.isEmpty()) return null
        synchronized(lock) {
            hostToSite[normalized]?.let { return it }
            var bestMatch: String? = null
            for (registeredHost in hostToSite.keys) {
                if (normalized.endsWith(".$registeredHost")) {
                    if (bestMatch == null || registeredHost.length > bestMatch.length) {
                        bestMatch = registeredHost
                    }
                }
            }
            return bestMatch?.let { hostToSite[it] }
        }
    }

    /**
     * Reads cookies visible to [url] from WebView and imports them into [siteId]'s store.
     * Fails silently when WebView is unavailable.
     */
    fun syncFromWebView(siteId: SiteId, url: String) {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return
        // 严格按站点域名隔离：OAuth/第三方人机验证跳转期间经过的其他域名不写入当前站点 Cookie 桶。
        val ownerSite = findSiteIdForHost(httpUrl.host)
        if (ownerSite != null && ownerSite != siteId) return
        val hasRegisteredHost = synchronized(lock) { siteBaseUrls[siteId.value] != null }
        if (hasRegisteredHost && ownerSite == null) return

        val rawHeader = runCatching { webViewBridge.getCookie(httpUrl.toString()) }.getOrNull()
        if (rawHeader.isNullOrBlank()) return
        hydrate(siteId, httpUrl)
        val cookieDomain = resolveCookieDomain(siteId, httpUrl.host)
        val parsed = parseWebViewHeader(httpUrl, rawHeader, cookieDomain)
        if (parsed.isEmpty()) return

        val persistenceLock = persistenceLocks.getOrPut(siteId.value) { Any() }
        synchronized(persistenceLock) {
            val snapshot = synchronized(lock) {
                if (siteBaseUrls[siteId.value] == null) {
                    siteBaseUrls[siteId.value] = httpUrl
                }
                val entries = siteCookies.getOrPut(siteId.value) { LinkedHashMap() }
                val now = System.currentTimeMillis()
                for (cookie in parsed) {
                    if (cookie.expiresAt > now) {
                        // 移除同名旧 Cookie，避免 domain=v2ex.com 与 domain=www.v2ex.com 并存或残留旧 cf_clearance。
                        val iterator = entries.entries.iterator()
                        while (iterator.hasNext()) {
                            if (iterator.next().value.name == cookie.name) {
                                iterator.remove()
                            }
                        }
                        entries[cookieKey(cookie)] = cookie
                    }
                }
                entries.values.map { it.toString() }
            }
            runCatching { persistence.save(siteId, snapshot) }
        }
    }

    /**
     * Pushes [siteId]'s cookies matching [url] into WebView. Fails silently when unavailable.
     */
    fun syncToWebView(siteId: SiteId, url: String) {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return
        val cookies = cookieJarFor(siteId).loadForRequest(httpUrl)
        if (cookies.isEmpty()) return
        for (cookie in cookies) {
            runCatching { webViewBridge.setCookie(httpUrl.toString(), cookie.toString()) }
        }
        runCatching { webViewBridge.flush() }
    }

    /**
     * Clears only [siteId]'s cookies: memory, persistence and matching WebView entries.
     */
    fun clearSite(siteId: SiteId) {
        val cleared = synchronized(lock) {
            val removed = siteCookies.remove(siteId.value)?.values?.toList().orEmpty()
            removed to siteBaseUrls[siteId.value]
        }
        val removed = cleared.first
        val baseUrl = cleared.second

        // 先清盘再递增 generation，避免加载中的 hydrate 在清盘前拿到旧数据且 generation 未变化。
        val persistenceLock = persistenceLocks.getOrPut(siteId.value) { Any() }
        synchronized(persistenceLock) {
            runCatching { persistence.clear(siteId) }
            synchronized(lock) {
                clearGenerations[siteId.value] = (clearGenerations[siteId.value] ?: 0L) + 1L
                // 清除期间并发的 hydrate/save 可能把旧数据写回内存，这里再次移除。
                siteCookies.remove(siteId.value)
            }
        }

        // WebView bridge 调用放到锁外，避免持锁期间发生 IPC 阻塞。
        val baseUrlString = baseUrl?.toString()
        val webViewNames = baseUrlString?.let { targetUrl ->
            runCatching { webViewBridge.getCookie(targetUrl) }.getOrNull()
                ?.split(';')
                ?.mapNotNull { part ->
                    part.trim().substringBefore('=', "").takeIf { it.isNotBlank() }
                }
                .orEmpty()
        }.orEmpty()

        val expirySet = LinkedHashSet<String>()
        val baseHost = baseUrl?.host?.lowercase(Locale.ROOT)
        val rootDomain = baseHost?.removePrefix("www.")
        fun addExpirations(name: String, path: String, domain: String?) {
            expirySet.add("$name=; Path=$path; Max-Age=0")
            if (path != "/") {
                expirySet.add("$name=; Path=/; Max-Age=0")
            }
            if (!domain.isNullOrBlank()) {
                expirySet.add("$name=; Path=/; Domain=$domain; Max-Age=0")
                if (!domain.startsWith(".")) {
                    expirySet.add("$name=; Path=/; Domain=.$domain; Max-Age=0")
                }
            }
            if (!rootDomain.isNullOrBlank() && rootDomain != domain) {
                expirySet.add("$name=; Path=/; Domain=$rootDomain; Max-Age=0")
                expirySet.add("$name=; Path=/; Domain=.$rootDomain; Max-Age=0")
            }
        }
        for (cookie in removed) {
            addExpirations(cookie.name, cookie.path.ifEmpty { "/" }, cookie.domain)
        }
        for (name in webViewNames) {
            addExpirations(name, "/", baseHost)
        }
        val expirations = expirySet.toList()

        val urls = LinkedHashSet<String>()
        if (baseUrl != null) {
            urls.add(baseUrl.toString())
            if (baseUrl.encodedPath != "/") {
                urls.add(baseUrl.newBuilder().encodedPath("/").build().toString())
            }
        }
        val mirrorUrl = synchronized(lock) { siteMirrorUrls[siteId.value] }
        if (mirrorUrl != null) {
            urls.add(mirrorUrl.toString())
            if (mirrorUrl.encodedPath != "/") {
                urls.add(mirrorUrl.newBuilder().encodedPath("/").build().toString())
            }
        }
        val targetUrls = urls.toList()

        for (targetUrl in targetUrls) {
            for (expiredHeader in expirations) {
                runCatching { webViewBridge.setCookie(targetUrl, expiredHeader) }
            }
        }
        if (targetUrls.isNotEmpty()) {
            runCatching { webViewBridge.flush() }
        }
    }

    /**
     * Returns a `Cookie` request header value for [siteId] and [url], or `null` when no cookie
     * matches.
     */
    fun getCookieHeader(siteId: SiteId, url: String): String? {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return null
        val cookies = cookieJarFor(siteId).loadForRequest(httpUrl)
        if (cookies.isEmpty()) return null
        return cookies.sortedByDescending { it.path.length }
            .joinToString("; ") { "${it.name}=${it.value}" }
    }

    /**
     * Returns the value of the named cookie visible to [url] for [siteId], or `null` when absent.
     */
    fun cookieValue(siteId: SiteId, url: String, name: String): String? {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return null
        val cookies = cookieJarFor(siteId).loadForRequest(httpUrl)
        return cookies.firstOrNull { it.name == name }?.value
    }

    /**
     * Returns the current `cf_clearance` value for [siteId] visible to [url], or `null`.
     */
    fun cfClearanceValue(siteId: SiteId, url: String): String? =
        cookieValue(siteId, url, CF_CLEARANCE_COOKIE)

    private inner class SiteCookieJar(
        private val siteId: SiteId,
    ) : CookieJar {

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            if (cookies.isEmpty()) return
            hydrate(siteId, url)
            val persistenceLock = persistenceLocks.getOrPut(siteId.value) { Any() }
            synchronized(persistenceLock) {
                val snapshot = synchronized(lock) {
                    if (siteBaseUrls[siteId.value] == null) {
                        siteBaseUrls[siteId.value] = url
                    }
                    val entries = siteCookies.getOrPut(siteId.value) { LinkedHashMap() }
                    val now = System.currentTimeMillis()
                    for (cookie in cookies) {
                        val key = cookieKey(cookie)
                        if (cookie.expiresAt <= now) {
                            entries.remove(key)
                        } else {
                            entries[key] = cookie
                        }
                    }
                    entries.values.map { it.toString() }
                }
                runCatching { persistence.save(siteId, snapshot) }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            hydrate(siteId, url)
            synchronized(lock) {
                val entries = siteCookies[siteId.value] ?: return emptyList()
                val now = System.currentTimeMillis()
                val iterator = entries.entries.iterator()
                val matched = ArrayList<Cookie>()
                while (iterator.hasNext()) {
                    val cookie = iterator.next().value
                    if (cookie.expiresAt <= now) {
                        iterator.remove()
                    } else if (cookie.matches(url)) {
                        matched.add(cookie)
                    }
                }
                return matched.sortedByDescending { it.path.length }
            }
        }
    }

    private fun hydrate(siteId: SiteId, fallbackUrl: HttpUrl? = null) {
        synchronized(lock) {
            if (hydratedSites.contains(siteId.value)) return
            if (siteBaseUrls[siteId.value] == null && fallbackUrl == null) return
        }
        // 按站点串行化加载：hydratedSites 只在磁盘数据合并完成（或确认已被 clearSite 作废）后标记。
        val siteLock = hydrationLocks.getOrPut(siteId.value) { Any() }
        synchronized(siteLock) {
            val snapshot = synchronized(lock) {
                if (hydratedSites.contains(siteId.value)) return
                val url = siteBaseUrls[siteId.value] ?: fallbackUrl ?: return
                url to (clearGenerations[siteId.value] ?: 0L)
            }
            val url = snapshot.first
            val generation = snapshot.second
            val stored = runCatching { persistence.load(siteId) }.getOrNull().orEmpty()
            synchronized(lock) {
                if ((clearGenerations[siteId.value] ?: 0L) != generation) {
                    // 加载期间发生过 clearSite，丢弃旧磁盘数据，避免已清除 Cookie 复活。
                    return
                }
                hydratedSites.add(siteId.value)
                if (stored.isEmpty()) return
                val entries = siteCookies.getOrPut(siteId.value) { LinkedHashMap() }
                val now = System.currentTimeMillis()
                for (raw in stored) {
                    val cookie = parseStoredCookie(url, raw) ?: continue
                    if (cookie.expiresAt > now) {
                        entries[cookieKey(cookie)] = cookie
                    }
                }
            }
        }
    }

    private fun parseStoredCookie(baseUrl: HttpUrl, raw: String): Cookie? {
        val domain = extractCookieDomain(raw)
        val parseUrl = domain?.let { buildUrlForHost(it) } ?: baseUrl
        return Cookie.parse(parseUrl, raw)
    }

    private fun extractCookieDomain(raw: String): String? {
        val match = DOMAIN_ATTRIBUTE_REGEX.find(raw) ?: return null
        val normalized = match.groupValues[1]
            .trim()
            .trim('"')
            .trimStart('.')
            .trimEnd('.')
            .lowercase(Locale.ROOT)
        return normalized.takeIf { it.isNotBlank() }
    }

    private fun buildUrlForHost(host: String): HttpUrl? {
        val formattedHost = if (host.contains(':') && !host.startsWith("[")) "[$host]" else host
        return "https://$formattedHost/".toHttpUrlOrNull()
    }

    private fun parseWebViewHeader(
        url: HttpUrl,
        rawHeader: String,
        cookieDomain: String? = null,
    ): List<Cookie> {
        // WebView getCookie() 返回的 Cookie 不带 Path 属性；若直接用带子路径的 URL 解析，
        // OkHttp 会把 Cookie 绑定到该子路径，导致其他路径请求丢失 Cookie。这里统一按根路径解析。
        val rootUrl = url.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .build()
        return rawHeader.split(';').mapNotNull { part ->
            val trimmed = part.trim()
            if (!trimmed.contains('=')) return@mapNotNull null
            val parsed = Cookie.parse(rootUrl, trimmed) ?: return@mapNotNull null
            if (cookieDomain.isNullOrEmpty()) {
                parsed
            } else {
                bindCookieDomain(parsed, cookieDomain)
            }
        }
    }

    private fun bindCookieDomain(cookie: Cookie, domain: String): Cookie? = runCatching {
        val builder = Cookie.Builder()
            .name(cookie.name)
            .value(cookie.value)
            .domain(domain)
            .path(cookie.path)
            .apply {
                // 只在原 Cookie 本就持久化时才写 expiresAt，避免把会话 Cookie 误变成永久 Cookie。
                if (cookie.persistent) expiresAt(cookie.expiresAt)
                if (cookie.secure) secure()
                if (cookie.httpOnly) httpOnly()
            }
        builder.build()
    }.getOrNull()

    /**
     * Resolves the non-host-only cookie domain for WebView-synced cookies. Registered sites are
     * bound to their root domain (e.g. `www.v2ex.com` -> `v2ex.com`, `linux.do` -> `linux.do`);
     * IP literals and single-label hosts keep host-only cookies and return `null`.
     */
    private fun resolveCookieDomain(siteId: SiteId, requestHost: String): String? {
        val normalizedRequestHost = requestHost.trim().lowercase(Locale.ROOT).removeSuffix(".")
        if (normalizedRequestHost.isEmpty()) return null
        val registeredHost = synchronized(lock) {
            siteBaseUrls[siteId.value]?.host?.lowercase(Locale.ROOT)
        } ?: normalizedRequestHost
        val rootDomain = siteRootDomain(registeredHost)
        if (rootDomain.isEmpty() || isIpAddress(rootDomain) || !rootDomain.contains('.')) {
            return null
        }
        val belongsToRoot = normalizedRequestHost == rootDomain ||
            normalizedRequestHost.endsWith(".$rootDomain")
        return if (belongsToRoot) rootDomain else null
    }

    private fun siteRootDomain(host: String): String {
        val normalized = host.trim().lowercase(Locale.ROOT).removeSuffix(".")
        if (normalized.isEmpty() || isIpAddress(normalized)) return normalized
        val labels = normalized.split('.')
        if (labels.size < 2) return normalized
        if (labels.first() == "www" && labels.size >= 3) {
            return labels.drop(1).joinToString(".")
        }
        return normalized
    }

    private fun isIpAddress(host: String): Boolean {
        if (host.contains(':')) return true
        val parts = host.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() &&
                part.length <= 3 &&
                part.all { it.isDigit() } &&
                (part.toIntOrNull()?.let { it in 0..255 } == true)
        }
    }

    private fun cookieKey(cookie: Cookie): String =
        "${cookie.name}\n${cookie.domain}\n${cookie.path}"

    companion object {
        const val CF_CLEARANCE_COOKIE = "cf_clearance"

        private val DOMAIN_ATTRIBUTE_REGEX = Regex("(?i)(?:^|;)\\s*domain\\s*=\\s*([^;]+)")
    }
}
