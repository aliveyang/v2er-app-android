package me.ghui.v2er.v3.core.network.client

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.ProtocolException

/**
 * Handles mirror origin rewriting and safe manual redirect following:
 * - Up to [MAX_FOLLOW_UPS] (20) redirect hops
 * - Blocks HTTPS -> HTTP downgrade
 * - Strips `Authorization`, `Origin`, `Referer` on cross-origin redirects
 * - Always strips `Host`, `Cookie`, `Proxy-Authorization` before re-issuing
 */
class SiteRequestInterceptor(
    private val configProvider: NetworkConfigProvider,
) : Interceptor {

    constructor(fixedConfig: NetworkExitConfig) : this(NetworkConfigProvider { fixedConfig })

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val config = configProvider.currentConfig()
        val original = chain.request()
        var logicalUrl = SiteEndpoint.logicalUrl(original.url, config)
        var routed = SiteEndpoint.route(original, config)

        for (followUps in 0..MAX_FOLLOW_UPS) {
            val response = chain.proceed(routed)
            if (!needsFollowUp(response)) {
                return response
            }
            val location = response.header("Location") ?: return response
            val nextLogicalUrl = SiteEndpoint.resolveRedirect(
                logicalRequestUrl = logicalUrl,
                routedRequestUrl = routed.url,
                location = location,
                config = config,
            ) ?: return response

            if (logicalUrl.isHttps && !nextLogicalUrl.isHttps) {
                response.close()
                throw ProtocolException("Refusing insecure redirect from HTTPS to HTTP")
            }

            val nextRequest = followUpRequest(response, logicalUrl, nextLogicalUrl) ?: return response
            response.close()

            if (followUps == MAX_FOLLOW_UPS) {
                throw ProtocolException("Too many follow-up requests: $MAX_FOLLOW_UPS")
            }

            logicalUrl = nextLogicalUrl
            routed = SiteEndpoint.route(nextRequest, config)
        }
        throw ProtocolException("Too many follow-up requests: $MAX_FOLLOW_UPS")
    }

    private fun needsFollowUp(response: Response): Boolean {
        if (response.header("Location") == null) return false
        return response.code in REDIRECT_CODES
    }

    private fun followUpRequest(
        response: Response,
        logicalFrom: HttpUrl,
        logicalTo: HttpUrl,
    ): Request? {
        val code = response.code
        val request = response.request
        if ((code == 307 || code == 308) && request.body?.isOneShot() == true) {
            return null
        }

        val isCrossOrigin = !sameOrigin(logicalFrom, logicalTo)
        // 禁止跨源 307/308 重定向保留 POST/PUT/DELETE/PATCH 请求体（避免泄露表单与 once CSRF Token）。
        if (isCrossOrigin &&
            (code == 307 || code == 308) &&
            !request.method.equals("GET", ignoreCase = true) &&
            !request.method.equals("HEAD", ignoreCase = true)
        ) {
            return null
        }

        val builder = request.newBuilder().url(logicalTo)
        builder.removeHeader("Host")
        builder.removeHeader("Cookie")
        builder.removeHeader("Proxy-Authorization")

        if (isCrossOrigin) {
            builder.removeHeader("Authorization")
            builder.removeHeader("User-Api-Key")
            builder.removeHeader("Api-Key")
            builder.removeHeader("X-Api-Key")
            builder.removeHeader("X-CSRF-Token")
            builder.removeHeader("Origin")
            builder.removeHeader("Referer")
        }

        val method = request.method
        if ((code == 303 && !method.equals("HEAD", ignoreCase = true)) ||
            ((code == 301 || code == 302) &&
                !method.equals("GET", ignoreCase = true) &&
                !method.equals("HEAD", ignoreCase = true))
        ) {
            builder.method("GET", null)
            builder.removeHeader("Transfer-Encoding")
            builder.removeHeader("Content-Length")
            builder.removeHeader("Content-Type")
        }

        return builder.build()
    }

    private fun sameOrigin(first: HttpUrl, second: HttpUrl): Boolean =
        first.scheme == second.scheme &&
            first.host.equals(second.host, ignoreCase = true) &&
            first.port == second.port

    companion object {
        const val MAX_FOLLOW_UPS = 20
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
