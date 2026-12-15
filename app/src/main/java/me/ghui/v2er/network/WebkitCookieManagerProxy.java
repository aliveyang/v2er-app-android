package me.ghui.v2er.network;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.CookieStore;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import me.ghui.v2er.util.L;
import okhttp3.Cookie;
import okhttp3.CookieJar;
import okhttp3.HttpUrl;

/**
 * Created by ghui on 10/07/2017.
 */

public class WebkitCookieManagerProxy extends CookieManager implements CookieJar {
    private static final String TAG = WebkitCookieManagerProxy.class.getSimpleName();
    private volatile android.webkit.CookieManager webkitCookieManager;
    private static final AtomicLong COOKIE_GENERATION = new AtomicLong();
    private static final Object PATH_LOCK = new Object();
    private static final Map<String, Map<String, Set<String>>> ISSUED_PATHS =
            new HashMap<>();
    private int mCookieResetVersion;
    private volatile boolean mCookieResetPending;
    private int mConfigTransitionVersion;
    private volatile boolean mConfigTransitionPending;

    public WebkitCookieManagerProxy() {
        this(null, null);
    }

    WebkitCookieManagerProxy(CookieStore store, CookiePolicy cookiePolicy) {
        super(null, cookiePolicy);
        // CookieManager.getInstance() initializes the Chromium provider. Keep it lazy:
        // the first real cookie operation happens on OkHttp's IO thread instead of
        // Application.onCreate().
    }

    private android.webkit.CookieManager cookieManager() {
        android.webkit.CookieManager manager = webkitCookieManager;
        if (manager == null) {
            synchronized (this) {
                manager = webkitCookieManager;
                if (manager == null) {
                    manager = android.webkit.CookieManager.getInstance();
                    webkitCookieManager = manager;
                }
            }
        }
        return manager;
    }

    @Override
    public synchronized void put(URI uri, Map<String, List<String>> responseHeaders)
            throws IOException {
        // make sure our args are valid
        if ((uri == null) || (responseHeaders == null))
            return;
        if (mCookieResetPending) {
            return;
        }

        // save our url once
        HttpUrl url = HttpUrl.parse(uri.toString());
        if (!SiteEndpoint.isTrustedCookieUrl(url)) {
            return;
        }

        // go over the headers
        for (String headerKey : responseHeaders.keySet()) {
            // ignore headers which aren't cookie related
            if ((headerKey == null)
                    || !(headerKey.equalsIgnoreCase("Set-Cookie2") || headerKey
                    .equalsIgnoreCase("Set-Cookie")))
                continue;

            // process each of the headers
            for (String headerValue : responseHeaders.get(headerKey)) {
                cookieManager().setCookie(url.toString(), headerValue);
            }
        }
    }

    @Override
    public synchronized Map<String, List<String>> get(URI uri,
                                         Map<String, List<String>> requestHeaders) throws IOException {
        // make sure our args are valid
        if ((uri == null) || (requestHeaders == null))
            throw new IllegalArgumentException("Argument is null");
        if (mCookieResetPending) {
            return new HashMap<>();
        }

        // save our url once
        HttpUrl url = HttpUrl.parse(uri.toString());
        if (!SiteEndpoint.isTrustedCookieUrl(url)) {
            return new HashMap<>();
        }
        if (mConfigTransitionPending
                && SiteEndpoint.isMirrorUrl(url, NetworkCallContext.currentConfig())) {
            return new HashMap<>();
        }

        // prepare our response
        Map<String, List<String>> res = new java.util.HashMap<String, List<String>>();

        // get the cookie
        String cookie = cookieManager().getCookie(url.toString());

        // return it
        if (cookie != null) {
            res.put("Cookie", Arrays.asList(cookie));
        }

        return res;
    }

    @Override
    public CookieStore getCookieStore() {
        // we don't want anyone to work with this cookie store directly
        throw new UnsupportedOperationException();
    }

    @Override
    public synchronized void saveFromResponse(HttpUrl url, List<Cookie> cookies) {
        if (mCookieResetPending
                || NetworkCallContext.currentCookieGeneration() != cookieGeneration()) {
            return;
        }
        NetworkConfig config = NetworkCallContext.currentConfig();
        if (!SiteEndpoint.isTrustedCookieUrl(url, config)) {
            return;
        }
        if (config == null || !config.equals(NetworkConfigStore.get())) {
            return;
        }
        if (mConfigTransitionPending && SiteEndpoint.isMirrorUrl(url, config)) {
            return;
        }
        try {
            saveTrustedCookies(url, cookies, config);
        } catch (IOException e) {
            L.e(e.toString());
        }
    }

    private void saveTrustedCookies(HttpUrl url, List<Cookie> cookies,
                                    NetworkConfig config) throws IOException {
        if (cookies == null || cookies.isEmpty()) {
            return;
        }
        boolean mirror = SiteEndpoint.isMirrorUrl(url, config);
        HttpUrl mirrorUrl = config.mirrorUrl();
        boolean shareMirror = mirror && canShareMirrorCookies(mirrorUrl);
        List<Cookie> privateMirrorCookies = mirror ? new ArrayList<>() : null;
        boolean changed = false;
        for (Cookie cookie : cookies) {
            String path = mirror
                    ? scopedMirrorPath(mirrorUrl, cookie.path())
                    : cookie.path();
            if (path == null) {
                continue;
            }
            Cookie.Builder scopedBuilder = new Cookie.Builder()
                    .name(cookie.name())
                    .value(cookie.value())
                    .path(path)
                    .secure();
            withCookieExpiry(scopedBuilder, cookie);
            if (!mirror && canKeepOfficialDomain(cookie, url)) {
                scopedBuilder.domain(Constants.HOST_NAME);
            } else {
                scopedBuilder.hostOnlyDomain(url.host());
            }
            if (cookie.httpOnly()) {
                scopedBuilder.httpOnly();
            }
            Cookie scoped = scopedBuilder.build();
            if (isLoginCookie(cookie.name())) {
                if (mirror) {
                    MirrorCookieStore.removeByName(mirrorUrl, cookie.name());
                }
                if (shareMirror) {
                    clearCookieVariants(url, cookie.name(), path, "/", "/signin");
                } else if (!mirror) {
                    clearOfficialLoginVariants(cookie.name());
                }
            }
            if (mirror) {
                privateMirrorCookies.add(scoped);
            }
            if (!mirror || shareMirror) {
                String target = url.newBuilder().encodedPath(
                        path.endsWith("/") ? path : path + "/").build().toString();
                cookieManager().setCookie(target, scoped.toString());
                if (cookie.expiresAt() > System.currentTimeMillis()) {
                    rememberIssuedPath(url, cookie.name(), path);
                }
                changed = true;
            }
            if (shouldBridgeLoginCookie(cookie, url, mirror)) {
                mirrorLoginCookieToOfficial(cookie);
                changed = true;
            }
        }
        if (mirror) {
            MirrorCookieStore.put(mirrorUrl, privateMirrorCookies);
        }
        if (changed) {
            cookieManager().flush();
        }
    }

    private void mirrorLoginCookieToOfficial(Cookie cookie) {
        clearOfficialLoginVariants(cookie.name());
        Cookie.Builder mainBuilder = new Cookie.Builder()
                .name(cookie.name())
                .value(cookie.value())
                .hostOnlyDomain(Constants.MAIN_HOST_NAME)
                .path("/")
                .secure()
                .httpOnly();
        withCookieExpiry(mainBuilder, cookie);
        Cookie mainCookie = mainBuilder.build();
        Cookie.Builder loginBuilder = new Cookie.Builder()
                .name(cookie.name())
                .value(cookie.value())
                .hostOnlyDomain(Constants.LOGIN_HOST_NAME)
                .path("/")
                .secure()
                .httpOnly();
        withCookieExpiry(loginBuilder, cookie);
        Cookie loginCookie = loginBuilder.build();
        cookieManager().setCookie(Constants.BASE_URL + "/", mainCookie.toString());
        cookieManager().setCookie(Constants.LOGIN_BASE_URL + "/", loginCookie.toString());
        rememberIssuedPath(HttpUrl.parse(Constants.BASE_URL + "/"),
                cookie.name(), "/");
        rememberIssuedPath(HttpUrl.parse(Constants.LOGIN_BASE_URL + "/"),
                cookie.name(), "/");
    }

    private void clearOfficialLoginVariants(String name) {
        for (HttpUrl origin : officialLoginOrigins()) {
            clearCookieVariants(origin, name, "/", "/signin");
        }
    }

    static List<HttpUrl> officialLoginOrigins() {
        List<HttpUrl> origins = new ArrayList<>();
        HttpUrl main = HttpUrl.parse(Constants.BASE_URL);
        if (main != null) {
            origins.add(main);
            origins.add(main.newBuilder().host(Constants.HOST_NAME).build());
        }
        HttpUrl login = HttpUrl.parse(Constants.LOGIN_BASE_URL);
        if (login != null) {
            origins.add(login);
        }
        return origins;
    }

    private void clearCookieVariants(HttpUrl url, String name, String... paths) {
        for (String candidate : takeClearPaths(url, name, paths)) {
            if (candidate == null || candidate.isEmpty()) {
                continue;
            }
            String path = candidate.endsWith("/") ? candidate : candidate + "/";
            HttpUrl target = url.newBuilder().encodedPath(path).build();
            String attributes = name + "=; Max-Age=0; Path="
                    + candidate + "; Secure";
            cookieManager().setCookie(target.toString(), attributes);
            cookieManager().setCookie(target.toString(),
                    attributes + "; Domain=" + url.host());
            cookieManager().setCookie(target.toString(),
                    attributes + "; Domain=." + url.host());
        }
    }

    static String scopedMirrorPath(HttpUrl mirror, String cookiePath) {
        String basePath = mirror.encodedPath();
        if (basePath.isEmpty()) {
            basePath = "/";
        }
        String requested = cookiePath == null || cookiePath.isEmpty() ? "/" : cookiePath;
        if ("/".equals(basePath)) {
            return requested;
        }
        if (SiteEndpoint.isPathWithin(requested, basePath)) {
            return requested;
        }
        return basePath;
    }

    static boolean canShareMirrorCookies(HttpUrl mirror) {
        return mirror != null && mirror.isHttps()
                && mirror.port() == HttpUrl.defaultPort("https");
    }

    static boolean canKeepOfficialDomain(Cookie cookie, HttpUrl url) {
        return !cookie.hostOnly()
                && SiteEndpoint.isOfficialHost(url.host())
                && Constants.HOST_NAME.equalsIgnoreCase(cookie.domain());
    }

    static boolean shouldBridgeLoginCookie(Cookie cookie, HttpUrl url, boolean mirror) {
        return isLoginCookie(cookie.name())
                && (mirror || (Constants.LOGIN_HOST_NAME.equalsIgnoreCase(url.host())
                && cookie.hostOnly()));
    }

    static Cookie.Builder withCookieExpiry(Cookie.Builder builder, Cookie cookie) {
        if (cookie.persistent()) {
            builder.expiresAt(cookie.expiresAt());
        }
        return builder;
    }

    @Override
    public synchronized List<Cookie> loadForRequest(HttpUrl url) {
        ArrayList<Cookie> cookieArrayList = new ArrayList<>();
        if (mCookieResetPending
                || NetworkCallContext.currentCookieGeneration() != cookieGeneration()) {
            return cookieArrayList;
        }
        NetworkConfig config = NetworkCallContext.currentConfig();
        if (!SiteEndpoint.isTrustedCookieUrl(url, config)) {
            return cookieArrayList;
        }
        boolean mirror = SiteEndpoint.isMirrorUrl(url, config);
        if (mirror && mConfigTransitionPending) {
            return cookieArrayList;
        }
        if (mirror) {
            Map<String, Cookie> cookiesByName = new LinkedHashMap<>();
            for (Cookie cookie : MirrorCookieStore.get(url)) {
                putCookieIfAbsent(cookiesByName, cookie);
            }
            if (canShareMirrorCookies(config.mirrorUrl())) {
                appendCookies(url, url, cookiesByName, false, false);
            }
            appendCookies(url, HttpUrl.parse(Constants.LOGIN_BASE_URL + "/"),
                    cookiesByName, true, true);
            appendCookies(url, HttpUrl.parse(Constants.BASE_URL + "/"),
                    cookiesByName, true, true);
            cookieArrayList.addAll(cookiesByName.values());
        } else {
            appendCookies(url, url, cookieArrayList, false);
        }
        return cookieArrayList;
    }

    private void appendCookies(HttpUrl requestUrl, HttpUrl cookieUrl,
                               Map<String, Cookie> destination, boolean loginOnly,
                               boolean overwrite) {
        String header = cookieManager().getCookie(cookieUrl.toString());
        if (header == null || header.isEmpty()) {
            return;
        }
        for (String raw : header.split(";")) {
            Cookie parsed = Cookie.parse(requestUrl, raw.trim());
            if (parsed == null) {
                continue;
            }
            if (loginOnly && !isLoginCookie(parsed.name())) {
                continue;
            }
            if (overwrite) {
                destination.put(parsed.name(), parsed);
            } else {
                putCookieIfAbsent(destination, parsed);
            }
        }
    }

    static void putCookieIfAbsent(Map<String, Cookie> destination, Cookie cookie) {
        if (destination == null || cookie == null) {
            return;
        }
        if (!destination.containsKey(cookie.name())) {
            destination.put(cookie.name(), cookie);
        }
    }

    private void appendCookies(HttpUrl requestUrl, HttpUrl cookieUrl,
                               ArrayList<Cookie> destination, boolean loginOnly) {
        String header = cookieManager().getCookie(cookieUrl.toString());
        if (header == null || header.isEmpty()) {
            return;
        }
        for (String raw : header.split(";")) {
            Cookie parsed = Cookie.parse(requestUrl, raw.trim());
            if (parsed == null) {
                continue;
            }
            if (loginOnly && !isLoginCookie(parsed.name())) {
                continue;
            }
            addIfAbsent(destination, parsed);
        }
    }

    private static void addIfAbsent(List<Cookie> destination, Cookie cookie) {
        for (Cookie existing : destination) {
            if (existing.name().equals(cookie.name())) {
                return;
            }
        }
        destination.add(cookie);
    }

    public synchronized void clearCookie() {
        bumpCookieGeneration();
        MirrorCookieStore.clearAll();
        clearIssuedPaths();
        final int resetVersion = ++mCookieResetVersion;
        mCookieResetPending = true;
        cookieManager().removeAllCookies(success -> {
            synchronized (WebkitCookieManagerProxy.this) {
                if (resetVersion == mCookieResetVersion) {
                    mCookieResetPending = false;
                    cookieManager().flush();
                }
            }
        });
    }

    public synchronized void invalidateInFlightCookies() {
        bumpCookieGeneration();
    }

    public synchronized int beginNetworkConfigChange(boolean mirrorChanged) {
        bumpCookieGeneration();
        if (!mirrorChanged) {
            return -1;
        }
        MirrorCookieStore.clearAll();
        mConfigTransitionPending = true;
        return ++mConfigTransitionVersion;
    }

    public synchronized void finishNetworkConfigChange(int version) {
        if (version >= 0 && version == mConfigTransitionVersion) {
            mConfigTransitionPending = false;
        }
    }

    public synchronized void expireCookiesForHost(String host, String basePath) {
        if (host == null || host.isEmpty()) {
            return;
        }
        String path = basePath == null || basePath.isEmpty() ? "/" : basePath;
        HttpUrl origin = HttpUrl.parse("https://" + host + path);
        if (origin != null) {
            expireCookies(origin);
        }
    }

    public synchronized void expireCookies(HttpUrl origin) {
        if (origin == null) {
            return;
        }
        MirrorCookieStore.clear(origin);
        Set<String> rememberedPaths = takeIssuedPathsForOrigin(origin);
        if (!origin.isHttps() || !canShareMirrorCookies(origin)) {
            return;
        }
        String basePath = origin.encodedPath();
        if (basePath.isEmpty()) {
            basePath = "/";
        }
        String signInPath = "/".equals(basePath) ? "/signin" : basePath + "/signin";
        LinkedHashSet<String> candidates = new LinkedHashSet<>();
        if ("/".equals(basePath)) {
            candidates.add("/");
            candidates.add("/signin");
        } else {
            candidates.add(basePath);
            candidates.add(signInPath);
        }
        candidates.addAll(rememberedPaths);
        for (String candidate : candidates) {
            HttpUrl url = origin.newBuilder()
                    .encodedPath(candidate.endsWith("/") ? candidate : candidate + "/")
                    .build();
            String header = cookieManager().getCookie(url.toString());
            if (header == null || header.isEmpty()) {
                continue;
            }
            for (String raw : header.split(";")) {
                int separator = raw.indexOf('=');
                if (separator <= 0) {
                    continue;
                }
                String name = raw.substring(0, separator).trim();
                String attributes = name + "=; Max-Age=0; Path=" + candidate + "; Secure";
                cookieManager().setCookie(url.toString(), attributes);
                cookieManager().setCookie(url.toString(),
                        attributes + "; Domain=" + origin.host());
                cookieManager().setCookie(url.toString(),
                        attributes + "; Domain=." + origin.host());
            }
        }
        cookieManager().flush();
    }

    public synchronized void syncCookiesToMirror(HttpUrl mirror) {
        if (mCookieResetPending || mirror == null || !mirror.isHttps()) {
            return;
        }
        String basePath = mirror.encodedPath();
        if (basePath.isEmpty()) {
            basePath = "/";
        }
        HttpUrl target = mirror.newBuilder()
                .encodedPath(basePath.endsWith("/") ? basePath : basePath + "/")
                .build();
        String[] sources = {Constants.LOGIN_BASE_URL + "/", Constants.BASE_URL + "/"};
        Map<String, Cookie> mirrorCookies = new LinkedHashMap<>();
        for (String source : sources) {
            HttpUrl sourceUrl = HttpUrl.parse(source);
            String header = cookieManager().getCookie(source);
            if (header == null || header.isEmpty()) {
                continue;
            }
            for (String raw : header.split(";")) {
                String pair = raw.trim();
                int separator = pair.indexOf('=');
                if (separator <= 0) {
                    continue;
                }
                if (!isLoginCookie(pair.substring(0, separator).trim())) {
                    continue;
                }
                Cookie parsed = Cookie.parse(sourceUrl, pair);
                if (parsed == null) {
                    continue;
                }
                Cookie.Builder mirrorBuilder = new Cookie.Builder()
                        .name(parsed.name())
                        .value(parsed.value())
                        .hostOnlyDomain(mirror.host())
                        .path(basePath)
                        .secure()
                        .httpOnly();
                withCookieExpiry(mirrorBuilder, parsed);
                Cookie mirrorCookie = mirrorBuilder.build();
                if (canShareMirrorCookies(mirror)) {
                    clearCookieVariants(mirror, mirrorCookie.name(), basePath,
                            "/", "/signin");
                }
                mirrorCookies.put(mirrorCookie.name(), mirrorCookie);
                if (canShareMirrorCookies(mirror)) {
                    cookieManager().setCookie(target.toString(),
                            mirrorCookie.toString());
                    rememberIssuedPath(mirror, mirrorCookie.name(), basePath);
                }
            }
        }
        MirrorCookieStore.put(mirror, new ArrayList<>(mirrorCookies.values()));
        if (canShareMirrorCookies(mirror) && !mirrorCookies.isEmpty()) {
            cookieManager().flush();
        }
    }

    static void rememberIssuedPath(HttpUrl origin, String name, String path) {
        if (origin == null || name == null) {
            return;
        }
        String normalizedPath = normalizeCookiePath(path);
        synchronized (PATH_LOCK) {
            String key = originKey(origin);
            Map<String, Set<String>> names = ISSUED_PATHS.get(key);
            if (names == null) {
                names = new HashMap<>();
                ISSUED_PATHS.put(key, names);
            }
            Set<String> paths = names.get(name);
            if (paths == null) {
                paths = new LinkedHashSet<>();
                names.put(name, paths);
            }
            paths.add(normalizedPath);
        }
    }

    static List<String> takeClearPaths(HttpUrl origin, String name,
                                       String... paths) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (paths != null) {
            for (String path : paths) {
                if (path != null && !path.isEmpty()) {
                    result.add(normalizeCookiePath(path));
                }
            }
        }
        if (origin == null || name == null) {
            return new ArrayList<>(result);
        }
        synchronized (PATH_LOCK) {
            String key = originKey(origin);
            Map<String, Set<String>> names = ISSUED_PATHS.get(key);
            if (names != null) {
                Set<String> remembered = names.remove(name);
                if (remembered != null) {
                    result.addAll(remembered);
                }
                if (names.isEmpty()) {
                    ISSUED_PATHS.remove(key);
                }
            }
        }
        return new ArrayList<>(result);
    }

    private static Set<String> takeIssuedPathsForOrigin(HttpUrl origin) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (origin == null) {
            return result;
        }
        synchronized (PATH_LOCK) {
            Map<String, Set<String>> names = ISSUED_PATHS.remove(originKey(origin));
            if (names != null) {
                for (Set<String> paths : names.values()) {
                    result.addAll(paths);
                }
            }
        }
        return result;
    }

    static void clearIssuedPaths() {
        synchronized (PATH_LOCK) {
            ISSUED_PATHS.clear();
        }
    }

    private static String normalizeCookiePath(String path) {
        if (path == null || path.isEmpty()) {
            return "/";
        }
        return path.charAt(0) == '/' ? path : "/" + path;
    }

    private static String originKey(HttpUrl url) {
        return url.scheme() + "://" + url.host().toLowerCase(Locale.ROOT)
                + ":" + url.port();
    }

    static boolean isLoginCookie(String name) {
        return "A2".equals(name) || "PB3_SESSION".equals(name);
    }

    static long cookieGeneration() {
        return COOKIE_GENERATION.get();
    }

    private static void bumpCookieGeneration() {
        COOKIE_GENERATION.incrementAndGet();
    }
}
