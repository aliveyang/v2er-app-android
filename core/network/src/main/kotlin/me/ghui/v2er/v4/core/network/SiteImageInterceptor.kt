package me.ghui.v2er.v4.core.network

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Injects the owning site's cookies and User-Agent into image requests (Coil) by resolving the
 * request host through [SiteCookieStore.findSiteIdForHost].
 */
class SiteImageInterceptor(
    private val cookieStore: SiteCookieStore,
    private val userAgentProvider: SiteUserAgentProvider,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val siteId = cookieStore.findSiteIdForHost(request.url.host)
            ?: return chain.proceed(request)

        val builder = request.newBuilder()
            .header(HEADER_USER_AGENT, userAgentProvider.userAgentFor(siteId))
        val cookieHeader = cookieStore.getCookieHeader(siteId, request.url.toString())
        if (!cookieHeader.isNullOrBlank()) {
            builder.header(HEADER_COOKIE, cookieHeader)
        }
        return chain.proceed(builder.build())
    }

    companion object {
        const val HEADER_USER_AGENT = "User-Agent"
        const val HEADER_COOKIE = "Cookie"
    }
}
