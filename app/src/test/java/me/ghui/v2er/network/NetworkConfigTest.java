package me.ghui.v2er.network;

import org.junit.Test;

import okhttp3.HttpUrl;
import okhttp3.Request;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NetworkConfigTest {

    @Test
    public void validatesProxyAndHttpsEndpoints() {
        assertNotNull(NetworkConfig.validate(true, NetworkConfig.ProxyType.HTTP,
                "", 8080, "", ""));
        assertNotNull(NetworkConfig.validate(true, NetworkConfig.ProxyType.SOCKS5,
                "127.0.0.1", 0, "", ""));
        assertNotNull(NetworkConfig.validate(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "http://mirror.example.com", ""));
        assertNotNull(NetworkConfig.validate(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "", "http://dns.example.com/dns-query"));
        assertNotNull(NetworkConfig.validate(true, NetworkConfig.ProxyType.HTTP,
                "socks5://127.0.0.1:1080", 1080, "", ""));
        assertNotNull(NetworkConfig.validate(true, NetworkConfig.ProxyType.HTTP,
                "127.0.0.1:1080", 1080, "", ""));
        assertNotNull(NetworkConfig.validate(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/a;b", ""));
        assertNull(NetworkConfig.validate(true, NetworkConfig.ProxyType.SOCKS5,
                "127.0.0.1", 1080, "https://mirror.example.com/v2ex",
                "https://dns.example.com/dns-query"));
    }

    @Test
    public void routesOnlyBusinessHostsThroughMirror() {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        HttpUrl routed = SiteEndpoint.route(
                HttpUrl.parse("https://www.v2ex.com/t/123?p=2"), config);
        assertEquals("https://mirror.example.com/proxy/t/123?p=2", routed.toString());
        assertEquals("/t/123", SiteEndpoint.logicalPath(routed, config));
        assertEquals("https://cdn.v2ex.com/avatar/a.png",
                SiteEndpoint.route(HttpUrl.parse("https://cdn.v2ex.com/avatar/a.png"), config)
                        .toString());
        HttpUrl spoof = HttpUrl.parse("https://www.v2ex.com.evil.example/t/1");
        assertEquals(spoof, SiteEndpoint.route(spoof, config));
        assertTrue(SiteEndpoint.logicalPath(
                HttpUrl.parse("https://mirror.example.com/proxy/favorite/topic/1"), config)
                .startsWith("/favorite/"));

        NetworkConfig rootMirror = new NetworkConfig(false,
                NetworkConfig.ProxyType.HTTP, "", 0,
                "https://mirror.example.com", "");
        HttpUrl rootRouted = SiteEndpoint.route(
                HttpUrl.parse("https://www.v2ex.com/t/123"), rootMirror);
        assertEquals("https://mirror.example.com/t/123", rootRouted.toString());
        assertEquals("/t/123", SiteEndpoint.logicalPath(rootRouted, rootMirror));
    }

    @Test
    public void rewritesRefererAndOriginWithRequest() {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        Request request = new Request.Builder()
                .url("https://www.v2ex.com/2fa")
                .header("Referer", "https://www.v2ex.com/t/123")
                .header("Origin", "https://www.v2ex.com")
                .build();
        Request routed = SiteEndpoint.route(request, config);
        assertEquals("https://mirror.example.com/proxy/2fa", routed.url().toString());
        assertEquals("https://mirror.example.com/proxy/t/123",
                routed.header("Referer"));
        assertEquals("https://mirror.example.com", routed.header("Origin"));
    }

    @Test
    public void allowsOnlyExactHttpsMirrorHost() {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        assertTrue(SiteEndpoint.isAllowedInternalUrl(
                HttpUrl.parse("https://mirror.example.com/proxy/t/1"), config));
        assertFalse(SiteEndpoint.isAllowedInternalUrl(
                HttpUrl.parse("https://mirror.example.com.evil.test/t/1"), config));
        assertFalse(SiteEndpoint.isAllowedInternalUrl(
                HttpUrl.parse("http://mirror.example.com/t/1"), config));
        assertFalse(SiteEndpoint.isAllowedInternalUrl(
                HttpUrl.parse("https://example.com/t/1"), config));
    }

    @Test
    public void trustsCookiesOnlyForExactHttpsOriginsAndMirrorPath() {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com:8443/proxy", "");

        assertTrue(SiteEndpoint.isTrustedCookieUrl(
                HttpUrl.parse("https://www.v2ex.com/t/1"), config));
        assertFalse(SiteEndpoint.isTrustedCookieUrl(
                HttpUrl.parse("http://www.v2ex.com/t/1"), config));
        assertFalse(SiteEndpoint.isTrustedCookieUrl(
                HttpUrl.parse("https://www.v2ex.com.evil.example/t/1"), config));
        assertTrue(SiteEndpoint.isTrustedCookieUrl(
                HttpUrl.parse("https://mirror.example.com:8443/proxy/t/1"), config));
        assertFalse(SiteEndpoint.isTrustedCookieUrl(
                HttpUrl.parse("https://mirror.example.com:8443/other/t/1"), config));
        assertFalse(SiteEndpoint.isTrustedCookieUrl(
                HttpUrl.parse("https://mirror.example.com:9443/proxy/t/1"), config));
    }
}
