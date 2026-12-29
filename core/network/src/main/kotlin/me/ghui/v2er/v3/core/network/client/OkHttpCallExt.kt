package me.ghui.v2er.v3.core.network.client

import kotlinx.coroutines.suspendCancellableCoroutine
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

internal suspend fun Call.awaitBodyString(): Pair<String, String> {
    val response = awaitResponse()
    return response.use { res ->
        val body = res.body.string()
        if (!res.isSuccessful) {
            throw IOException("HTTP ${res.code} ${res.message} for ${res.request.url}")
        }
        body to res.request.url.toString()
    }
}
