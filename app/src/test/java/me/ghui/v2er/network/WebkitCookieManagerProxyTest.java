package me.ghui.v2er.network;

import org.junit.After;
import org.junit.Test;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import okhttp3.Cookie;
import okhttp3.HttpUrl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class WebkitCookieManagerProxyTest {

    @After
    public void clearPathRegistry() {
        WebkitCookieManagerProxy.clearIssuedPaths();
    }

    @Test
    public void bridgesOnlyKnownLoginCookies() {
        assertTrue(WebkitCookieManagerProxy.isLoginCookie("A2"));
        assertTrue(WebkitCookieManagerProxy.isLoginCookie("PB3_SESSION"));
        assertFalse(WebkitCookieManagerProxy.isLoginCookie("preference"));
        assertFalse(WebkitCookieManagerProxy.isLoginCookie(""));
    }

    @Test
    public void bridgesOfficialLoginCookiesAndKeepsTrustedDomainCookies() {
        HttpUrl login = HttpUrl.parse("https://edge.v2ex.com/signin");
        HttpUrl main = HttpUrl.parse("https://www.v2ex.com/");
        Cookie hostOnly = new Cookie.Builder()
                .name("A2").value("token").hostOnlyDomain("edge.v2ex.com")
                .path("/").secure().httpOnly().build();
        Cookie officialDomain = new Cookie.Builder()
                .name("A2").value("token").domain("v2ex.com")
                .path("/").secure().httpOnly().build();
        Cookie untrustedDomain = new Cookie.Builder()
                .name("A2").value("token").domain("evil.example.com")
                .path("/").secure().httpOnly().build();

        assertTrue(WebkitCookieManagerProxy.shouldBridgeLoginCookie(
                hostOnly, login, false));
        assertFalse(WebkitCookieManagerProxy.shouldBridgeLoginCookie(
                officialDomain, login, false));
        assertTrue(WebkitCookieManagerProxy.shouldBridgeLoginCookie(
                hostOnly, main, true));
        assertTrue(WebkitCookieManagerProxy.canKeepOfficialDomain(
                officialDomain, login));
        assertFalse(WebkitCookieManagerProxy.canKeepOfficialDomain(
                untrustedDomain, main));
    }

    @Test
    public void scopesMirrorCookiesToConfiguredPathAndPort() {
        HttpUrl mirror = HttpUrl.parse("https://mirror.example.com/proxy");
        assertEquals("/proxy",
                WebkitCookieManagerProxy.scopedMirrorPath(mirror, "/"));
        assertEquals("/proxy/login",
                WebkitCookieManagerProxy.scopedMirrorPath(mirror, "/proxy/login"));
        assertEquals("/proxy",
                WebkitCookieManagerProxy.scopedMirrorPath(mirror, "/proxy-other"));
        assertTrue(WebkitCookieManagerProxy.canShareMirrorCookies(mirror));
        assertFalse(WebkitCookieManagerProxy.canShareMirrorCookies(
                HttpUrl.parse("https://mirror.example.com:8443/proxy")));
        assertFalse(WebkitCookieManagerProxy.canShareMirrorCookies(
                HttpUrl.parse("http://mirror.example.com/proxy")));
    }

    @Test
    public void clearsApexAndSubdomainOfficialLoginCookies() {
        Set<String> hosts = new HashSet<>();
        for (HttpUrl origin : WebkitCookieManagerProxy.officialLoginOrigins()) {
            hosts.add(origin.host());
        }
        assertTrue(hosts.contains("v2ex.com"));
        assertTrue(hosts.contains("www.v2ex.com"));
        assertTrue(hosts.contains("edge.v2ex.com"));
    }

    @Test
    public void preservesSessionCookieWithoutAddingExpiry() {
        HttpUrl source = HttpUrl.parse("https://edge.v2ex.com/");
        Cookie parsed = Cookie.parse(source, "A2=token");
        Cookie mirror = WebkitCookieManagerProxy.withCookieExpiry(
                new Cookie.Builder()
                        .name(parsed.name())
                        .value(parsed.value())
                        .hostOnlyDomain("mirror.example.com")
                        .path("/")
                        .secure()
                        .httpOnly(),
                parsed).build();
        assertFalse(mirror.toString().toLowerCase(java.util.Locale.ROOT)
                .contains("expires="));
    }

    @Test
    public void keepsLongestPathWhenMergingMirrorCookies() {
        Cookie longest = new Cookie.Builder()
                .name("A2").value("long")
                .hostOnlyDomain("mirror.example.com")
                .path("/proxy/t").secure().build();
        Cookie root = new Cookie.Builder()
                .name("A2").value("root")
                .hostOnlyDomain("mirror.example.com")
                .path("/").secure().build();
        Map<String, Cookie> cookies = new LinkedHashMap<>();
        WebkitCookieManagerProxy.putCookieIfAbsent(cookies, longest);
        WebkitCookieManagerProxy.putCookieIfAbsent(cookies, root);

        assertEquals("/proxy/t", cookies.get("A2").path());
        assertEquals("long", cookies.get("A2").value());
    }

    @Test
    public void clearsRememberedDeepCookiePaths() {
        HttpUrl mirror = HttpUrl.parse("https://mirror.example.com/v2ex");
        WebkitCookieManagerProxy.rememberIssuedPath(mirror, "A2", "/v2ex/t");
        WebkitCookieManagerProxy.rememberIssuedPath(mirror, "A2", "/");

        List<String> paths = WebkitCookieManagerProxy.takeClearPaths(
                mirror, "A2", "/v2ex");

        assertTrue(paths.contains("/v2ex/t"));
        assertTrue(paths.contains("/"));
        assertTrue(paths.contains("/v2ex"));
        assertFalse(WebkitCookieManagerProxy.takeClearPaths(
                mirror, "A2", "/v2ex").contains("/v2ex/t"));
    }
}
