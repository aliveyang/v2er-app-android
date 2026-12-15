package me.ghui.v2er.network;

import org.junit.After;
import org.junit.Test;

import java.util.Collections;
import java.util.Arrays;

import okhttp3.Cookie;
import okhttp3.HttpUrl;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MirrorCookieStoreTest {

    @After
    public void clearStore() {
        MirrorCookieStore.clearAll();
    }

    @Test
    public void isolatesCookiesByPortAndPath() {
        HttpUrl origin = HttpUrl.parse("https://mirror.example.com:8443/v2ex");
        Cookie cookie = new Cookie.Builder()
                .name("A2").value("token")
                .hostOnlyDomain("mirror.example.com")
                .path("/v2ex").secure().httpOnly().build();
        MirrorCookieStore.put(origin, Collections.singletonList(cookie));

        assertEquals(1, MirrorCookieStore.get(
                HttpUrl.parse("https://mirror.example.com:8443/v2ex/t/1")).size());
        assertTrue(MirrorCookieStore.get(
                HttpUrl.parse("https://mirror.example.com:9443/v2ex/t/1")).isEmpty());
        assertTrue(MirrorCookieStore.get(
                HttpUrl.parse("https://mirror.example.com:8443/other/t/1")).isEmpty());
    }

    @Test
    public void clearRemovesAllScopedCookiesForOrigin() {
        HttpUrl origin = HttpUrl.parse("https://mirror.example.com:8443/v2ex");
        Cookie cookie = new Cookie.Builder()
                .name("A2").value("token")
                .hostOnlyDomain("mirror.example.com")
                .path("/").secure().build();
        MirrorCookieStore.put(origin, Collections.singletonList(cookie));
        MirrorCookieStore.clear(origin);

        assertTrue(MirrorCookieStore.get(
                HttpUrl.parse("https://mirror.example.com:8443/v2ex/t/1")).isEmpty());
    }

    @Test
    public void returnsLongerPathBeforeRootPath() {
        HttpUrl origin = HttpUrl.parse("https://mirror.example.com/v2ex");
        Cookie root = new Cookie.Builder()
                .name("A2").value("root")
                .hostOnlyDomain("mirror.example.com")
                .path("/").secure().build();
        Cookie scoped = new Cookie.Builder()
                .name("A2").value("scoped")
                .hostOnlyDomain("mirror.example.com")
                .path("/v2ex").secure().build();
        MirrorCookieStore.put(origin, Arrays.asList(root, scoped));

        assertEquals("/v2ex", MirrorCookieStore.get(
                HttpUrl.parse("https://mirror.example.com/v2ex/t/1"))
                .get(0).path());
    }

    @Test
    public void removeByNameClearsEveryStoredPath() {
        HttpUrl origin = HttpUrl.parse("https://mirror.example.com/v2ex");
        Cookie root = new Cookie.Builder()
                .name("A2").value("root")
                .hostOnlyDomain("mirror.example.com")
                .path("/").secure().build();
        Cookie deep = new Cookie.Builder()
                .name("A2").value("deep")
                .hostOnlyDomain("mirror.example.com")
                .path("/v2ex/t").secure().build();
        Cookie other = new Cookie.Builder()
                .name("preference").value("value")
                .hostOnlyDomain("mirror.example.com")
                .path("/v2ex").secure().build();
        MirrorCookieStore.put(origin, Arrays.asList(root, deep, other));

        MirrorCookieStore.removeByName(origin, "A2");

        assertTrue(MirrorCookieStore.get(
                HttpUrl.parse("https://mirror.example.com/v2ex/t/1"))
                .stream().noneMatch(cookie -> "A2".equals(cookie.name())));
        assertEquals(1, MirrorCookieStore.get(
                HttpUrl.parse("https://mirror.example.com/v2ex/t/1")).size());
    }
}
