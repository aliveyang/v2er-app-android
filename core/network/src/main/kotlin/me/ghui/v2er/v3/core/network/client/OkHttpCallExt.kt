package me.ghui.v2er.v3.core.network.client

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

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
                    cont.resume(response)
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
) : IOException("HTTP $code: $url")

data class HttpBodyResult(
    val code: Int,
    val finalUrl: String,
    val headers: Map<String, String>,
    val body: String,
)

internal suspend fun Call.awaitBodyResult(): HttpBodyResult {
    return awaitResponse().use { res ->
        withContext(Dispatchers.IO) {
            val body = res.body.string()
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

internal suspend fun Call.awaitStatusAndBody(): Triple<Boolean, Int, String> {
    return awaitResponse().use { res ->
        withContext(Dispatchers.IO) {
            val body = if (res.isSuccessful) res.body.string() else ""
            Triple(res.isSuccessful, res.code, body)
        }
    }
}

internal suspend fun Call.awaitIsSuccessful(): Boolean {
    return awaitResponse().use { res ->
        withContext(Dispatchers.IO) {
            res.isSuccessful
        }
    }
}
