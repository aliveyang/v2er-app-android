package me.ghui.v2er.v3.core.network.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

internal const val MAX_HTML_RESPONSE_BODY_BYTES: Long = 16L * 1024L * 1024L

internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation {
        runCatching { cancel() }
    }
    enqueue(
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

/**
 * Thrown for non-2xx (and detected 2xx Cloudflare mitigation) responses while preserving the
 * status code, final URL, headers and body so upper layers can inspect challenges/auth redirects.
 */
class HttpStatusException(
    val code: Int,
    val url: String,
    val headers: Map<String, String>,
    val body: String,
) : IOException("HTTP $code: ${url.substringBefore('?')}")

data class HttpBodyResult(
    val code: Int,
    val finalUrl: String,
    val headers: Map<String, String>,
    val body: String,
)

internal fun readBoundedResponseBody(
    response: Response,
    maxBytes: Long = MAX_HTML_RESPONSE_BODY_BYTES,
): String {
    val body = response.body
    val contentLength = body.contentLength()
    if (contentLength > maxBytes) {
        throw IOException("Response body exceeds limit ($contentLength > $maxBytes bytes)")
    }
    val source = body.source()
    val probeLimit = if (maxBytes == Long.MAX_VALUE) Long.MAX_VALUE else maxBytes + 1L
    if (source.request(probeLimit)) {
        throw IOException("Response body exceeds limit (> $maxBytes bytes)")
    }
    val charset = body.contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8
    return source.buffer.readString(charset)
}

internal suspend fun Call.awaitBodyResult(
    maxBytes: Long = MAX_HTML_RESPONSE_BODY_BYTES,
): HttpBodyResult {
    return awaitResponse().use { res ->
        withContext(Dispatchers.IO) {
            val body = readBoundedResponseBody(res, maxBytes)
            val headers = res.headers.toMultimap()
                .mapValues { (_, values) -> values.firstOrNull().orEmpty() }
            val url = res.request.url.toString()
            if (!res.isSuccessful) {
                throw HttpStatusException(res.code, url, headers, body)
            }
            HttpBodyResult(
                code = res.code,
                finalUrl = url,
                headers = headers,
                body = body,
            )
        }
    }
}

internal suspend fun Call.awaitBodyString(): Pair<String, String> {
    val result = awaitBodyResult()
    return result.body to result.finalUrl
}

internal suspend fun Call.awaitStatusAndBody(
    maxBytes: Long = MAX_HTML_RESPONSE_BODY_BYTES,
): Triple<Boolean, Int, String> {
    return awaitResponse().use { res ->
        withContext(Dispatchers.IO) {
            val body = if (res.isSuccessful) readBoundedResponseBody(res, maxBytes) else ""
            Triple(res.isSuccessful, res.code, body)
        }
    }
}
