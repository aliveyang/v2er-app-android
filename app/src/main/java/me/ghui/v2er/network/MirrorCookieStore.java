package me.ghui.v2er.network;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import okhttp3.Cookie;
import okhttp3.HttpUrl;

final class MirrorCookieStore {
    private static final Object LOCK = new Object();
    private static final Map<String, Map<String, Cookie>> COOKIES = new HashMap<>();

    private MirrorCookieStore() {
    }

    static void put(HttpUrl origin, List<Cookie> cookies) {
        if (origin == null || cookies == null || cookies.isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            String originKey = originKey(origin);
            Map<String, Cookie> entries = COOKIES.get(originKey);
            if (entries == null) {
                entries = new HashMap<>();
                COOKIES.put(originKey, entries);
            }
            long now = System.currentTimeMillis();
            for (Cookie cookie : cookies) {
                if (cookie.expiresAt() <= now) {
                    entries.remove(cookieKey(cookie));
                } else {
                    entries.put(cookieKey(cookie), cookie);
                }
            }
        }
    }

    static List<Cookie> get(HttpUrl url) {
        List<Cookie> result = new ArrayList<>();
        if (url == null) {
            return result;
        }
        synchronized (LOCK) {
            Map<String, Cookie> entries = COOKIES.get(originKey(url));
            if (entries == null) {
                return result;
            }
            long now = System.currentTimeMillis();
            Iterator<Map.Entry<String, Cookie>> iterator =
                    entries.entrySet().iterator();
            while (iterator.hasNext()) {
                Cookie cookie = iterator.next().getValue();
                if (cookie.expiresAt() <= now) {
                    iterator.remove();
                } else if (cookie.matches(url)) {
                    result.add(cookie);
                }
            }
            result.sort((first, second) ->
                    second.path().length() - first.path().length());
        }
        return result;
    }

    static void clear(HttpUrl origin) {
        if (origin == null) {
            return;
        }
        synchronized (LOCK) {
            COOKIES.remove(originKey(origin));
        }
    }

    static void removeByName(HttpUrl origin, String name) {
        if (origin == null || name == null) {
            return;
        }
        synchronized (LOCK) {
            String originKey = originKey(origin);
            Map<String, Cookie> entries = COOKIES.get(originKey);
            if (entries == null) {
                return;
            }
            Iterator<Map.Entry<String, Cookie>> iterator =
                    entries.entrySet().iterator();
            while (iterator.hasNext()) {
                if (name.equals(iterator.next().getValue().name())) {
                    iterator.remove();
                }
            }
            if (entries.isEmpty()) {
                COOKIES.remove(originKey);
            }
        }
    }

    static void clearAll() {
        synchronized (LOCK) {
            COOKIES.clear();
        }
    }

    private static String originKey(HttpUrl url) {
        return (url.scheme() + "://" + url.host().toLowerCase(Locale.ROOT)
                + ":" + url.port());
    }

    private static String cookieKey(Cookie cookie) {
        return cookie.name() + "\n" + cookie.path();
    }
}
