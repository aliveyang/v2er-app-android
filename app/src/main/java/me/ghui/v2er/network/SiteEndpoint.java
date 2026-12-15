package me.ghui.v2er.network;

import java.util.Locale;

import okhttp3.HttpUrl;
import okhttp3.Request;

public final class SiteEndpoint {
    private SiteEndpoint() {
    }

    public static String baseUrl() {
        NetworkConfig config = NetworkConfigStore.get();
        return config.hasMirror() ? config.mirrorOrigin : Constants.BASE_URL;
    }

    public static String origin() {
        return origin(NetworkConfigStore.get());
    }

    static String origin(NetworkConfig config) {
        String baseValue = config.hasMirror() ? config.mirrorOrigin : Constants.BASE_URL;
        HttpUrl base = HttpUrl.parse(baseValue);
        if (base == null) {
            return Constants.BASE_URL;
        }
        return base.scheme() + "://" + base.host()
                + (base.port() == HttpUrl.defaultPort(base.scheme())
                ? "" : ":" + base.port());
    }

    public static String baseUrlForWebView() {
        String base = baseUrl();
        HttpUrl url = HttpUrl.parse(base);
        if (url != null && !"/".equals(url.encodedPath()) && !base.endsWith("/")) {
            return base + "/";
        }
        return base;
    }

    public static boolean isOfficialHost(String host) {
        if (host == null) {
            return false;
        }
        String normalized = host.toLowerCase(Locale.ROOT);
        return normalized.equals(Constants.HOST_NAME)
                || normalized.endsWith("." + Constants.HOST_NAME);
    }

    public static boolean isTrustedHost(String host) {
        if (isOfficialHost(host)) {
            return true;
        }
        HttpUrl mirror = NetworkConfigStore.get().mirrorUrl();
        return mirror != null && mirror.host().equalsIgnoreCase(host);
    }

    public static boolean isTrustedCookieUrl(HttpUrl url) {
        return isTrustedCookieUrl(url, NetworkCallContext.currentConfig());
    }

    static boolean isTrustedCookieUrl(HttpUrl url, NetworkConfig config) {
        if (url == null || config == null || !url.isHttps()
                || !url.username().isEmpty() || !url.password().isEmpty()) {
            return false;
        }
        String host = url.host().toLowerCase(Locale.ROOT);
        if (Constants.MAIN_HOST_NAME.equals(host)
                || Constants.LOGIN_HOST_NAME.equals(host)
                || Constants.HOST_NAME.equals(host)) {
            return url.port() == HttpUrl.defaultPort("https");
        }
        return isMirrorUrl(url, config);
    }

    public static boolean isAllowedInternalUrl(HttpUrl url) {
        return isAllowedInternalUrl(url, NetworkConfigStore.get());
    }

    static boolean isAllowedInternalUrl(HttpUrl url, NetworkConfig config) {
        if (url == null) {
            return false;
        }
        if (isOfficialHost(url.host())) {
            return url.isHttps() && url.port() == HttpUrl.defaultPort("https");
        }
        return isMirrorUrl(url, config);
    }

    static boolean isMirrorOrigin(HttpUrl url, NetworkConfig config) {
        if (url == null || config == null || !url.isHttps()) {
            return false;
        }
        HttpUrl mirror = config.mirrorUrl();
        return mirror != null && mirror.isHttps()
                && mirror.host().equalsIgnoreCase(url.host())
                && mirror.port() == url.port();
    }

    static boolean isMirrorUrl(HttpUrl url, NetworkConfig config) {
        if (!isMirrorOrigin(url, config)) {
            return false;
        }
        HttpUrl mirror = config.mirrorUrl();
        return mirror != null && isPathWithin(url.encodedPath(), mirror.encodedPath());
    }

    static boolean isPathWithin(String path, String prefix) {
        if (path == null || prefix == null) {
            return false;
        }
        String normalizedPrefix = "/".equals(prefix) || prefix.isEmpty()
                ? "/" : prefix;
        if (!path.startsWith(normalizedPrefix)) {
            return false;
        }
        if ("/".equals(normalizedPrefix) || path.length() == normalizedPrefix.length()) {
            return true;
        }
        return normalizedPrefix.endsWith("/")
                || path.charAt(normalizedPrefix.length()) == '/';
    }

    public static HttpUrl route(HttpUrl url) {
        return route(url, NetworkCallContext.currentConfig());
    }

    static HttpUrl route(HttpUrl url, NetworkConfig config) {
        HttpUrl mirror = config.mirrorUrl();
        if (mirror == null || url == null || !url.isHttps()
                || url.port() != HttpUrl.defaultPort("https")
                || !isRoutableHost(url.host())) {
            return url;
        }
        String combinedPath = joinPath(mirror.encodedPath(), url.encodedPath());
        return url.newBuilder()
                .scheme(mirror.scheme())
                .host(mirror.host())
                .port(mirror.port())
                .encodedPath(combinedPath)
                .build();
    }

    public static Request route(Request request) {
        return route(request, NetworkCallContext.currentConfig());
    }

    static Request route(Request request, NetworkConfig config) {
        HttpUrl routedUrl = route(request.url(), config);
        Request.Builder builder = routedUrl.equals(request.url())
                ? request.newBuilder()
                : request.newBuilder().url(routedUrl);
        String referer = request.header("Referer");
        if (referer != null) {
            HttpUrl refererUrl = HttpUrl.parse(referer);
            if (refererUrl != null && isOfficialHost(refererUrl.host())) {
                builder.header("Referer", route(refererUrl, config).toString());
            }
        }
        String origin = request.header("Origin");
        if (origin != null) {
            HttpUrl originUrl = HttpUrl.parse(origin);
            if (originUrl != null && isOfficialHost(originUrl.host())
                    && config.hasMirror()) {
                builder.header("Origin", origin(config));
            }
        }
        return builder.build();
    }

    public static HttpUrl cookieUrl(HttpUrl url) {
        return route(url);
    }

    public static String logicalPath(HttpUrl routedUrl) {
        return logicalPath(routedUrl, NetworkCallContext.currentConfig());
    }

    static String logicalPath(HttpUrl routedUrl, NetworkConfig config) {
        if (routedUrl == null) {
            return "";
        }
        HttpUrl mirror = config.mirrorUrl();
        if (mirror != null && isMirrorUrl(routedUrl, config)
                && !"/".equals(mirror.encodedPath())
                && !"".equals(mirror.encodedPath())) {
            String prefix = mirror.encodedPath();
            String path = routedUrl.encodedPath();
            String stripped = path.substring(prefix.length());
            return stripped.isEmpty() ? "/" : stripped;
        }
        return routedUrl.encodedPath();
    }

    static HttpUrl logicalUrl(HttpUrl url, NetworkConfig config) {
        return logicalUrl(url, config, null);
    }

    static HttpUrl logicalUrl(HttpUrl url, NetworkConfig config,
                              String preferredHost) {
        if (url == null || !isMirrorUrl(url, config)) {
            return url;
        }
        String host = preferredHost;
        if (host == null || !isOfficialHost(host)) {
            host = Constants.MAIN_HOST_NAME;
        }
        return url.newBuilder()
                .scheme("https")
                .host(host)
                .port(HttpUrl.defaultPort("https"))
                .encodedPath(logicalPath(url, config))
                .build();
    }

    static HttpUrl resolveRedirect(HttpUrl logicalRequestUrl, HttpUrl routedRequestUrl,
                                   String location, NetworkConfig config) {
        if (logicalRequestUrl == null || location == null) {
            return null;
        }
        String adjusted = stripMirrorPrefixFromRelativeLocation(
                location, routedRequestUrl, config);
        HttpUrl resolved = logicalRequestUrl.resolve(adjusted);
        if (resolved == null) {
            return null;
        }
        return logicalUrl(resolved, config, logicalRequestUrl.host());
    }

    private static String stripMirrorPrefixFromRelativeLocation(
            String location, HttpUrl routedUrl, NetworkConfig config) {
        if (config == null || !config.hasMirror() || routedUrl == null
                || !isMirrorUrl(routedUrl, config)
                || !location.startsWith("/") || location.startsWith("//")) {
            return location;
        }
        HttpUrl mirror = config.mirrorUrl();
        if (mirror == null) {
            return location;
        }
        String prefix = mirror.encodedPath();
        if (prefix == null || prefix.isEmpty() || "/".equals(prefix)) {
            return location;
        }
        int pathEnd = location.length();
        int query = location.indexOf('?');
        if (query >= 0 && query < pathEnd) {
            pathEnd = query;
        }
        int fragment = location.indexOf('#');
        if (fragment >= 0 && fragment < pathEnd) {
            pathEnd = fragment;
        }
        String path = location.substring(0, pathEnd);
        if (!isPathWithin(path, prefix)) {
            return location;
        }
        String stripped = path.substring(prefix.length());
        if (stripped.isEmpty()) {
            stripped = "/";
        }
        return stripped + location.substring(pathEnd);
    }

    private static boolean isRoutableHost(String host) {
        return Constants.MAIN_HOST_NAME.equalsIgnoreCase(host)
                || Constants.LOGIN_HOST_NAME.equalsIgnoreCase(host)
                || Constants.HOST_NAME.equalsIgnoreCase(host);
    }

    public static String joinPath(String prefix, String path) {
        String cleanPrefix = prefix == null ? "" : prefix;
        while (cleanPrefix.endsWith("/")) {
            cleanPrefix = cleanPrefix.substring(0, cleanPrefix.length() - 1);
        }
        String cleanPath = path == null || path.isEmpty() ? "/" : path;
        if (!cleanPath.startsWith("/")) {
            cleanPath = "/" + cleanPath;
        }
        return cleanPrefix + cleanPath;
    }
}
