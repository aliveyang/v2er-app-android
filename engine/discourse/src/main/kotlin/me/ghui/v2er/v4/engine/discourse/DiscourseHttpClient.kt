package me.ghui.v2er.v4.engine.discourse

import kotlinx.coroutines.Dispatchers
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
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Locale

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
) {
    private val baseUrl: String = baseUrl.trimEnd('/')

    private val csrfMutex = Mutex()

    @Volatile
    private var cachedCsrf: String? = null

    constructor(
        siteId: SiteId,
        baseUrl: String,
        httpClientFactory: SiteHttpClientFactory,
        challengeDetector: ChallengeDetector,
    ) : this(
        siteId = siteId,
        baseUrl = baseUrl,
        okHttpClient = httpClientFactory.clientFor(siteId, baseUrl),
        challengeDetector = challengeDetector,
    )

    /** Resolves `pathOrUrl` (relative path or absolute URL) against the site's base URL. */
    fun resolveUrl(pathOrUrl: String): String = when {
        pathOrUrl.startsWith("http://") || pathOrUrl.startsWith("https://") -> pathOrUrl
        pathOrUrl.startsWith("/") -> "$baseUrl$pathOrUrl"
        else -> "$baseUrl/$pathOrUrl"
    }

    /**
     * GET a JSON resource. [pathOrUrl] may be a site-relative path (e.g. `/latest.json`) or an
     * absolute URL returned by the server (e.g. a `more_topics_url`).
     */
    suspend fun get(pathOrUrl: String): String {
        val url = resolveUrl(pathOrUrl)
        val request = Request.Builder()
            .url(url)
            .get()
            .applyCommonHeaders()
            .build()
        val response = execute(request)
        if (response.code !in 200..299) {
            throw mapError(response, url, pathOrUrl)
        }
        return handleSuccess(response, url, pathOrUrl)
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
            if (!forceRefresh) {
                cachedCsrf?.let { return@withLock it }
            }
            val path = "/session/csrf.json"
            val url = resolveUrl(path)
            val request = Request.Builder()
                .url(url)
                .get()
                .applyCommonHeaders()
                .build()
            val response = execute(request)
            if (response.code !in 200..299) {
                throw mapError(response, url, path)
            }
            val body = handleSuccess(response, url, path)
            val token = runCatching {
                json.parseToJsonElement(body)
                    .jsonObject["csrf"]
                    ?.let { it as? JsonPrimitive }
                    ?.contentOrNull
            }.getOrNull()
            if (token.isNullOrBlank()) {
                throw ForumError.NetworkFailure(siteId, "无法获取 CSRF 令牌")
            }
            cachedCsrf = token
            token
        }
    }

    /** Drops the cached CSRF token so the next write re-fetches it. */
    fun clearCsrfToken() {
        cachedCsrf = null
    }

    /**
     * Clears the cached CSRF token only when it still matches [staleToken], so concurrent writers
     * do not discard a fresher token fetched by another request.
     */
    private suspend fun invalidateCsrfIfMatches(staleToken: String) {
        csrfMutex.withLock {
            if (cachedCsrf == staleToken) {
                cachedCsrf = null
            }
        }
    }

    /** Seeds the CSRF cache with a token obtained elsewhere (e.g. `/session/current.json`). */
    fun seedCsrfToken(token: String?) {
        if (!token.isNullOrBlank()) {
            cachedCsrf = token
        }
    }

    private suspend fun sendWriteWithCsrf(
        method: String,
        path: String,
        body: String?,
    ): String {
        val url = resolveUrl(path)
        var csrfRetried = false
        while (true) {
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
                throw ForumError.ChallengeRequired(siteId, url)
            }
            if (response.code == 403 && !csrfRetried) {
                val details = parseErrorDetails(response.body)
                if (shouldRetryWithFreshCsrf(response.body, details)) {
                    invalidateCsrfIfMatches(token)
                    csrfRetried = true
                    continue
                }
            }
            throw mapError(response, url, path, checkChallenge = false)
        }
    }

    private suspend fun execute(request: Request): RawResponse = withContext(Dispatchers.IO) {
        try {
            okHttpClient.newCall(request).execute().use { response ->
                RawResponse(
                    code = response.code,
                    headers = response.headers.toMap(),
                    body = response.body?.string().orEmpty(),
                    finalUrl = response.request.url.toString(),
                )
            }
        } catch (e: IOException) {
            throw ForumError.NetworkFailure(siteId, "网络请求失败: ${e.message}", e)
        }
    }

    private fun handleSuccess(
        response: RawResponse,
        requestUrl: String,
        resource: String,
    ): String {
        if (isChallenge(response)) {
            throw ForumError.ChallengeRequired(siteId, requestUrl)
        }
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
            429 -> ForumError.RateLimited(siteId, parseRetryAfterSeconds(response.headers))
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

    private fun shouldRetryWithFreshCsrf(body: String, details: DiscourseErrorDetails): Boolean {
        if (body.contains("BAD CSRF", ignoreCase = true)) return true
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
        headers.entries
            .firstOrNull { it.key.equals("retry-after", ignoreCase = true) }
            ?.value
            ?.trim()
            ?.toLongOrNull()

    private fun Headers.toMap(): Map<String, String> =
        toMultimap().mapValues { (_, values) -> values.firstOrNull().orEmpty() }

    private fun Request.Builder.applyCommonHeaders(): Request.Builder = apply {
        header("Accept", "application/json")
        header("X-Requested-With", "XMLHttpRequest")
        header("Discourse-Present", "true")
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
        private const val HEADER_CSRF_TOKEN = "X-CSRF-Token"
        private const val HEADER_CONTENT_TYPE = "Content-Type"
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
            "log in",
            "sign in",
        )
    }
}
