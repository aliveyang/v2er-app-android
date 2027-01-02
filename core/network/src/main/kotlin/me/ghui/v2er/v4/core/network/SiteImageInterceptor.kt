package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v3.core.network.client.SiteEndpoint
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Injects the owning site's cookies and User-Agent into image requests (Coil) by resolving the
 * request host through [SiteCookieStore.findSiteIdForHost].
 *
 * Cookies are only attached to HTTPS requests. Mirror hosts are mapped to the site's logical URL
 * before cookie lookup, and host-only cookies are only sent to their exact logical host so session
 * cookies such as `_t` / `A2` never leak to arbitrary subdomains.
 */
class SiteImageInterceptor(
    private val cookieStore: SiteCookieStore,
    private val userAgentProvider: SiteUserAgentProvider,
    private val siteNetworkConfigProvider: SiteNetworkConfigProvider? = null,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val originalUrl = request.url
        val siteId = cookieStore.findSiteIdForHost(originalUrl.host)
        if (siteId == null) {
            // 未归属任何站点的 host（含跨域重定向目标）不得携带任何 Cookie。
            return chain.proceed(request.newBuilder().removeHeader(HEADER_COOKIE).build())
        }

        val config = siteNetworkConfigProvider?.effectiveConfigFor(siteId)
        val canonicalHost = cookieStore.canonicalHostFor(siteId)
        val logicalUrl = if (originalUrl.isHttps && config != null) {
            if (canonicalHost != null) {
                SiteEndpoint.logicalUrl(originalUrl, config, fallbackHost = canonicalHost)
            } else {
                SiteEndpoint.logicalUrl(originalUrl, config)
            }
        } else {
            originalUrl
        }

        val builder = request.newBuilder()
            .header(HEADER_USER_AGENT, userAgentProvider.userAgentFor(siteId))
            .header(HEADER_SEC_FETCH_DEST, "image")
        val initialTag = request.tag(ImageInitialSiteTag::class.java)
        val sameInitialSite = initialTag == null || initialTag.initialSiteId == siteId
        val allowedPath = ImageNetworkGuard.isAllowedImageCookiePath(logicalUrl.encodedPath)
        if (originalUrl.isHttps && sameInitialSite && allowedPath) {
            val cookies = cookieStore.cookieJarFor(siteId).loadForRequest(logicalUrl)
                .filter { cookie ->
                    if (SiteCookieStore.isSensitiveSessionCookie(cookie.name)) {
                        canonicalHost != null &&
                            logicalUrl.host.equals(canonicalHost, ignoreCase = true)
                    } else {
                        !cookie.hostOnly || cookie.domain.equals(logicalUrl.host, ignoreCase = true)
                    }
                }
            if (cookies.isNotEmpty()) {
                val cookieHeader = cookies.joinToString("; ") { "${it.name}=${it.value}" }
                builder.header(HEADER_COOKIE, cookieHeader)
            } else {
                builder.removeHeader(HEADER_COOKIE)
            }
        } else {
            // 明文 HTTP、跨站重定向回站内或非图片路径严禁携带站点 Cookie。
            builder.removeHeader(HEADER_COOKIE)
        }
        return chain.proceed(builder.build())
    }

    companion object {
        const val HEADER_USER_AGENT = "User-Agent"
        const val HEADER_COOKIE = "Cookie"
        const val HEADER_SEC_FETCH_DEST = "Sec-Fetch-Dest"
    }
}
