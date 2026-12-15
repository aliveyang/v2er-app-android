package me.ghui.v2er.network;

import okhttp3.HttpUrl;

public final class NetworkConfig {
    public enum ProxyType {
        HTTP,
        SOCKS5
    }

    public final boolean proxyEnabled;
    public final ProxyType proxyType;
    public final String proxyHost;
    public final int proxyPort;
    public final String mirrorOrigin;
    public final String dohUrl;

    public NetworkConfig(boolean proxyEnabled, ProxyType proxyType, String proxyHost,
                         int proxyPort, String mirrorOrigin, String dohUrl) {
        this.proxyEnabled = proxyEnabled;
        this.proxyType = proxyType == null ? ProxyType.HTTP : proxyType;
        this.proxyHost = cleanProxyHost(proxyHost);
        this.proxyPort = proxyPort;
        this.mirrorOrigin = clean(mirrorOrigin);
        this.dohUrl = clean(dohUrl);
    }

    public static NetworkConfig defaults() {
        return new NetworkConfig(false, ProxyType.HTTP, "", 0, "", "");
    }

    public boolean hasMirror() {
        return !mirrorOrigin.isEmpty();
    }

    public boolean hasDoh() {
        return !dohUrl.isEmpty();
    }

    public HttpUrl mirrorUrl() {
        return hasMirror() ? HttpUrl.parse(mirrorOrigin) : null;
    }

    public static String validate(boolean proxyEnabled, ProxyType type, String proxyHost,
                                  int proxyPort, String mirrorOrigin, String dohUrl) {
        if (proxyEnabled) {
            if (type == null) {
                return "请选择代理类型";
            }
            String host = cleanProxyHost(proxyHost);
            if (host.isEmpty() || host.matches(".*\\s.*")
                    || host.contains("/") || host.contains("\\")
                    || host.contains("@") || host.contains("?") || host.contains("#")
                    || host.contains(":") && !isIpv6Literal(host)) {
                return "请输入有效的代理主机（不含协议）";
            }
            if (proxyPort < 1 || proxyPort > 65535) {
                return "代理端口必须在 1 到 65535 之间";
            }
        }
        if (proxyPort != 0 && (proxyPort < 1 || proxyPort > 65535)) {
            return "代理端口必须在 1 到 65535 之间";
        }
        String mirror = clean(mirrorOrigin);
        if (!mirror.isEmpty()) {
            HttpUrl url = HttpUrl.parse(mirror);
            if (url == null || !url.isHttps() || !url.username().isEmpty()
                    || !url.password().isEmpty() || url.query() != null || url.fragment() != null
                    || url.encodedPath().contains(";")) {
                return "镜像地址必须是 HTTPS Origin，不能包含账号、查询参数或片段";
            }
        }
        String doh = clean(dohUrl);
        if (!doh.isEmpty()) {
            HttpUrl url = HttpUrl.parse(doh);
            if (url == null || !url.isHttps() || !url.username().isEmpty()
                    || !url.password().isEmpty() || url.fragment() != null) {
                return "DoH 地址必须是 HTTPS 地址，不能包含账号或片段";
            }
        }
        return null;
    }

    public static String cleanOrigin(String value) {
        String cleaned = clean(value);
        if (cleaned.isEmpty()) {
            return "";
        }
        HttpUrl url = HttpUrl.parse(cleaned);
        if (url == null) {
            return "";
        }
        String path = url.encodedPath();
        while (path.endsWith("/") && path.length() > 1) {
            path = path.substring(0, path.length() - 1);
        }
        if ("/".equals(path)) {
            path = "";
        }
        String port = url.port() == HttpUrl.defaultPort(url.scheme())
                ? "" : ":" + url.port();
        return url.scheme() + "://" + url.host() + port + path;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof NetworkConfig)) {
            return false;
        }
        NetworkConfig config = (NetworkConfig) other;
        return proxyEnabled == config.proxyEnabled
                && proxyType == config.proxyType
                && proxyPort == config.proxyPort
                && proxyHost.equals(config.proxyHost)
                && mirrorOrigin.equals(config.mirrorOrigin)
                && dohUrl.equals(config.dohUrl);
    }

    @Override
    public int hashCode() {
        int result = proxyEnabled ? 1 : 0;
        result = 31 * result + proxyType.hashCode();
        result = 31 * result + proxyHost.hashCode();
        result = 31 * result + proxyPort;
        result = 31 * result + mirrorOrigin.hashCode();
        result = 31 * result + dohUrl.hashCode();
        return result;
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static String cleanProxyHost(String value) {
        String host = clean(value);
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static boolean isIpv6Literal(String host) {
        int firstColon = host.indexOf(':');
        return firstColon >= 0 && firstColon != host.lastIndexOf(':')
                && host.matches("(?i)^[0-9a-f:.]+$");
    }
}
