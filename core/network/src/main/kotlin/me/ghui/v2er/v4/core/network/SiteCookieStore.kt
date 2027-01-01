package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import android.webkit.CookieManager
import androidx.webkit.CookieManagerCompat
import androidx.webkit.WebViewFeature
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Abstraction over Android's [CookieManager] so [SiteCookieStore] can be unit-tested on the JVM.
 * Implementations must never clear cookies globally: clearing is always scoped by URL/name.
 */
interface SiteWebViewBridge {
    fun getCookie(url: String): String?

    fun setCookie(url: String, cookieHeader: String)

    fun flush()

    /**
     * Waits for queued [setCookie] calls to finish executing before callers load a WebView URL.
     */
    fun awaitPendingWrites(timeoutMs: Long = 1_500L) {}

    /**
     * Optional structured cookie view exposing real Domain/Path/Secure/HttpOnly/Expires attributes.
     * Implementations that cannot provide attributes return an empty list so callers fall back to
     * [getCookie].
     */
    fun getCookieInfo(url: String): List<String> = emptyList()
}

/**
 * Default Android implementation. All calls are defensive because [CookieManager.getInstance]
 * throws when WebView is unavailable (including in local JVM unit tests).
 *
 * Cookie writes and flushes are dispatched to a single-threaded daemon executor with a 500ms
 * debounced `flush()`, and reads use a 1500ms timeout, so caller threads never block on WebView IPC.
 */
class AndroidSiteWebViewBridge internal constructor(
    private val ioExecutor: ScheduledExecutorService,
) : SiteWebViewBridge {

    constructor() : this(
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "v4-webview-cookie-bridge").apply { isDaemon = true }
        },
    )

    private val manager: CookieManager? by lazy {
        runCatching { CookieManager.getInstance() }.getOrNull()
    }

    private val flushFuture = AtomicReference<ScheduledFuture<*>?>(null)

    override fun getCookie(url: String): String? =
        runWithTimeout(GET_COOKIE_TIMEOUT_MS) {
            runCatching { manager?.getCookie(url) }.getOrNull()
        }

    override fun getCookieInfo(url: String): List<String> {
        val cookieManager = manager ?: return emptyList()
        val supported = runCatching {
            WebViewFeature.isFeatureSupported(WebViewFeature.GET_COOKIE_INFO)
        }.getOrDefault(false)
        if (!supported) return emptyList()
        return runWithTimeout(GET_COOKIE_TIMEOUT_MS) {
            runCatching { CookieManagerCompat.getCookieInfo(cookieManager, url) }
                .getOrNull()
                .orEmpty()
        } ?: emptyList()
    }

    override fun setCookie(url: String, cookieHeader: String) {
        runCatching {
            ioExecutor.execute {
                runCatching { manager?.setCookie(url, cookieHeader) }
            }
        }
        scheduleDebouncedFlush()
    }

    override fun flush() {
        scheduleDebouncedFlush()
    }

    override fun awaitPendingWrites(timeoutMs: Long) {
        runWithTimeout(timeoutMs) { Unit }
    }

    private fun scheduleDebouncedFlush() {
        val existing = flushFuture.get()
        if (existing != null && !existing.isDone) return
        val holder = AtomicReference<ScheduledFuture<*>?>(null)
        val scheduled = runCatching {
            ioExecutor.schedule(
                {
                    // 在执行 flush 前先释放占位，避免 flush 期间新写入的 Cookie 被错误去重丢弃。
                    flushFuture.compareAndSet(holder.get(), null)
                    runCatching { manager?.flush() }
                },
                FLUSH_DEBOUNCE_MS,
                TimeUnit.MILLISECONDS,
            )
        }.getOrNull() ?: return
        holder.set(scheduled)
        if (!flushFuture.compareAndSet(existing, scheduled)) {
            scheduled.cancel(false)
        }
    }

    private fun <T> runWithTimeout(timeoutMs: Long, block: () -> T?): T? {
        val future = runCatching {
            ioExecutor.submit(java.util.concurrent.Callable { block() })
        }.getOrNull() ?: return null
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            null
        }
    }

    private companion object {
        const val FLUSH_DEBOUNCE_MS = 500L
        const val GET_COOKIE_TIMEOUT_MS = 1_500L
    }
}

/**
 * Persistence backend for per-site cookies. Values are serialized [Cookie.toString] strings.
 */
interface SiteCookiePersistence {
    fun load(siteId: SiteId): List<String>

    fun save(siteId: SiteId, cookies: List<String>)

    fun clear(siteId: SiteId)

    val requiresReauth: Boolean
        get() = false

    var onRequiresReauthChanged: ((Boolean) -> Unit)?
        get() = null
        set(value) = Unit

    fun clearRequiresReauth() = Unit

    /**
     * Returns true when the last [load] for [siteId] encountered a recoverable/pending key-missing
     * failure (before hitting the permanent rotation threshold). Callers must NOT mark the site
     * hydrated or overwrite stored ciphertexts while true.
     */
    fun hasPendingKeyMissingFailure(siteId: SiteId): Boolean = false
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
    private val sessionGeneration: SiteSessionGeneration? = null,
    private val persistDebounceMs: Long = 0L,
) {

    internal val sessionGenerationRef: SiteSessionGeneration?
        get() = sessionGeneration

    private val lock = Any()
    private val siteCookies = LinkedHashMap<String, MutableMap<String, Cookie>>()
    private val siteBaseUrls = LinkedHashMap<String, HttpUrl>()
    private val siteMirrorUrls = LinkedHashMap<String, HttpUrl>()
    private val siteMirrorAliases = LinkedHashMap<String, Set<String>>()
    private val hostToSite = LinkedHashMap<String, SiteId>()

    // Lock-free read snapshots rebuilt only on mutation.
    @Volatile
    private var hostToSiteSnapshot: Map<String, SiteId> = emptyMap()

    @Volatile
    private var canonicalHostsSnapshot: Map<String, String> = emptyMap()

    private val siteCookieSnapshots = ConcurrentHashMap<String, List<Cookie>>()
    private val hydratedSitesSet = ConcurrentHashMap.newKeySet<String>()

    private val jars = ConcurrentHashMap<String, CookieJar>()
    private val hydrationLocks = ConcurrentHashMap<String, Any>()
    private val persistenceLocks = ConcurrentHashMap<String, Any>()
    private val clearGenerations = HashMap<String, Long>()
    private val lastPersistedSnapshots = HashMap<String, List<String>>()

    private val pendingPersistSnapshots = ConcurrentHashMap<String, List<String>>()
    private val pendingPersistFutures = ConcurrentHashMap<String, ScheduledFuture<*>>()
    private val pendingPersistRetries = ConcurrentHashMap<String, Int>()
    private val persistExecutor: ScheduledExecutorService by lazy {
        Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "v4-cookie-persist").apply { isDaemon = true }
        }
    }

    val requiresReauth: Boolean
        get() = persistence.requiresReauth

    var onRequiresReauthChanged: ((Boolean) -> Unit)?
        get() = persistence.onRequiresReauthChanged
        set(value) {
            persistence.onRequiresReauthChanged = value
        }

    fun clearRequiresReauth() {
        persistence.clearRequiresReauth()
    }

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
            val labels = host.split('.')
            if (labels.firstOrNull() == "www" && labels.size >= 3) {
                add(labels.drop(1).joinToString("."))
            }
        }
        synchronized(lock) {
            siteBaseUrls[siteId.value] = url
            aliases.forEach { hostToSite[it] = siteId }
            refreshHostSnapshotsLocked()
        }
    }

    /** Warms the persisted cookie cache for [siteId] on a background IO thread. */
    fun warmup(siteId: SiteId) {
        val url = synchronized(lock) { siteBaseUrls[siteId.value] } ?: return
        hydrate(siteId, url)
    }

    internal fun canonicalHostFor(siteId: SiteId): String? =
        canonicalHostsSnapshot[siteId.value]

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
            val canonicalHost = siteBaseUrls[siteId.value]?.host?.lowercase(Locale.ROOT)
            val canonicalRoot = canonicalHost?.let { siteRootDomain(it) }
            if (mirrorUrl != null) {
                val host = mirrorUrl.host.lowercase(Locale.ROOT)
                val candidateAliases = setOf(host, siteRootDomain(host))
                val conflictsWithOtherBase = siteBaseUrls.any { (otherId, otherUrl) ->
                    if (otherId == siteId.value) {
                        false
                    } else {
                        val otherHost = otherUrl.host.lowercase(Locale.ROOT)
                        val otherAliases = setOf(otherHost, siteRootDomain(otherHost))
                        candidateAliases.any { cand -> otherAliases.any { other -> hostsOverlap(cand, other) } }
                    }
                }
                val conflictsWithOtherMirror = siteMirrorUrls.any { (otherId, otherUrl) ->
                    if (otherId == siteId.value) {
                        false
                    } else {
                        val otherHost = otherUrl.host.lowercase(Locale.ROOT)
                        val otherAliases = setOf(otherHost, siteRootDomain(otherHost))
                        candidateAliases.any { cand -> otherAliases.any { other -> hostsOverlap(cand, other) } }
                    }
                }
                if (conflictsWithOtherBase || conflictsWithOtherMirror) {
                    clearPreviousMirrorAliasesLocked(siteId, canonicalHost, canonicalRoot)
                    siteMirrorUrls.remove(siteId.value)
                    refreshHostSnapshotsLocked()
                    return
                }
            }
            clearPreviousMirrorAliasesLocked(siteId, canonicalHost, canonicalRoot)
            if (mirrorUrl != null) {
                val host = mirrorUrl.host.lowercase(Locale.ROOT)
                val aliases = buildSet {
                    add(host)
                    add(siteRootDomain(host))
                }
                siteMirrorUrls[siteId.value] = mirrorUrl
                siteMirrorAliases[siteId.value] = aliases
                aliases.forEach { hostToSite[it] = siteId }
            } else {
                siteMirrorUrls.remove(siteId.value)
            }
            refreshHostSnapshotsLocked()
        }
    }

    private fun clearPreviousMirrorAliasesLocked(
        siteId: SiteId,
        canonicalHost: String?,
        canonicalRoot: String?,
    ) {
        val previousAliases = siteMirrorAliases.remove(siteId.value).orEmpty()
        for (alias in previousAliases) {
            if (alias == canonicalHost || alias == canonicalRoot) continue
            val baseOwner = baseHostOwnerLocked(alias)
            when {
                baseOwner != null -> hostToSite[alias] = baseOwner
                hostToSite[alias] == siteId -> hostToSite.remove(alias)
            }
        }
    }

    private fun hostsOverlap(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return a == b || a.endsWith(".$b") || b.endsWith(".$a")
    }

    private fun baseHostOwnerLocked(alias: String): SiteId? {
        for ((siteKey, url) in siteBaseUrls) {
            val host = url.host.lowercase(Locale.ROOT)
            if (alias == host || alias == siteRootDomain(host)) {
                return SiteId(siteKey)
            }
        }
        return null
    }

    private fun refreshHostSnapshotsLocked() {
        hostToSiteSnapshot = HashMap(hostToSite)
        val canonical = HashMap<String, String>(siteBaseUrls.size)
        for ((key, url) in siteBaseUrls) {
            canonical[key] = url.host.lowercase(Locale.ROOT)
        }
        canonicalHostsSnapshot = canonical
    }

    private fun refreshCookieSnapshotLocked(siteKey: String) {
        val entries = siteCookies[siteKey]
        if (entries.isNullOrEmpty()) {
            siteCookieSnapshots.remove(siteKey)
        } else {
            siteCookieSnapshots[siteKey] = entries.values.sortedByDescending { it.path.length }
        }
    }

    fun findSiteIdForHost(host: String): SiteId? {
        val normalized = host.trim().lowercase(Locale.ROOT).removeSuffix(".")
        if (normalized.isEmpty()) return null
        val snapshot = hostToSiteSnapshot
        snapshot[normalized]?.let { return it }
        var bestMatch: String? = null
        for (registeredHost in snapshot.keys) {
            if (normalized.endsWith(".$registeredHost")) {
                if (bestMatch == null || registeredHost.length > bestMatch.length) {
                    bestMatch = registeredHost
                }
            }
        }
        return bestMatch?.let { snapshot[it] }
    }

    /**
     * Flushes any pending debounced cookie persistence write for [siteId] immediately.
     */
    fun flushPersistence(siteId: SiteId) {
        val persistenceLock = persistenceLocks.getOrPut(siteId.value) { Any() }
        synchronized(persistenceLock) {
            pendingPersistFutures.remove(siteId.value)?.cancel(false)
            val pending = pendingPersistSnapshots.remove(siteId.value) ?: return
            val hydrated = hydratedSitesSet.contains(siteId.value)
            if (hydrated) {
                val persisted = persistIfChanged(siteId, pending)
                if (persisted) {
                    pendingPersistRetries.remove(siteId.value)
                } else {
                    val attempt = (pendingPersistRetries[siteId.value] ?: 0) + 1
                    if (attempt <= MAX_PERSIST_RETRIES &&
                        pendingPersistSnapshots[siteId.value] == null
                    ) {
                        pendingPersistRetries[siteId.value] = attempt
                        pendingPersistSnapshots[siteId.value] = pending
                        val retryDelayMs = PERSIST_RETRY_BASE_DELAY_MS * attempt
                        val future = runCatching {
                            persistExecutor.schedule(
                                { flushPersistence(siteId) },
                                retryDelayMs,
                                TimeUnit.MILLISECONDS,
                            )
                        }.getOrNull()
                        if (future != null) {
                            pendingPersistFutures[siteId.value] = future
                        }
                    } else {
                        pendingPersistRetries.remove(siteId.value)
                    }
                }
            }
        }
    }

    /**
     * Flushes pending debounced cookie persistence writes for all sites immediately.
     */
    fun flushAllPersistence() {
        for (siteKey in pendingPersistSnapshots.keys.toList()) {
            flushPersistence(SiteId(siteKey))
        }
    }

    private fun scheduleOrPersist(siteId: SiteId, snapshot: List<String>) {
        if (persistDebounceMs <= 0L) {
            persistIfChanged(siteId, snapshot)
            return
        }
        val unchanged = synchronized(lock) { lastPersistedSnapshots[siteId.value] == snapshot }
        if (unchanged) {
            pendingPersistSnapshots.remove(siteId.value)
            pendingPersistFutures.remove(siteId.value)?.cancel(false)
            return
        }
        pendingPersistSnapshots[siteId.value] = snapshot
        pendingPersistFutures.remove(siteId.value)?.cancel(false)
        val future = runCatching {
            persistExecutor.schedule(
                { flushPersistence(siteId) },
                persistDebounceMs,
                TimeUnit.MILLISECONDS,
            )
        }.getOrNull()
        if (future != null) {
            pendingPersistFutures[siteId.value] = future
        } else {
            flushPersistence(siteId)
        }
    }

    /**
     * Reads cookies visible to [url] from WebView and imports them into [siteId]'s store.
     * Fails silently when WebView is unavailable.
     */
    fun syncFromWebView(siteId: SiteId, url: String) {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return
        if (!httpUrl.isHttps) return
        // 严格按站点域名隔离：OAuth/第三方人机验证跳转期间经过的其他域名不写入当前站点 Cookie 桶。
        val ownerSite = findSiteIdForHost(httpUrl.host)
        if (ownerSite != null && ownerSite != siteId) return
        val hasRegisteredHost = canonicalHostsSnapshot.containsKey(siteId.value)
        if (hasRegisteredHost && ownerSite == null) return
        if (sessionGeneration?.isCurrentRequestStaleFor(siteId) == true) return

        val clearGenBefore = synchronized(lock) { clearGenerations[siteId.value] ?: 0L }
        val cookieDomain = resolveCookieDomain(siteId, httpUrl.host)
        val parsed = parseWebViewCookies(httpUrl, cookieDomain)
        if (parsed.isEmpty()) return
        hydrate(siteId, httpUrl)

        val persistenceLock = persistenceLocks.getOrPut(siteId.value) { Any() }
        synchronized(persistenceLock) {
            var nonCfChanged = false
            val snapshot = synchronized(lock) {
                if (sessionGeneration?.isCurrentRequestStaleFor(siteId) == true) return@synchronized null
                if ((clearGenerations[siteId.value] ?: 0L) != clearGenBefore) return@synchronized null
                if (siteBaseUrls[siteId.value] == null) {
                    siteBaseUrls[siteId.value] = httpUrl
                    refreshHostSnapshotsLocked()
                }
                val entries = siteCookies.getOrPut(siteId.value) { LinkedHashMap() }
                val now = System.currentTimeMillis()
                for (cookie in parsed) {
                    if (cookie.expiresAt > now) {
                        val isCf = isTemporaryCfCookieName(cookie.name)
                        // 移除同名同路径的冲突旧 Cookie（同域覆盖、重叠域含通配域或临时 CF Cookie），
                        // 但保留不同 host 的独立 host-only 会话 Cookie（例如 www.v2ex.com 与 v2ex.com 各自同步时不互相抹除）。
                        val iterator = entries.entries.iterator()
                        while (iterator.hasNext()) {
                            val existing = iterator.next().value
                            val sameNameAndPath = existing.name == cookie.name && existing.path == cookie.path
                            val domainsOverlap = hostsOverlap(
                                existing.domain.lowercase(Locale.ROOT),
                                cookie.domain.lowercase(Locale.ROOT),
                            )
                            val shouldReplace = sameNameAndPath && (
                                isCf ||
                                    existing.domain.equals(cookie.domain, ignoreCase = true) ||
                                    (domainsOverlap && (!cookie.hostOnly || !existing.hostOnly))
                                )
                            if (shouldReplace) {
                                iterator.remove()
                            }
                        }
                        entries[cookieKey(cookie)] = cookie
                        if (!isCf) nonCfChanged = true
                    }
                }
                refreshCookieSnapshotLocked(siteId.value)
                if (nonCfChanged) persistedSnapshot(entries.values) else null
            }
            if (snapshot != null && hydratedSitesSet.contains(siteId.value)) {
                scheduleOrPersist(siteId, snapshot)
            }
        }
    }

    /**
     * Pushes [siteId]'s cookies matching [url] into WebView. Fails silently when unavailable.
     */
    fun syncToWebView(siteId: SiteId, url: String) {
        val httpUrl = url.trim().toHttpUrlOrNull() ?: return
        if (!httpUrl.isHttps) return
        val cookies = cookieJarFor(siteId).loadForRequest(httpUrl)
        if (cookies.isEmpty()) return
        for (cookie in cookies) {
            runCatching { webViewBridge.setCookie(httpUrl.toString(), cookie.toString()) }
        }
        runCatching { webViewBridge.flush() }
        runCatching { webViewBridge.awaitPendingWrites() }
    }

    /**
     * Clears only [siteId]'s cookies: memory, persistence and matching WebView entries.
     */
    fun clearSite(siteId: SiteId) {
        pendingPersistFutures.remove(siteId.value)?.cancel(false)
        pendingPersistSnapshots.remove(siteId.value)
        pendingPersistRetries.remove(siteId.value)

        val cleared = synchronized(lock) {
            val removed = siteCookies.remove(siteId.value)?.values?.toList().orEmpty()
            siteCookieSnapshots.remove(siteId.value)
            Triple(removed, siteBaseUrls[siteId.value], siteMirrorUrls[siteId.value])
        }
        val removed = cleared.first
        val baseUrl = cleared.second
        val mirrorUrl = cleared.third

        // 先清盘再递增 generation，避免加载中的 hydrate 在清盘前拿到旧数据且 generation 未变化。
        val persistenceLock = persistenceLocks.getOrPut(siteId.value) { Any() }
        synchronized(persistenceLock) {
            pendingPersistFutures.remove(siteId.value)?.cancel(false)
            pendingPersistSnapshots.remove(siteId.value)
            pendingPersistRetries.remove(siteId.value)
            runCatching { persistence.clear(siteId) }
            synchronized(lock) {
                clearGenerations[siteId.value] = (clearGenerations[siteId.value] ?: 0L) + 1L
                // 清除期间并发的 hydrate/save 可能把旧数据写回内存，这里再次移除并标记已水合为空态，
                // 防止 persistence.clear 异常时下次 hydrate 从磁盘复活旧 Cookie。
                siteCookies.remove(siteId.value)
                siteCookieSnapshots.remove(siteId.value)
                lastPersistedSnapshots[siteId.value] = emptyList()
                hydratedSitesSet.add(siteId.value)
            }
        }

        // WebView bridge 调用放到锁外，避免持锁期间发生 IPC 阻塞。
        val baseHost = baseUrl?.host?.lowercase(Locale.ROOT)
        val rootDomain = baseHost?.let { siteRootDomain(it) }?.takeIf { it != baseHost }
        val mirrorHost = mirrorUrl?.host?.lowercase(Locale.ROOT)
        val mirrorRoot = mirrorHost?.let { siteRootDomain(it) }?.takeIf { it != mirrorHost }

        val urls = LinkedHashSet<String>()
        if (baseUrl != null) {
            urls.add(baseUrl.toString())
            if (baseUrl.encodedPath != "/") {
                urls.add(baseUrl.newBuilder().encodedPath("/").build().toString())
            }
        }
        if (baseHost != null && !rootDomain.isNullOrBlank()) {
            urls.add("https://$rootDomain/")
        }
        if (mirrorUrl != null) {
            urls.add(mirrorUrl.toString())
            if (mirrorUrl.encodedPath != "/") {
                urls.add(mirrorUrl.newBuilder().encodedPath("/").build().toString())
            }
        }
        if (mirrorHost != null && !mirrorRoot.isNullOrBlank()) {
            urls.add("https://$mirrorRoot/")
        }
        val targetUrls = urls.toList()

        val webViewNames = LinkedHashSet<String>()
        for (targetUrl in targetUrls) {
            runCatching { webViewBridge.getCookie(targetUrl) }.getOrNull()
                ?.split(';')
                ?.forEach { part ->
                    part.trim().substringBefore('=', "").takeIf { it.isNotBlank() }?.let {
                        webViewNames.add(it)
                    }
                }
        }

        val namesToClear = LinkedHashSet<String>()
        val expirations = LinkedHashSet<String>()
        for (cookie in removed) {
            namesToClear.add(cookie.name)
            expirations.addAll(
                buildExpiryHeaders(cookie.name, cookie.path.ifEmpty { "/" }, cookie.domain, rootDomain),
            )
            if (mirrorHost != null) {
                expirations.addAll(
                    buildExpiryHeaders(cookie.name, "/", mirrorHost, mirrorRoot),
                )
            }
        }
        for (name in webViewNames) {
            namesToClear.add(name)
            expirations.addAll(buildExpiryHeaders(name, "/", baseHost, rootDomain))
            if (mirrorHost != null) {
                expirations.addAll(buildExpiryHeaders(name, "/", mirrorHost, mirrorRoot))
            }
        }

        for (targetUrl in targetUrls) {
            for (expiredHeader in expirations) {
                runCatching { webViewBridge.setCookie(targetUrl, expiredHeader) }
            }
        }
        if (targetUrls.isNotEmpty()) {
            runCatching { webViewBridge.flush() }
            verifyWebViewCleared(targetUrls, namesToClear, baseHost, rootDomain, mirrorHost, mirrorRoot)
        }
    }

    private fun buildExpiryHeaders(
        name: String,
        path: String,
        domain: String?,
        rootDomain: String?,
    ): List<String> {
        val bases = LinkedHashSet<String>()
        fun addBase(targetPath: String, targetDomain: String?) {
            val base = "$name=; Path=$targetPath; Max-Age=0; Expires=$EPOCH_EXPIRES"
            bases.add(
                if (targetDomain.isNullOrBlank()) base else "$base; Domain=$targetDomain",
            )
        }
        // 无条件追加 host-only 过期头（不带 Domain），确保 Android CookieManager 能清掉会话 Cookie。
        addBase(path, null)
        if (path != "/") {
            addBase("/", null)
        }
        addBase(path, domain)
        if (path != "/") {
            addBase("/", domain)
        }
        if (!domain.isNullOrBlank()) {
            addBase("/", domain)
            if (!domain.startsWith(".")) {
                addBase("/", ".$domain")
            }
        }
        if (!rootDomain.isNullOrBlank() && rootDomain != domain) {
            addBase("/", rootDomain)
            addBase("/", ".$rootDomain")
        }
        val result = ArrayList<String>(bases.size * 2)
        for (base in bases) {
            result.add("$base; Secure; HttpOnly")
            result.add(base)
        }
        return result
    }

    private fun verifyWebViewCleared(
        targetUrls: List<String>,
        names: Set<String>,
        baseHost: String?,
        rootDomain: String?,
        mirrorHost: String? = null,
        mirrorRoot: String? = null,
    ) {
        if (targetUrls.isEmpty() || names.isEmpty()) return
        repeat(2) { attempt ->
            val residual = LinkedHashSet<String>()
            for (url in targetUrls) {
                val raw = runCatching { webViewBridge.getCookie(url) }.getOrNull() ?: continue
                for (part in raw.split(';')) {
                    val name = part.trim().substringBefore('=', "").trim()
                    if (name.isNotEmpty() && name in names) {
                        residual.add(name)
                    }
                }
            }
            if (residual.isEmpty()) return
            if (attempt == 0) {
                for (url in targetUrls) {
                    for (name in residual) {
                        for (header in buildExpiryHeaders(name, "/", baseHost, rootDomain)) {
                            runCatching { webViewBridge.setCookie(url, header) }
                        }
                        if (mirrorHost != null) {
                            for (header in buildExpiryHeaders(name, "/", mirrorHost, mirrorRoot)) {
                                runCatching { webViewBridge.setCookie(url, header) }
                            }
                        }
                    }
                }
                runCatching { webViewBridge.flush() }
            }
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
        return cookies.joinToString("; ") { "${it.name}=${it.value}" }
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
            if (!url.isHttps) return
            if (findSiteIdForHost(url.host) != siteId) return
            if (sessionGeneration?.isCurrentRequestStaleFor(siteId) == true) return
            val clearGenBefore = synchronized(lock) { clearGenerations[siteId.value] ?: 0L }
            hydrate(siteId, url)

            // 仅含临时 CF Cookie 时跳过 persistenceLock 与快照序列化，仅更新内存。
            val hasNonCfCookie = cookies.any { !isTemporaryCfCookieName(it.name) }
            if (!hasNonCfCookie) {
                synchronized(lock) {
                    if (sessionGeneration?.isCurrentRequestStaleFor(siteId) == true) return
                    if ((clearGenerations[siteId.value] ?: 0L) != clearGenBefore) return
                    applyIncomingCookiesLocked(siteId, url, cookies)
                }
                return
            }

            val persistenceLock = persistenceLocks.getOrPut(siteId.value) { Any() }
            synchronized(persistenceLock) {
                val snapshot = synchronized(lock) {
                    // 持锁后复检 sessionGen 与 clearGenerations，彻底杜绝登出竞态复活旧 Cookie。
                    if (sessionGeneration?.isCurrentRequestStaleFor(siteId) == true) return@synchronized null
                    if ((clearGenerations[siteId.value] ?: 0L) != clearGenBefore) return@synchronized null
                    val nonCfChanged = applyIncomingCookiesLocked(siteId, url, cookies)
                    if (!nonCfChanged) return@synchronized null
                    val entries = siteCookies[siteId.value]
                    if (entries == null) emptyList() else persistedSnapshot(entries.values)
                }
                if (snapshot != null && hydratedSitesSet.contains(siteId.value)) {
                    scheduleOrPersist(siteId, snapshot)
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (!url.isHttps) return emptyList()
            if (findSiteIdForHost(url.host) != siteId) return emptyList()
            if (!hydratedSitesSet.contains(siteId.value)) {
                hydrate(siteId, url)
            }
            val snapshot = siteCookieSnapshots[siteId.value] ?: return emptyList()
            val now = System.currentTimeMillis()
            var hasExpired = false
            val matched = ArrayList<Cookie>(snapshot.size)
            for (cookie in snapshot) {
                if (cookie.expiresAt <= now) {
                    hasExpired = true
                } else if (cookie.matches(url)) {
                    matched.add(cookie)
                }
            }
            if (!hasExpired) return matched
            return pruneExpiredAndMatch(siteId, url, now)
        }
    }

    private fun applyIncomingCookiesLocked(
        siteId: SiteId,
        url: HttpUrl,
        cookies: List<Cookie>,
    ): Boolean {
        if (siteBaseUrls[siteId.value] == null) {
            siteBaseUrls[siteId.value] = url
            refreshHostSnapshotsLocked()
        }
        val entries = siteCookies.getOrPut(siteId.value) { LinkedHashMap() }
        val now = System.currentTimeMillis()
        var nonCfChanged = false
        for (cookie in cookies) {
            val key = cookieKey(cookie)
            val isCf = isTemporaryCfCookieName(cookie.name)
            if (cookie.expiresAt <= now) {
                val removed = entries.remove(key)
                if (removed != null && !isCf) nonCfChanged = true
            } else {
                val prev = entries.put(key, cookie)
                if (!isCf && prev != cookie) nonCfChanged = true
            }
        }
        refreshCookieSnapshotLocked(siteId.value)
        return nonCfChanged
    }

    private fun pruneExpiredAndMatch(siteId: SiteId, url: HttpUrl, now: Long): List<Cookie> {
        synchronized(lock) {
            val entries = siteCookies[siteId.value] ?: return emptyList()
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
            refreshCookieSnapshotLocked(siteId.value)
            return matched.sortedByDescending { it.path.length }
        }
    }

    private fun hydrate(siteId: SiteId, fallbackUrl: HttpUrl? = null) {
        if (hydratedSitesSet.contains(siteId.value)) return
        synchronized(lock) {
            if (hydratedSitesSet.contains(siteId.value)) return
            if (siteBaseUrls[siteId.value] == null && fallbackUrl == null) return
        }
        // 按站点串行化加载：hydratedSitesSet 只在磁盘数据合并完成（或确认已被 clearSite 作废）后标记。
        val siteLock = hydrationLocks.getOrPut(siteId.value) { Any() }
        synchronized(siteLock) {
            val snapshot = synchronized(lock) {
                if (hydratedSitesSet.contains(siteId.value)) return
                val url = siteBaseUrls[siteId.value] ?: fallbackUrl ?: return
                url to (clearGenerations[siteId.value] ?: 0L)
            }
            val url = snapshot.first
            val generation = snapshot.second
            val loaded = runCatching { persistence.load(siteId) }
            val stored = loaded.getOrNull()
            if (stored == null || persistence.hasPendingKeyMissingFailure(siteId)) {
                // 读取失败（Keystore 暂时不可用或处于 3 次缺键阈值前的待重试态）时不标记 hydrated，
                // 待恢复后重试且严禁被后续匿名响应覆盖原有密文。
                return
            }
            synchronized(lock) {
                if ((clearGenerations[siteId.value] ?: 0L) != generation) {
                    // 加载期间发生过 clearSite，丢弃旧磁盘数据，避免已清除 Cookie 复活。
                    return
                }
                hydratedSitesSet.add(siteId.value)
                val entries = siteCookies.getOrPut(siteId.value) { LinkedHashMap() }
                if (stored.isEmpty()) {
                    lastPersistedSnapshots[siteId.value] = emptyList()
                    refreshCookieSnapshotLocked(siteId.value)
                    return
                }
                val now = System.currentTimeMillis()
                for (raw in stored) {
                    if (isTemporaryCfCookieName(extractRawCookieName(raw))) continue
                    val cookie = parseStoredCookie(url, raw) ?: continue
                    if (cookie.expiresAt > now) {
                        entries[cookieKey(cookie)] = cookie
                    }
                }
                refreshCookieSnapshotLocked(siteId.value)
                lastPersistedSnapshots[siteId.value] = persistedSnapshot(entries.values)
            }
        }
    }

    private fun parseStoredCookie(baseUrl: HttpUrl, raw: String): Cookie? {
        if (raw.startsWith(HOST_ONLY_PREFIX)) {
            val sep = raw.indexOf(HOST_ONLY_TAB)
            if (sep > HOST_ONLY_PREFIX.length) {
                val host = raw.substring(HOST_ONLY_PREFIX.length, sep).trim().lowercase(Locale.ROOT)
                val cookieLine = raw.substring(sep + 1)
                val parseUrl = buildUrlForHost(host) ?: baseUrl
                return Cookie.parse(parseUrl, cookieLine)
            }
        }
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

    private fun parseWebViewCookies(
        requestUrl: HttpUrl,
        cookieDomain: String?,
    ): List<Cookie> {
        val rootUrl = requestUrl.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .build()
        val infoCookies = runCatching { webViewBridge.getCookieInfo(requestUrl.toString()) }
            .getOrNull()
            .orEmpty()
            .mapNotNull { raw ->
                parseInfoCookie(rootUrl, raw, requestUrl.host, cookieDomain)
            }
        if (infoCookies.isNotEmpty()) return infoCookies
        val rawHeader = runCatching { webViewBridge.getCookie(requestUrl.toString()) }.getOrNull()
        if (rawHeader.isNullOrBlank()) return emptyList()
        return parseWebViewHeader(requestUrl.host, rootUrl, rawHeader, cookieDomain)
    }

    private fun parseInfoCookie(
        rootUrl: HttpUrl,
        raw: String,
        requestHost: String,
        cookieDomain: String?,
    ): Cookie? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.contains('=')) return null
        val extractedDomain = extractCookieDomain(trimmed)
        val explicitDomain = extractedDomain != null
        val sanitized = sanitizeCookieInfo(trimmed)
        val parseResult = runCatching { Cookie.parse(rootUrl, sanitized) }
        val parsed = if (parseResult.isSuccess) {
            // Cookie.parse 正常返回 null 表示被 PSL/RFC 合法拒绝，绝不进入回退绕过校验。
            parseResult.getOrNull()
        } else {
            // 仅在无 Android Context 导致 PublicSuffixDatabase 抛异常时，严格限定在站点根域 cookieDomain 内回退解析。
            val normalizedHost = requestHost.lowercase(Locale.ROOT)
            val allowedRoot = cookieDomain?.lowercase(Locale.ROOT)
            val sameSiteDomain = extractedDomain?.takeIf { domain ->
                val isSelfOrParent = normalizedHost == domain || normalizedHost.endsWith(".$domain")
                val withinSiteRoot = if (allowedRoot != null) {
                    domain == allowedRoot || domain.endsWith(".$allowedRoot")
                } else {
                    domain == normalizedHost
                }
                isSelfOrParent && withinSiteRoot && domain.contains('.') && !isIpAddress(domain)
            }
            val fallbackUrl = sameSiteDomain?.let { buildUrlForHost(it) } ?: return null
            runCatching { Cookie.parse(fallbackUrl, sanitized) }.getOrNull()
        } ?: return null
        return normalizeSyncedCookie(parsed, requestHost, cookieDomain, explicitDomain, preserveHostOnly = true)
    }

    private fun sanitizeCookieInfo(raw: String): String {
        val parts = raw.split(';')
        if (parts.isEmpty()) return raw
        val kept = ArrayList<String>(parts.size)
        for ((index, part) in parts.withIndex()) {
            val trimmed = part.trim()
            if (trimmed.isEmpty()) continue
            if (index == 0) {
                kept.add(trimmed)
                continue
            }
            val attributeName = trimmed.substringBefore('=').trim().lowercase(Locale.ROOT)
            if (attributeName in KNOWN_COOKIE_ATTRIBUTES) {
                kept.add(trimmed)
            }
        }
        return kept.joinToString("; ")
    }

    private fun parseWebViewHeader(
        requestHost: String,
        rootUrl: HttpUrl,
        rawHeader: String,
        cookieDomain: String? = null,
    ): List<Cookie> = rawHeader.split(';').mapNotNull { part ->
        val trimmed = part.trim()
        if (!trimmed.contains('=')) return@mapNotNull null
        val parsed = Cookie.parse(rootUrl, trimmed) ?: return@mapNotNull null
        normalizeSyncedCookie(
            parsed,
            requestHost,
            cookieDomain,
            explicitDomain = false,
            preserveHostOnly = false,
        )
    }

    private fun normalizeSyncedCookie(
        cookie: Cookie,
        requestHost: String,
        cookieDomain: String?,
        explicitDomain: Boolean,
        preserveHostOnly: Boolean,
    ): Cookie? = runCatching {
        val sensitive = cookie.name in SENSITIVE_SESSION_COOKIES
        val builder = Cookie.Builder()
            .name(cookie.name)
            .value(cookie.value)
            .path(cookie.path.ifEmpty { "/" })
        if (sensitive) {
            // Discourse 会话 Cookie 必须严格 host-only + Secure + HttpOnly，禁止改写为 rootDomain。
            builder.hostOnlyDomain(requestHost)
            builder.secure()
            builder.httpOnly()
        } else {
            if (explicitDomain || !cookie.hostOnly) {
                val domain = cookie.domain.trim().trimStart('.')
                if (domain.isNotEmpty()) builder.domain(domain) else builder.hostOnlyDomain(requestHost)
            } else if (!preserveHostOnly && !cookieDomain.isNullOrEmpty()) {
                builder.domain(cookieDomain)
            } else {
                builder.hostOnlyDomain(requestHost)
            }
            if (cookie.secure) builder.secure()
            if (cookie.httpOnly) builder.httpOnly()
        }
        // 只在原 Cookie 本就持久化时才写 expiresAt，避免把会话 Cookie 误变成永久 Cookie。
        if (cookie.persistent) builder.expiresAt(cookie.expiresAt)
        builder.build()
    }.getOrNull()

    private fun persistedSnapshot(cookies: Collection<Cookie>): List<String> =
        cookies.asSequence()
            .filterNot { isTemporaryCfCookieName(it.name) }
            .map { cookie ->
                // 显式记录 host-only Cookie 的真实源主机，避免重启 hydrate 时被回退改绑到 baseUrl。
                if (cookie.hostOnly) {
                    "$HOST_ONLY_PREFIX${cookie.domain}$HOST_ONLY_TAB${cookie.toString()}"
                } else {
                    cookie.toString()
                }
            }
            .sorted()
            .toList()

    private fun persistIfChanged(siteId: SiteId, snapshot: List<String>): Boolean {
        val changed = synchronized(lock) {
            lastPersistedSnapshots[siteId.value] != snapshot
        }
        if (!changed) return true
        val result = runCatching { persistence.save(siteId, snapshot) }
        if (result.isSuccess) {
            synchronized(lock) {
                lastPersistedSnapshots[siteId.value] = snapshot
            }
            return true
        }
        return result.exceptionOrNull() !is EncryptedStorageUnavailableException
    }

    private fun extractRawCookieName(raw: String): String {
        val cookieLine = if (raw.startsWith(HOST_ONLY_PREFIX)) {
            val sep = raw.indexOf(HOST_ONLY_TAB)
            if (sep > HOST_ONLY_PREFIX.length) raw.substring(sep + 1) else raw
        } else {
            raw
        }
        return cookieLine.trim().substringBefore('=').trim()
    }

    private fun isTemporaryCfCookieName(name: String): Boolean {
        val lower = name.trim().lowercase(Locale.ROOT)
        return lower == CF_CLEARANCE_COOKIE ||
            lower.startsWith("__cf") ||
            lower.startsWith("_cf")
    }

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
        const val EPOCH_EXPIRES = "Thu, 01 Jan 1970 00:00:00 GMT"
        const val DEFAULT_PERSIST_DEBOUNCE_MS = 300L
        private const val MAX_PERSIST_RETRIES = 3
        private const val PERSIST_RETRY_BASE_DELAY_MS = 1_200L

        private const val HOST_ONLY_PREFIX = "@host="
        private const val HOST_ONLY_TAB = '\t'
        // 必须紧跟分号属性分隔符，避免把名为 "domain" 的 Cookie 本体误识别为 Domain 属性。
        private val DOMAIN_ATTRIBUTE_REGEX = Regex("(?i);\\s*domain\\s*=\\s*([^;]+)")
        private val SENSITIVE_SESSION_COOKIES = setOf(
            "_t",
            "_forum_session",
            "A2",
            "PB3_SESSION",
        )
        internal fun isSensitiveSessionCookie(name: String): Boolean =
            name in SENSITIVE_SESSION_COOKIES
        private val KNOWN_COOKIE_ATTRIBUTES = setOf(
            "expires",
            "max-age",
            "domain",
            "path",
            "secure",
            "httponly",
        )
    }
}
