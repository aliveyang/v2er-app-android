package me.ghui.v2er.v3.core.network.client

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

object SiteEndpoint {

    fun isOfficialHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        return host.equals(V2exConstants.MAIN_HOST, ignoreCase = true) ||
            host.equals(V2exConstants.LOGIN_HOST, ignoreCase = true) ||
            host.equals(V2exConstants.ROOT_HOST, ignoreCase = true)
    }

    fun parseMirrorUrl(config: NetworkExitConfig): HttpUrl? {
        val raw = config.mirrorOrigin.trim()
        if (raw.isEmpty()) return null
        val url = raw.toHttpUrlOrNull() ?: return null
        if (!url.isHttps) return null
        return url
    }

    fun isMirrorUrl(url: HttpUrl?, config: NetworkExitConfig): Boolean {
        if (url == null) return false
        val mirror = parseMirrorUrl(config) ?: return false
        if (!url.scheme.equals(mirror.scheme, ignoreCase = true) ||
            !url.host.equals(mirror.host, ignoreCase = true) ||
            url.port != mirror.port
        ) {
            return false
        }
        return isPathWithin(url.encodedPath, mirror.encodedPath)
    }

    fun isTrustedCookieUrl(url: HttpUrl?, config: NetworkExitConfig): Boolean {
        if (url == null || !url.isHttps) return false
        if (isOfficialHost(url.host)) return true
        return isMirrorUrl(url, config)
    }

    fun origin(config: NetworkExitConfig): String {
        val mirror = parseMirrorUrl(config) ?: return V2exConstants.BASE_URL
        val defaultPort = HttpUrl.defaultPort(mirror.scheme)
        return if (mirror.port == defaultPort) {
            "${mirror.scheme}://${mirror.host}"
        } else {
            "${mirror.scheme}://${mirror.host}:${mirror.port}"
        }
    }

    fun route(url: HttpUrl, config: NetworkExitConfig): HttpUrl {
        val mirror = parseMirrorUrl(config) ?: return url
        if (!isOfficialHost(url.host)) return url
        val joinedPath = joinPath(mirror.encodedPath, url.encodedPath)
        return url.newBuilder()
            .scheme(mirror.scheme)
            .host(mirror.host)
            .port(mirror.port)
            .encodedPath(joinedPath)
            .build()
    }

    fun route(request: Request, config: NetworkExitConfig): Request {
        val routedUrl = route(request.url, config)
        val hasMirror = parseMirrorUrl(config) != null
        val builder = if (routedUrl == request.url) {
            request.newBuilder()
        } else {
            request.newBuilder().url(routedUrl)
        }
        val referer = request.header("Referer")
        if (referer != null) {
            val refererUrl = referer.toHttpUrlOrNull()
            if (refererUrl != null && isOfficialHost(refererUrl.host)) {
                builder.header("Referer", route(refererUrl, config).toString())
            }
        }
        val originHeader = request.header("Origin")
        if (originHeader != null && hasMirror) {
            val originUrl = originHeader.toHttpUrlOrNull()
            if (originUrl != null && isOfficialHost(originUrl.host)) {
                builder.header("Origin", origin(config))
            }
        }
        return builder.build()
    }

    fun logicalPath(routedUrl: HttpUrl, config: NetworkExitConfig): String {
        val mirror = parseMirrorUrl(config)
        if (mirror != null && isMirrorUrl(routedUrl, config) &&
            mirror.encodedPath != "/" && mirror.encodedPath.isNotEmpty()
        ) {
            val prefix = mirror.encodedPath.trimEnd('/')
            val stripped = routedUrl.encodedPath.removePrefix(prefix)
            return if (stripped.isEmpty()) "/" else stripped
        }
        return routedUrl.encodedPath
    }

    fun logicalCookiePath(cookiePath: String, config: NetworkExitConfig): String {
        val mirror = parseMirrorUrl(config) ?: return cookiePath.ifEmpty { "/" }
        val prefix = mirror.encodedPath.trimEnd('/')
        if (prefix.isEmpty() || prefix == "/") return cookiePath.ifEmpty { "/" }
        if (!isPathWithin(cookiePath, prefix)) return cookiePath.ifEmpty { "/" }
        val stripped = cookiePath.removePrefix(prefix)
        return if (stripped.isEmpty()) "/" else stripped
    }

    fun logicalUrl(
        url: HttpUrl,
        config: NetworkExitConfig,
        preferredHost: String? = null,
        fallbackHost: String = V2exConstants.MAIN_HOST,
    ): HttpUrl {
        if (!isMirrorUrl(url, config)) return url
        val host = when {
            isOfficialHost(preferredHost) -> preferredHost!!
            !preferredHost.isNullOrBlank() && fallbackHost != V2exConstants.MAIN_HOST -> preferredHost
            else -> fallbackHost
        }
        return url.newBuilder()
            .scheme("https")
            .host(host)
            .port(HttpUrl.defaultPort("https"))
            .encodedPath(logicalPath(url, config))
            .build()
    }

    fun resolveRedirect(
        logicalRequestUrl: HttpUrl,
        routedRequestUrl: HttpUrl,
        location: String,
        config: NetworkExitConfig,
    ): HttpUrl? {
        val adjusted = stripMirrorPrefixFromRelativeLocation(location, routedRequestUrl, config)
        val resolved = logicalRequestUrl.resolve(adjusted) ?: return null
        return logicalUrl(resolved, config, logicalRequestUrl.host)
    }

    private fun stripMirrorPrefixFromRelativeLocation(
        location: String,
        routedUrl: HttpUrl,
        config: NetworkExitConfig,
    ): String {
        val mirror = parseMirrorUrl(config) ?: return location
        if (!isMirrorUrl(routedUrl, config) || !location.startsWith("/") || location.startsWith("//")) {
            return location
        }
        val prefix = mirror.encodedPath.trimEnd('/')
        if (prefix.isEmpty()) return location

        val queryIdx = location.indexOf('?').takeIf { it >= 0 } ?: location.length
        val fragIdx = location.indexOf('#').takeIf { it >= 0 } ?: location.length
        val pathEnd = minOf(queryIdx, fragIdx)
        val path = location.substring(0, pathEnd)
        if (!isPathWithin(path, prefix)) return location
        val stripped = path.removePrefix(prefix).ifEmpty { "/" }
        return stripped + location.substring(pathEnd)
    }

    internal fun isPathWithin(path: String, prefix: String): Boolean {
        val cleanPrefix = prefix.trimEnd('/')
        if (cleanPrefix.isEmpty()) return true
        return path == cleanPrefix || path.startsWith("$cleanPrefix/")
    }

    fun joinPath(prefix: String?, path: String?): String {
        val cleanPrefix = (prefix ?: "").trimEnd('/')
        val cleanPath = when {
            path.isNullOrEmpty() -> "/"
            path.startsWith("/") -> path
            else -> "/$path"
        }
        return cleanPrefix + cleanPath
    }
}
