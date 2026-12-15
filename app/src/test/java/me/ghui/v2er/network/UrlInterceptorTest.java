package me.ghui.v2er.network;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class UrlInterceptorTest {

    @Test
    public void acceptsV2exHostsOnly() {
        assertTrue(UrlInterceptor.isV2exHost("v2ex.com"));
        assertTrue(UrlInterceptor.isV2exHost("www.v2ex.com"));
        assertTrue(UrlInterceptor.isV2exHost("cdn.v2ex.com"));
        assertTrue(UrlInterceptor.isV2exHost("WWW.V2EX.COM"));
        assertFalse(UrlInterceptor.isV2exHost("eviltv2ex.com"));
        assertFalse(UrlInterceptor.isV2exHost("v2ex.com.evil.example"));
        assertFalse(UrlInterceptor.isV2exHost(null));
    }

    @Test
    public void restrictsDeepLinksToSupportedV2exPaths() {
        assertTrue(UrlInterceptor.isAllowedDeepLink("v2ex.com", "/t/1"));
        assertTrue(UrlInterceptor.isAllowedDeepLink("WWW.V2EX.COM", "/go/android"));
        assertTrue(UrlInterceptor.isAllowedDeepLink("www.v2ex.com", "/member/ghui"));
        assertFalse(UrlInterceptor.isAllowedDeepLink("cdn.v2ex.com", "/t/1"));
        assertFalse(UrlInterceptor.isAllowedDeepLink("v2ex.com", "/settings"));
        assertFalse(UrlInterceptor.isAllowedDeepLink("v2ex.com", null));
    }

    @Test
    public void recognizesDeepLinksOnlyInsideCurrentMirrorPath() {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        assertTrue(UrlInterceptor.isAllowedDeepLink(
                "mirror.example.com", "/proxy/t/1", config));
        assertFalse(UrlInterceptor.isAllowedDeepLink(
                "mirror.example.com", "/t/1", config));
        assertFalse(UrlInterceptor.isAllowedDeepLink(
                "mirror.example.com.evil.test", "/proxy/t/1", config));
    }

    @Test
    public void recognizesWebSchemesCaseInsensitively() {
        assertTrue(UrlInterceptor.hasWebScheme("https://v2ex.com/t/1"));
        assertTrue(UrlInterceptor.hasWebScheme("HTTPS://v2ex.com/t/1"));
        assertTrue(UrlInterceptor.hasWebScheme("HTTP://v2ex.com/t/1"));
        assertFalse(UrlInterceptor.hasWebScheme("/t/1"));
        assertFalse(UrlInterceptor.hasWebScheme(null));
    }

    @Test
    public void foreignHostsNeverBecomeInternalRoutes() {
        assertTrue(UrlInterceptor.isTrustedInternalUrl(
                "https://www.v2ex.com/t/1", "https"));
        assertFalse(UrlInterceptor.isTrustedInternalUrl(
                "https://evil.example.com/t/1", "https"));
        assertFalse(UrlInterceptor.isTrustedInternalUrl(
                "https://v2ex.com.evil.example/t/1", "https"));
        assertFalse(UrlInterceptor.isTrustedInternalUrl(
                "http://www.v2ex.com/t/1", "http"));
        assertFalse(UrlInterceptor.isTrustedInternalUrl(
                "https://www.v2ex.com:8443/t/1", "https"));
    }
}
