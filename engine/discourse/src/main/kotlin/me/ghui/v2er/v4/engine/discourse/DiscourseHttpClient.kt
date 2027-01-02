package me.ghui.v2er.v4.engine.discourse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import me.ghui.v2er.v4.core.network.SiteTrafficGate
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resumeWithException

/**
 * Thin HTTP layer over the public Discourse JSON API.
 *
 * Responsibilities:
 * - attaches the standard Discourse AJAX headers to every request;
 * - maps HTTP failures to protocol-independent [ForumError] values (Cloudflare challenge, auth,
 *   rate limit, not found, network failure);
 * - manages the `X-CSRF-Token` lifecycle internally: fetches and caches `/session/csrf.json`,
 *   attaches it to write requests, and refreshes it once when a write is rejected with 403.
 */
class DiscourseHttpClient(
    private val siteId: SiteId,
    baseUrl: String,
    private val okHttpClient: OkHttpClient,
    private val challengeDetector: ChallengeDetector,
    private val json: Json = DiscourseJson,
    trafficGate: SiteTrafficGate? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val csrfRefreshWindowMs: Long = DEFAULT_CSRF_REFRESH_WINDOW_MS,
    private val cfCircuitBreakerCooldownMs: Long = DEFAULT_CF_COOLDOWN_MS,
    private val maxResponseBodyBytes: Long = DEFAULT_MAX_RESPONSE_BODY_BYTES,
) {
    private val baseUrl: String = baseUrl.trimEnd('/')
    private val baseHttpUrl: HttpUrl? = this.baseUrl.toHttpUrlOrNull()

    internal var trafficGate: SiteTrafficGate? = trafficGate

    internal fun attachTrafficGate(gate: SiteTrafficGate?) {
        if (gate != null) {
            trafficGate = gate
        }
    }

    private val csrfMutex = Mutex()
    private val csrfGeneration = AtomicLong(0L)

    @Volatile
    private var cachedCsrf: String? = null

    @Volatile
    private var lastCsrfRefreshAtMs: Long = -1L

    @Volatile
    private var cfCooldownUntilMs: Long = -1L

    constructor(
        siteId: SiteId,
        baseUrl: String,
        httpClientFactory: SiteHttpClientFactory,
        challengeDetector: ChallengeDetector,
        trafficGate: SiteTrafficGate? = null,
    ) : this(
        siteId = siteId,
        baseUrl = baseUrl,
        okHttpClient = httpClientFactory.clientFor(siteId, baseUrl),
        challengeDetector = challengeDetector,
        trafficGate = trafficGate,
    )

    /**
     * Resolves `pathOrUrl` (relative path or absolute URL) against the site's base URL.
     * Only relative paths or same-scheme, same-site (same host or root domain) absolute URLs are
     * accepted; third-party hosts and HTTPS -> HTTP downgrades are rejected.
     */
    fun resolveUrl(pathOrUrl: String): String {
        val trimmed = pathOrUrl.trim()
        val resolved = when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> throw rejectNonSiteUrl()
            trimmed.startsWith("/") -> "$baseUrl$trimmed"
            else -> "$baseUrl/$trimmed"
        }
        val parsed = resolved.toHttpUrlOrNull() ?: throw rejectNonSiteUrl()
        if (!isAllowedSiteUrl(parsed)) {
            throw rejectNonSiteUrl()
        }
        return resolved
    }

    private fun rejectNonSiteUrl(): ForumError =
        ForumError.NetworkFailure(siteId, "拒绝访问非当前站点地址")

    private fun isAllowedSiteUrl(url: HttpUrl): Boolean {
        val base = baseHttpUrl ?: return false
        if (url.scheme != base.scheme) return false
        if (base.scheme.equals("https", ignoreCase = true) && !url.isHttps) return false
        val baseHost = base.host.lowercase(Locale.ROOT)
        val host = url.host.lowercase(Locale.ROOT)
        val localHttpBase = base.scheme.equals("http", ignoreCase = true) &&
            (baseHost == "127.0.0.1" || baseHost == "localhost")
        if (localHttpBase) {
            // 仅本地 MockWebServer/调试场景放宽到同 Host+Port。
            return host == baseHost && url.port == base.port
        }
        if (url.port != base.port) return false
        if (host == baseHost) return true
        val rootDomain = if (baseHost.startsWith("www.")) baseHost.removePrefix("www.") else baseHost
        return host == rootDomain || host.endsWith(".$rootDomain")
    }

    /**
     * GET a JSON resource. [pathOrUrl] may be a site-relative path (e.g. `/latest.json`) or an
     * absolute URL returned by the server (e.g. a `more_topics_url`).
     */
    suspend fun get(pathOrUrl: String): String {
        val url = resolveUrl(pathOrUrl)
        checkNotCfCoolingDown(url)
        return gatedRead {
            val request = Request.Builder()
                .url(url)
                .get()
                .applyCommonHeaders()
                .build()
            val response = execute(request)
            if (response.code !in 200..299) {
                throw mapError(response, url, pathOrUrl)
            }
            handleSuccess(response, url, pathOrUrl)
        }
    }

    /** POST a JSON payload, automatically attaching and refreshing the CSRF token. */
    suspend fun postJson(path: String, payload: JsonObject = JsonObject(emptyMap())): String =
        sendWriteWithCsrf(method = "POST", path = path, body = payload.toString())

    /** DELETE a resource, automatically attaching and refreshing the CSRF token. */
    suspend fun delete(path: String): String =
        sendWriteWithCsrf(method = "DELETE", path = path, body = null)

    /** Returns the cached CSRF token, fetching `/session/csrf.json` when absent or forced. */
    suspend fun ensureCsrfToken(forceRefresh: Boolean = false): String {
        if (!forceRefresh) {
            cachedCsrf?.let { return it }
        }
        return csrfMutex.withLock {
            val existing = cachedCsrf
            if (existing != null) {
                if (!forceRefresh) return@withLock existing
                val refreshedAt = lastCsrfRefreshAtMs
                val elapsed = clock() - refreshedAt
                if (refreshedAt >= 0L && elapsed in 0L until csrfRefreshWindowMs) {
                    return@withLock existing
                }
            }
            val path = "/session/csrf.json"
            val url = resolveUrl(path)
            checkNotCfCoolingDown(url)
            val genBeforeFetch = csrfGeneration.get()
            val body = gatedRead {
                val request = Request.Builder()
                    .url(url)
                    .get()
                    .applyCommonHeaders(background = true)
                    .build()
                val response = execute(request)
                if (response.code !in 200..299) {
                    throw mapError(response, url, path)
                }
                handleSuccess(response, url, path)
            }
            val token = runCatching {
                json.parseToJsonElement(body)
                    .jsonObject["csrf"]
                    ?.let { it as? JsonPrimitive }
                    ?.contentOrNull
            }.getOrNull()
            if (token.isNullOrBlank()) {
                throw ForumError.NetworkFailure(siteId, "无法获取 CSRF 令牌")
            }
            // 仅当抓取期间未发生 clearCsrfToken（登出/切号）时才写回缓存，防止旧账号 CSRF 复活。
            if (csrfGeneration.get() == genBeforeFetch) {
                cachedCsrf = token
                lastCsrfRefreshAtMs = clock()
            }
            token
        }
    }

    /** Drops the cached CSRF token so the next write re-fetches it. */
    fun clearCsrfToken() {
        csrfGeneration.incrementAndGet()
        cachedCsrf = null
        lastCsrfRefreshAtMs = -1L
    }

    /** Resets any active Cloudflare challenge circuit breaker cooldown. */
    fun clearChallengeCooldown() {
        cfCooldownUntilMs = -1L
    }

    private fun checkNotCfCoolingDown(url: String) {
        val until = cfCooldownUntilMs
        if (until > 0L && clock() < until) {
            throw ForumError.ChallengeRequired(siteId, url)
        }
    }

    private fun recordCfChallenge() {
        cfCooldownUntilMs = clock() + cfCircuitBreakerCooldownMs
    }

    private fun clearCfChallengeCooldown() {
        if (cfCooldownUntilMs != -1L) {
            cfCooldownUntilMs = -1L
        }
    }

    /**
     * Clears the cached CSRF token only when it still matches [staleToken], so concurrent writers
     * do not discard a fresher token fetched by another request.
     */
    private suspend fun invalidateCsrfIfMatches(staleToken: String) {
        csrfMutex.withLock {
            if (cachedCsrf == staleToken) {
                cachedCsrf = null
                lastCsrfRefreshAtMs = -1L
            }
        }
    }

    /** Seeds the CSRF cache with a token obtained elsewhere (e.g. `/session/current.json`). */
    suspend fun seedCsrfToken(token: String?) {
        if (!token.isNullOrBlank()) {
            csrfMutex.withLock {
                cachedCsrf = token
                lastCsrfRefreshAtMs = clock()
            }
        }
    }

    private suspend fun sendWriteWithCsrf(
        method: String,
        path: String,
        body: String?,
    ): String {
        val url = resolveUrl(path)
        val gate = trafficGate ?: return sendWriteLoop(method, path, url, body)
        gate.checkNotCoolingDown(siteId)
        return gate.withWriteAction(siteId, writeActionKey(method, path, body)) {
            val result = sendWriteLoop(method, path, url, body)
            gate.recordSuccess(siteId)
            result
        }
    }

    private fun writeActionKey(method: String, path: String, body: String?): String {
        if (body.isNullOrEmpty()) return "$method:$path"
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(body.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { byte -> "%02x".format(byte) }
        return "$method:$path:$hex"
    }

    private suspend fun <T> gatedRead(block: suspend () -> T): T {
        val gate = trafficGate ?: return block()
        gate.checkNotCoolingDown(siteId)
        return gate.withReadPermit(siteId) {
            val result = block()
            gate.recordSuccess(siteId)
            result
        }
    }

    private suspend fun sendWriteLoop(
        method: String,
        path: String,
        url: String,
        body: String?,
    ): String {
        var csrfRetried = false
        while (true) {
            checkNotCfCoolingDown(url)
            val token = ensureCsrfToken(forceRefresh = false)
            val requestBuilder = Request.Builder()
                .url(url)
                .applyCommonHeaders()
                .header(HEADER_CSRF_TOKEN, token)
            when (method) {
                "POST" -> requestBuilder.post((body ?: "{}").toRequestBody(JSON_MEDIA_TYPE))
                "DELETE" -> requestBuilder.delete()
                else -> error("Unsupported write method: $method")
            }
            val response = execute(requestBuilder.build())
            if (response.code in 200..299) {
                return handleSuccess(response, url, path)
            }
            if (isChallenge(response)) {
                recordCfChallenge()
                throw ForumError.ChallengeRequired(siteId, url)
            }
            if (response.code == 403 && !csrfRetried) {
                val details = parseErrorDetails(response.body)
                if (shouldRetryWithFreshCsrf(response, details)) {
                    invalidateCsrfIfMatches(token)
                    csrfRetried = true
                    continue
                }
            }
            throw mapError(response, url, path, checkChallenge = false)
        }
    }

    private suspend fun execute(request: Request): RawResponse {
        val response = try {
            awaitCallResponse(okHttpClient.newCall(request))
        } catch (e: IOException) {
            // 不向用户透传底层异常 message，避免泄露代理地址、凭据或内部路径。
            throw ForumError.NetworkFailure(siteId, "网络请求失败，请检查网络或代理设置", e)
        }
        return withContext(Dispatchers.IO) {
            try {
                response.use { res ->
                    RawResponse(
                        code = res.code,
                        headers = res.headers.toMap(),
                        body = readBodyWithLimit(res.body),
                        finalUrl = res.request.url.toString(),
                    )
                }
            } catch (e: IOException) {
                throw ForumError.NetworkFailure(siteId, "网络请求失败，请检查网络或代理设置", e)
            }
        }
    }

    private suspend fun awaitCallResponse(call: Call): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation {
            runCatching { call.cancel() }
        }
        call.enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response) { _, res, _ ->
                            res.close()
                        }
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    private fun readBodyWithLimit(body: ResponseBody?): String {
        if (body == null) return ""
        val limit = maxResponseBodyBytes.coerceAtLeast(1L)
        val declaredLength = body.contentLength()
        if (declaredLength > limit) {
            throw ForumError.NetworkFailure(siteId, "响应内容过大")
        }
        val source = body.source()
        val probe = if (limit == Long.MAX_VALUE) Long.MAX_VALUE else limit + 1L
        if (source.request(probe) || source.buffer.size > limit) {
            throw ForumError.NetworkFailure(siteId, "响应内容过大")
        }
        return source.buffer.readUtf8()
    }

    private fun handleSuccess(
        response: RawResponse,
        requestUrl: String,
        resource: String,
    ): String {
        val finalHttpUrl = response.finalUrl.toHttpUrlOrNull()
        if (finalHttpUrl != null && !isAllowedSiteUrl(finalHttpUrl)) {
            throw ForumError.NetworkFailure(siteId, "拒绝跨站重定向响应")
        }
        if (isChallenge(response)) {
            recordCfChallenge()
            throw ForumError.ChallengeRequired(siteId, requestUrl)
        }
        clearCfChallengeCooldown()
        if (isLoginRedirectResponse(response)) {
            throw ForumError.AuthRequired(siteId)
        }
        return response.body
    }

    private fun isChallenge(response: RawResponse): Boolean =
        challengeDetector.isCloudflareChallenge(response.code, response.headers, response.body)

    private fun mapError(
        response: RawResponse,
        requestUrl: String,
        resource: String,
        checkChallenge: Boolean = true,
    ): ForumError {
        if (checkChallenge && isChallenge(response)) {
            recordCfChallenge()
            return ForumError.ChallengeRequired(siteId, requestUrl)
        }
        val details = parseErrorDetails(response.body)
        return when (response.code) {
            401 -> ForumError.AuthRequired(siteId)
            403 -> when {
                details.isNotLoggedIn() || isLoginRedirectResponse(response) ->
                    ForumError.AuthRequired(siteId)
                else -> ForumError.NetworkFailure(siteId, details.describe(response.code))
            }
            422 -> when {
                details.isNotLoggedIn() -> ForumError.AuthRequired(siteId)
                else -> ForumError.NetworkFailure(siteId, details.describe(response.code))
            }
            429, 503 -> {
                val retryAfter = parseRetryAfterSeconds(response.headers)
                val cooldown = trafficGate?.recordRateLimit(siteId, retryAfter) ?: retryAfter
                ForumError.RateLimited(siteId, cooldown)
            }
            404 -> ForumError.NotFound(siteId, resource)
            else -> ForumError.NetworkFailure(siteId, "HTTP ${response.code}")
        }
    }

    private fun parseErrorDetails(body: String): DiscourseErrorDetails {
        val trimmed = body.trim()
        if (!trimmed.startsWith("{")) return DiscourseErrorDetails()
        val root = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: return DiscourseErrorDetails()
        val errors = when (val raw = root["errors"]) {
            is JsonArray -> raw.mapNotNull { element ->
                when (element) {
                    is JsonPrimitive -> element.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
                    is JsonObject -> {
                        val message = (element["message"] as? JsonPrimitive)?.contentOrNull?.trim()
                            ?: (element["description"] as? JsonPrimitive)?.contentOrNull?.trim()
                        message?.takeIf { it.isNotEmpty() }
                    }
                    else -> null
                }
            }
            is JsonPrimitive -> listOfNotNull(
                raw.contentOrNull?.trim()?.takeIf { it.isNotEmpty() },
            )
            else -> emptyList()
        }
        val errorType = (root["error_type"] as? JsonPrimitive)
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        return DiscourseErrorDetails(errors = errors, errorType = errorType)
    }

    private fun shouldRetryWithFreshCsrf(response: RawResponse, details: DiscourseErrorDetails): Boolean {
        val body = response.body
        if (body.contains("BAD CSRF", ignoreCase = true)) return true
        if (isLoginRedirectResponse(response)) return false
        val contentType = headerValue(response.headers, HEADER_CONTENT_TYPE)
            .orEmpty()
            .lowercase(Locale.ROOT)
        if (contentType.contains(CONTENT_TYPE_HTML) || body.trimStart().startsWith("<")) return false
        if (body.isBlank()) return true
        return !details.hasStructuredError()
    }

    private fun isLoginRedirectResponse(response: RawResponse): Boolean {
        val path = response.finalUrl
            .toHttpUrlOrNull()
            ?.encodedPath
            ?.trimEnd('/')
            ?.lowercase(Locale.ROOT)
            .orEmpty()
        if (path == "/login" || path.endsWith("/login")) return true
        val contentType = headerValue(response.headers, HEADER_CONTENT_TYPE)
            .orEmpty()
            .lowercase(Locale.ROOT)
        if (!contentType.contains(CONTENT_TYPE_HTML)) return false
        val lowerBody = response.body.lowercase(Locale.ROOT)
        return LOGIN_PAGE_MARKERS.any { lowerBody.contains(it) }
    }

    private fun headerValue(headers: Map<String, String>, name: String): String? =
        headers.entries
            .firstOrNull { it.key.equals(name, ignoreCase = true) }
            ?.value

    private fun parseRetryAfterSeconds(headers: Map<String, String>): Long? =
        SiteTrafficGate.parseRetryAfterSeconds(headers)

    private fun Headers.toMap(): Map<String, String> =
        toMultimap().mapValues { (_, values) -> values.firstOrNull().orEmpty() }

    private fun Request.Builder.applyCommonHeaders(background: Boolean = false): Request.Builder = apply {
        header("Accept", "application/json")
        header("X-Requested-With", "XMLHttpRequest")
        if (background) {
            header(HEADER_DISCOURSE_BACKGROUND, "true")
            removeHeader(HEADER_DISCOURSE_PRESENT)
        } else {
            header(HEADER_DISCOURSE_PRESENT, "true")
        }
    }

    private data class RawResponse(
        val code: Int,
        val headers: Map<String, String>,
        val body: String,
        val finalUrl: String,
    )

    private data class DiscourseErrorDetails(
        val errors: List<String> = emptyList(),
        val errorType: String? = null,
    ) {
        fun isNotLoggedIn(): Boolean {
            if (errorType.equals("not_logged_in", ignoreCase = true)) return true
            return errors.any { error ->
                val lower = error.lowercase(Locale.ROOT)
                AUTH_ERROR_MARKERS.any { lower.contains(it) }
            }
        }

        fun hasStructuredError(): Boolean =
            errors.any { it.isNotBlank() } || !errorType.isNullOrBlank()

        fun describe(httpCode: Int): String {
            val joined = errors.filter { it.isNotBlank() }.joinToString("; ")
            if (joined.isNotEmpty()) return joined
            return errorType?.takeIf { it.isNotBlank() } ?: "HTTP $httpCode"
        }
    }

    companion object {
        const val DEFAULT_CSRF_REFRESH_WINDOW_MS = 2_000L
        const val DEFAULT_CF_COOLDOWN_MS = 15_000L
        const val DEFAULT_MAX_RESPONSE_BODY_BYTES = 16L * 1024L * 1024L
        private const val HEADER_CSRF_TOKEN = "X-CSRF-Token"
        private const val HEADER_CONTENT_TYPE = "Content-Type"
        private const val HEADER_DISCOURSE_PRESENT = "Discourse-Present"
        private const val HEADER_DISCOURSE_BACKGROUND = "Discourse-Background"
        private const val CONTENT_TYPE_HTML = "text/html"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val AUTH_ERROR_MARKERS = listOf(
            "not logged in",
            "login required",
            "must be logged in",
            "请先登录",
            "需要登录",
            "未登录",
        )

        private val LOGIN_PAGE_MARKERS = listOf(
            "id=\"login-form\"",
            "id='login-form'",
            "action=\"/session\"",
            "action='/session'",
            "name=\"login\"",
            "name='login'",
        )
    }
}
