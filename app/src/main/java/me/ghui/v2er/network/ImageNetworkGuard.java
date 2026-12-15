package me.ghui.v2er.network;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Locale;

import okhttp3.Dns;
import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.Response;

/**
 * Blocks image requests to local/private networks and validates redirects.
 */
public final class ImageNetworkGuard implements Dns, Interceptor {
    public static final ImageNetworkGuard INSTANCE = new ImageNetworkGuard();

    private ImageNetworkGuard() {
    }

    public static boolean isSafeUrl(String value) {
        return isSafeUrl(HttpUrl.parse(value), NetworkConfigStore.get());
    }

    public static boolean isSafeUrl(HttpUrl url) {
        return isSafeUrl(url, NetworkConfigStore.get());
    }

    static boolean isSafeUrl(HttpUrl url, NetworkConfig config) {
        if (url == null) return false;
        String scheme = url.scheme();
        if (!"https".equals(scheme)) return false;
        if (!url.username().isEmpty() || !url.password().isEmpty()) return false;
        int port = url.port();
        boolean standardPort = port == 443;
        if (!standardPort && !SiteEndpoint.isMirrorOrigin(url, config)) return false;
        String host = normalizeHost(url.host());
        if (isBlockedHostName(host)) return false;
        return !isBlockedLiteral(host);
    }

    @Override
    public List<InetAddress> lookup(String hostname) throws UnknownHostException {
        String host = normalizeHost(hostname);
        if (isBlockedHostName(host)) {
            throw new UnknownHostException("Blocked host: " + hostname);
        }
        List<InetAddress> addresses = Dns.SYSTEM.lookup(hostname);
        if (addresses.isEmpty()) {
            throw new UnknownHostException("No address: " + hostname);
        }
        for (InetAddress address : addresses) {
            if (isBlockedAddress(address)) {
                throw new UnknownHostException("Blocked private address: " + hostname);
            }
        }
        return addresses;
    }

    @Override
    public Response intercept(Chain chain) throws IOException {
        if (!isSafeUrl(chain.request().url(), NetworkCallContext.currentConfig())) {
            throw new IOException("Blocked unsafe image URL");
        }
        return chain.proceed(chain.request());
    }

    private static String normalizeHost(String host) {
        String normalized = host == null ? "" : host.toLowerCase(Locale.ROOT);
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private static boolean isBlockedHostName(String host) {
        return host.isEmpty()
                || host.equals("localhost")
                || host.endsWith(".localhost")
                || host.endsWith(".local")
                || host.endsWith(".localdomain");
    }

    private static boolean isBlockedLiteral(String host) {
        if (!host.contains(":") && !isNumericHost(host)) return false;
        try {
            return isBlockedAddress(InetAddress.getByName(host));
        } catch (UnknownHostException | SecurityException e) {
            return true;
        }
    }

    private static boolean isNumericHost(String host) {
        return host.matches("(?i)^[0-9.]+$")
                || host.matches("(?i)^0x[0-9a-f.]+$")
                || host.matches("^0[0-9.]+$");
    }

    public static boolean isBlockedAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isMulticastAddress()) {
            return true;
        }
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            int first = raw[0] & 0xff;
            int second = raw[1] & 0xff;
            int third = raw[2] & 0xff;
            if (first == 0 || first >= 224
                    || (first == 100 && second >= 64 && second <= 127)
                    || (first == 192 && second == 0 && third == 0)
                    || (first == 198 && (second == 18 || second == 19))) {
                return true;
            }
        }
        if (address instanceof Inet6Address) {
            byte[] bytes = raw;
            if ((bytes[0] & 0xfe) == 0xfc) return true;
            boolean zeroPrefix = true;
            for (int i = 0; i < 10; i++) {
                if (bytes[i] != 0) {
                    zeroPrefix = false;
                    break;
                }
            }
            if (zeroPrefix && (bytes[10] & 0xff) == 0xff && (bytes[11] & 0xff) == 0xff) {
                try {
                    byte[] ipv4 = {bytes[12], bytes[13], bytes[14], bytes[15]};
                    return isBlockedAddress(InetAddress.getByAddress(ipv4));
                } catch (UnknownHostException e) {
                    return true;
                }
            }
            if (zeroPrefix && bytes[10] == 0 && bytes[11] == 0) {
                return true;
            }
        }
        return false;
    }

}
