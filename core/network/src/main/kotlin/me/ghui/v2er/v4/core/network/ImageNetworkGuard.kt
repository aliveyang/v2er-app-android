package me.ghui.v2er.v4.core.network

import okhttp3.Dns
import okhttp3.HttpUrl
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale

/**
 * Prevents SSRF from untrusted image URLs by blocking DNS resolutions that point to loopback,
 * RFC1918 private, link-local, CGNAT, ULA, multicast, or unspecified addresses.
 */
object ImageNetworkGuard {

    fun wrapDns(
        delegate: Dns,
        allowedBypassHosts: () -> Set<String> = { emptySet() },
    ): Dns = Dns { hostname ->
        val bypassHosts = allowedBypassHosts()
        val addresses = delegate.lookup(hostname)
        if (bypassHosts.any { it.equals(hostname, ignoreCase = true) }) {
            return@Dns addresses
        }
        val safe = addresses.filterNot(::isBlockedAddress)
        if (safe.isEmpty()) {
            throw UnknownHostException("Blocked non-public address for host: $hostname")
        }
        safe
    }

    fun isBlockedAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        return when (address) {
            is Inet4Address -> isBlockedIpv4Bytes(bytes)
            is Inet6Address -> isBlockedIpv6Bytes(bytes)
            else -> isBlockedIpv4Bytes(bytes)
        }
    }

    /**
     * Validates an image request URL before DNS/proxy dispatch so that HTTP proxies or local
     * proxy bypass hosts can never be abused to reach localhost, `.local`, private IP literals,
     * or privileged non-HTTP ports (`< 1024` other than 80/443).
     */
    fun validateTargetUrl(url: HttpUrl) {
        val scheme = url.scheme.lowercase(Locale.ROOT)
        if (scheme != "https" && scheme != "http") {
            throw BlockedImageTargetException("Blocked disallowed image scheme: $scheme")
        }
        val port = url.port
        if (port !in 1..65535 || (port < 1024 && port != 80 && port != 443)) {
            throw BlockedImageTargetException("Blocked privileged non-HTTP port for image request: $port")
        }
        val host = url.host.trim().lowercase(Locale.ROOT).trimEnd('.')
        if (host.isEmpty() || host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local")) {
            throw BlockedImageTargetException("Blocked local host for image request: $host")
        }
        val bareHost = host.removePrefix("[").removeSuffix("]")
        if (bareHost.contains(':')) {
            val addr = runCatching { InetAddress.getByName(bareHost) }.getOrNull()
            if (addr == null || isBlockedAddress(addr)) {
                throw BlockedImageTargetException("Blocked non-public IP for image request: $host")
            }
        } else if (isIpLiteral(bareHost)) {
            val ipv4Bytes = parseCanonicalIpv4Bytes(bareHost)
            if (ipv4Bytes == null || isBlockedIpv4Bytes(ipv4Bytes)) {
                throw BlockedImageTargetException("Blocked non-public or non-canonical IP for image request: $host")
            }
        }
    }

    private fun isIpLiteral(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size in 1..4 && parts.all(::isNumericIpv4Part)) return true
        return false
    }

    private fun isNumericIpv4Part(part: String): Boolean {
        if (part.isEmpty()) return false
        if (part.startsWith("0x", ignoreCase = true)) {
            return part.length > 2 && part.substring(2).all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        }
        return part.all(Char::isDigit)
    }

    /**
     * Parses only strict canonical dotted-quad decimal IPv4 (no leading zeros, no hex, no short
     * forms) so octal forms like `0177.0.0.1` cannot exploit JVM-vs-proxy parser differentials.
     */
    private fun parseCanonicalIpv4Bytes(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val bytes = ByteArray(4)
        for (i in 0 until 4) {
            val part = parts[i]
            if (part.isEmpty() || (part.length > 1 && part[0] == '0')) return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            bytes[i] = value.toByte()
        }
        return bytes
    }

    private fun isBlockedIpv4Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return true
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        // 0.0.0.0/8 ("this" network)
        if (b0 == 0) return true
        // 10.0.0.0/8 (RFC1918)
        if (b0 == 10) return true
        // 100.64.0.0/10 (RFC6598 CGNAT)
        if (b0 == 100 && b1 in 64..127) return true
        // 127.0.0.0/8 (loopback)
        if (b0 == 127) return true
        // 169.254.0.0/16 (link-local / cloud metadata)
        if (b0 == 169 && b1 == 254) return true
        // 172.16.0.0/12 (RFC1918)
        if (b0 == 172 && b1 in 16..31) return true
        // 192.0.0.0/24 (IETF protocol assignments)
        if (b0 == 192 && b1 == 0 && b2 == 0) return true
        // 192.168.0.0/16 (RFC1918)
        if (b0 == 192 && b1 == 168) return true
        // 198.18.0.0/15 (benchmarking), 224.0.0.0/4+ (multicast/reserved)
        if (b0 == 198 && (b1 == 18 || b1 == 19)) return true
        if (b0 >= 224) return true
        return false
    }

    private fun isBlockedIpv6Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 16) return true
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        // fc00::/7 (Unique Local Address)
        if ((b0 and 0xFE) == 0xFC) return true
        // 64:ff9b::/96 (NAT64 well-known prefix -> check embedded IPv4)
        val isNat64 = b0 == 0x00 && b1 == 0x64 &&
            (bytes[2].toInt() and 0xFF) == 0xFF &&
            (bytes[3].toInt() and 0xFF) == 0x9B &&
            (4 until 12).all { bytes[it] == 0.toByte() }
        if (isNat64) {
            return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16))
        }
        // IPv4-mapped IPv6 ::ffff:0:0/96
        val isIpv4Mapped = (0 until 10).all { bytes[it] == 0.toByte() } &&
            bytes[10] == 0xFF.toByte() &&
            bytes[11] == 0xFF.toByte()
        if (isIpv4Mapped) {
            return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16))
        }
        return false
    }

    /**
     * Checks whether a request path is a plausible image/media asset path so that arbitrary HTML
     * or state-changing endpoints on a site never receive session cookies via image requests.
     * Rejects raw or percent-encoded path traversal sequences (`..`, `%2e%2e`, `%2f`, `%5c`, `\`).
     */
    fun isAllowedImageCookiePath(encodedPath: String): Boolean {
        val path = encodedPath.lowercase(Locale.ROOT)
        if (path.contains("..") ||
            path.contains("\\") ||
            path.contains("%2e%2e") ||
            path.contains("%2f") ||
            path.contains("%5c")
        ) {
            return false
        }
        if (IMAGE_PATH_PREFIXES.any { path.startsWith(it) }) return true
        val lastSegment = path.substringAfterLast('/')
        val ext = lastSegment.substringAfterLast('.', "")
        return ext.isNotEmpty() && ext in IMAGE_EXTENSIONS
    }

    private val IMAGE_PATH_PREFIXES = listOf(
        "/uploads/",
        "/user_avatar/",
        "/letter_avatar_proxy/",
        "/images/",
        "/avatar/",
        "/gravatar/",
        "/static/",
        "/media/",
    )

    private val IMAGE_EXTENSIONS = setOf(
        "png", "jpg", "jpeg", "gif", "webp", "avif", "bmp", "ico", "svg",
    )
}

/**
 * Tag attached by the application-level interceptor on the initial image request so the network
 * interceptor can detect cross-site redirects (e.g., evil.com -> 302 -> linux.do) and suppress
 * site cookie injection.
 */
internal data class ImageInitialSiteTag(val initialSiteId: me.ghui.v2er.v4.core.forum.SiteId?)

/**
 * Thrown when an image request tries to access a disallowed port or private network target.
 */
class BlockedImageTargetException(message: String) : IOException(message)
