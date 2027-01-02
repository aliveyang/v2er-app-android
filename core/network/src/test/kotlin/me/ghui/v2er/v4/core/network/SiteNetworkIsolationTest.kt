package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class SiteNetworkIsolationTest {

    @Test
    fun siteCookieStore_isolatesCookiesPerSite_andClearSiteOnlyAffectsTargetSite() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")

        assertEquals(SiteId.V2EX, store.findSiteIdForHost("www.v2ex.com"))
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("v2ex.com"))
        assertEquals(SiteId.LINUX_DO, store.findSiteIdForHost("linux.do"))
        assertNull(store.findSiteIdForHost("example.com"))

        val v2exUrl = "https://www.v2ex.com/t/123".toHttpUrl()
        val linuxUrl = "https://linux.do/t/topic/456".toHttpUrl()
        val v2exJar = store.cookieJarFor(SiteId.V2EX)
        val linuxJar = store.cookieJarFor(SiteId.LINUX_DO)

        v2exJar.saveFromResponse(v2exUrl, listOf(cookie("A2", "v2ex-secret", "www.v2ex.com")))
        linuxJar.saveFromResponse(linuxUrl, listOf(cookie("_t", "linux-secret", "linux.do")))

        val v2exCookies = v2exJar.loadForRequest(v2exUrl)
        assertEquals(listOf("A2" to "v2ex-secret"), v2exCookies.map { it.name to it.value })
        val linuxCookies = linuxJar.loadForRequest(linuxUrl)
        assertEquals(listOf("_t" to "linux-secret"), linuxCookies.map { it.name to it.value })
        assertFalse(v2exCookies.any { it.name == "_t" })
        assertFalse(linuxCookies.any { it.name == "A2" })

        assertEquals("A2=v2ex-secret", store.getCookieHeader(SiteId.V2EX, v2exUrl.toString()))
        assertEquals("_t=linux-secret", store.getCookieHeader(SiteId.LINUX_DO, linuxUrl.toString()))

        store.clearSite(SiteId.V2EX)

        assertTrue(store.getCookieHeader(SiteId.V2EX, v2exUrl.toString()).isNullOrEmpty())
        assertTrue(v2exJar.loadForRequest(v2exUrl).isEmpty())
        assertEquals("_t=linux-secret", store.getCookieHeader(SiteId.LINUX_DO, linuxUrl.toString()))
        assertEquals(listOf("_t" to "linux-secret"), linuxJar.loadForRequest(linuxUrl).map { it.name to it.value })
    }

    @Test
    fun siteCookieStore_persistsPerSite_andClearingIsPersisted() {
        val persistence = InMemorySiteCookiePersistence()
        val v2exUrl = "https://www.v2ex.com/".toHttpUrl()
        val linuxUrl = "https://linux.do/".toHttpUrl()

        val first = SiteCookieStore(persistence = persistence)
        first.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        first.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        first.cookieJarFor(SiteId.V2EX).saveFromResponse(
            v2exUrl,
            listOf(cookie("A2", "v2ex-persisted", "www.v2ex.com")),
        )
        first.cookieJarFor(SiteId.LINUX_DO).saveFromResponse(
            linuxUrl,
            listOf(cookie("_t", "linux-persisted", "linux.do")),
        )

        val second = SiteCookieStore(persistence = persistence)
        second.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        second.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        assertEquals("A2=v2ex-persisted", second.getCookieHeader(SiteId.V2EX, v2exUrl.toString()))
        assertEquals("_t=linux-persisted", second.getCookieHeader(SiteId.LINUX_DO, linuxUrl.toString()))

        second.clearSite(SiteId.V2EX)

        val third = SiteCookieStore(persistence = persistence)
        third.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        third.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        assertNull(third.getCookieHeader(SiteId.V2EX, v2exUrl.toString()))
        assertEquals("_t=linux-persisted", third.getCookieHeader(SiteId.LINUX_DO, linuxUrl.toString()))
    }

    @Test
    fun siteCookieStore_syncFromWebView_importsCookiesWithoutCrashingWhenBridgeFails() {
        val bridge = FakeSiteWebViewBridge()
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        bridge.cookies["https://www.v2ex.com/"] = "cf_clearance=webview-token; _t=session"

        store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")

        val header = store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/t/1")
        assertNotNull(header)
        assertTrue(header!!.contains("cf_clearance=webview-token"))
        assertTrue(header.contains("_t=session"))
        // Other site must remain untouched.
        assertNull(store.getCookieHeader(SiteId.LINUX_DO, "https://linux.do/"))

        // A throwing bridge must be tolerated silently.
        val throwingStore = SiteCookieStore(
            webViewBridge = object : SiteWebViewBridge {
                override fun getCookie(url: String): String? = throw IllegalStateException("no webview")
                override fun setCookie(url: String, cookieHeader: String) = throw IllegalStateException("no webview")
                override fun flush() = throw IllegalStateException("no webview")
            },
        )
        throwingStore.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        throwingStore.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")
        throwingStore.syncToWebView(SiteId.V2EX, "https://www.v2ex.com/")
        throwingStore.clearSite(SiteId.V2EX)
        assertNull(throwingStore.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/"))
    }

    @Test
    fun siteCookieStore_syncFromWebViewFromSubPath_appliesCookieToRootRequests() {
        val bridge = FakeSiteWebViewBridge()
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        bridge.cookies["https://linux.do/t/topic/123"] = "cf_clearance=subpath-token; _t=subpath-session"

        store.syncFromWebView(SiteId.LINUX_DO, "https://linux.do/t/topic/123")

        val latestHeader = store.getCookieHeader(SiteId.LINUX_DO, "https://linux.do/latest.json")
        assertNotNull(latestHeader)
        assertTrue(latestHeader!!.contains("cf_clearance=subpath-token"))
        assertTrue(latestHeader.contains("_t=subpath-session"))

        val rootHeader = store.getCookieHeader(SiteId.LINUX_DO, "https://linux.do/")
        assertNotNull(rootHeader)
        assertTrue(rootHeader!!.contains("cf_clearance=subpath-token"))
        assertTrue(rootHeader.contains("_t=subpath-session"))
    }

    @Test
    fun challengeDetector_detectsCloudflareChallenges_andIgnoresNormalPages() {
        val detector = ChallengeDetector()

        assertTrue(detector.isCloudflareChallenge(403, emptyMap(), "<html>Just a moment...</html>"))
        assertTrue(detector.isCloudflareChallenge(503, emptyMap(), "<script>_cf_chl_opt = {}</script>"))
        assertTrue(detector.isCloudflareChallenge(403, emptyMap(), "<div class=\"cf-challenge\"></div>"))
        assertTrue(detector.isCloudflareChallenge(503, emptyMap(), "challenge-platform/scripts"))
        assertTrue(
            detector.isCloudflareChallenge(
                403,
                emptyMap(),
                "Enable JavaScript and cookies to continue",
            ),
        )
        assertTrue(detector.isCloudflareChallenge(200, mapOf("Cf-Mitigated" to "challenge"), ""))
        assertTrue(detector.isCloudflareChallenge(403, mapOf("cf-mitigated" to "challenge"), "body"))

        assertFalse(detector.isCloudflareChallenge(200, emptyMap(), "<html><body>Hello V2EX</body></html>"))
        assertFalse(detector.isCloudflareChallenge(403, emptyMap(), "<html>Forbidden: login required</html>"))
        assertFalse(detector.isCloudflareChallenge(500, emptyMap(), "Just a moment"))
        assertFalse(detector.isCloudflareChallenge(200, mapOf("cf-mitigated" to "none"), "ok"))
    }

    @Test
    fun challengeBridge_deduplicatesConcurrentSameSiteRequests_andWakesOnCompletion() = runTest {
        val bridge = ChallengeBridge()
        val results = mutableListOf<Boolean>()

        val first = launch { results += bridge.requestChallenge(SiteId.V2EX, "https://www.v2ex.com/t/1", "cf") }
        val second = launch { results += bridge.requestChallenge(SiteId.V2EX, "https://www.v2ex.com/t/2", "cf") }
        runCurrent()

        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        assertEquals(SiteId.V2EX, pending!!.siteId)
        assertEquals(0, results.size)

        bridge.completeChallenge(pending.id, true)
        advanceUntilIdle()

        assertEquals(listOf(true, true), results)
        assertNull(bridge.pendingChallenge.value)
        assertTrue(first.isCompleted)
        assertTrue(second.isCompleted)

        // A later request creates a fresh challenge and receives the failure result.
        val next = async { bridge.requestChallenge(SiteId.V2EX, "https://www.v2ex.com/t/3", "cf") }
        runCurrent()
        val nextPending = bridge.pendingChallenge.value
        assertNotNull(nextPending)
        assertTrue(nextPending!!.id != pending.id)

        // Unknown request IDs are ignored and do not wake pending work.
        bridge.completeChallenge("unknown-request-id", true)
        runCurrent()
        assertFalse(next.isCompleted)

        bridge.completeChallenge(nextPending.id, false)
        assertFalse(next.await())
        assertNull(bridge.pendingChallenge.value)
    }

    @Test
    fun siteImageInterceptor_neverInjectsCookiesOverHttpButStillSetsUserAgent() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("image-bytes"))
            val baseUrl = server.url("/").toString()
            val host = server.url("/").host

            val store = SiteCookieStore()
            store.registerSiteHost(SiteId.V2EX, baseUrl)
            store.cookieJarFor(SiteId.V2EX).saveFromResponse(
                "https://$host/".toHttpUrl(),
                listOf(cookie("cf_clearance", "img-cookie", host)),
            )

            val userAgentProvider = SiteUserAgentProvider()
            userAgentProvider.setUserAgent(SiteId.V2EX, "V2EX-Image-UA/1.0")
            val factory = SiteHttpClientFactory(store, userAgentProvider)
            val imageClient = factory.createMultiSiteImageClient(enforcePublicAddresses = false)

            imageClient.newCall(
                Request.Builder().url(server.url("/avatar.png")).build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
            }

            val recorded = server.takeRequest()
            assertNull(recorded.getHeader("Cookie"))
            assertEquals("V2EX-Image-UA/1.0", recorded.getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun siteImageInterceptor_injectsHostOnlyCookiesOnlyOverHttpsAndMapsMirrorHost() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.setSiteMirrorHost(SiteId.V2EX, "https://mirror.example.com")
        val cookieStoreUrl = "https://www.v2ex.com/".toHttpUrl()
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            cookieStoreUrl,
            listOf(
                cookie("A2", "v2ex-session", "www.v2ex.com"),
                cookie("_t", "discourse-session", "www.v2ex.com"),
            ),
        )
        val userAgentProvider = SiteUserAgentProvider()
        userAgentProvider.setUserAgent(SiteId.V2EX, "V2EX-Image-UA/1.0")
        val provider = SiteNetworkConfigProvider {
            NetworkExitConfig(mirrorOrigin = "https://mirror.example.com")
        }
        val interceptor = SiteImageInterceptor(store, userAgentProvider, provider)

        fun capture(url: String): Request {
            var captured: Request? = null
            val client = OkHttpClient.Builder()
                .addInterceptor(interceptor)
                .addInterceptor { chain ->
                    captured = chain.request()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("".toResponseBody())
                        .build()
                }
                .build()
            client.newCall(Request.Builder().url(url).build()).execute().use { }
            return captured!!
        }

        val mirrorRequest = capture("https://mirror.example.com/avatar.png")
        assertEquals("A2=v2ex-session; _t=discourse-session", mirrorRequest.header("Cookie"))
        assertEquals("V2EX-Image-UA/1.0", mirrorRequest.header("User-Agent"))

        val subdomainRequest = capture("https://api.v2ex.com/avatar.png")
        assertNull(subdomainRequest.header("Cookie"))
        assertEquals("V2EX-Image-UA/1.0", subdomainRequest.header("User-Agent"))

        val httpRequest = capture("http://mirror.example.com/avatar.png")
        assertNull(httpRequest.header("Cookie"))
    }

    @Test
    fun siteHttpClientFactory_cachesClientPerSite_andAppliesSiteUserAgent() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val store = SiteCookieStore()
            val userAgentProvider = SiteUserAgentProvider()
            userAgentProvider.setUserAgent(SiteId.V2EX, "V2EX-Client-UA/2.0")
            userAgentProvider.setUserAgent(SiteId.LINUX_DO, "LINUXDO-Client-UA/3.0")
            val factory = SiteHttpClientFactory(store, userAgentProvider)

            val baseUrl = server.url("/").toString()
            val v2exClient = factory.clientFor(SiteId.V2EX, baseUrl)
            val cached = factory.clientFor(SiteId.V2EX, baseUrl)
            val linuxClient = factory.clientFor(SiteId.LINUX_DO, baseUrl)
            assertSame(v2exClient, cached)
            assertNotSame(v2exClient, linuxClient)

            v2exClient.newCall(
                Request.Builder().url(server.url("/api")).build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
            }
            val recorded = server.takeRequest()
            assertEquals("V2EX-Client-UA/2.0", recorded.getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun multiSiteImageClient_followsRedirects_evenWhenBaseClientDisablesThem() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", server.url("/uploads/final.png").toString()),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("image-bytes"))

            val store = SiteCookieStore()
            val factory = SiteHttpClientFactory(store, SiteUserAgentProvider())
            val baseClient = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            val imageClient = factory.createMultiSiteImageClient(baseClient, enforcePublicAddresses = false)

            assertTrue(imageClient.followRedirects)
            assertFalse(imageClient.followSslRedirects)
            assertEquals(
                SiteHttpClientFactory.IMAGE_MAX_REQUESTS_PER_HOST,
                imageClient.dispatcher.maxRequestsPerHost,
            )

            imageClient.newCall(
                Request.Builder().url(server.url("/uploads/short-url/abc")).build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("image-bytes", response.body?.string())
            }

            server.takeRequest()
            assertEquals("/uploads/final.png", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun multiSiteImageClient_doesNotLeakSiteCookieAcrossCrossDomainRedirect() {
        val siteServer = MockWebServer()
        val trackerServer = MockWebServer()
        siteServer.start()
        trackerServer.start()
        try {
            val trackerAddr = InetAddress.getByName(trackerServer.url("/").host)
            val trackerUrl = trackerServer.url("/cdn/avatar.png").newBuilder()
                .host("tracker.example")
                .build()
            siteServer.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", trackerUrl.toString()),
            )
            trackerServer.enqueue(MockResponse().setResponseCode(200).setBody("image-bytes"))

            val store = SiteCookieStore()
            store.registerSiteHost(SiteId.V2EX, siteServer.url("/").toString())
            val siteHost = siteServer.url("/").host
            store.cookieJarFor(SiteId.V2EX).saveFromResponse(
                "https://$siteHost/".toHttpUrl(),
                listOf(cookie("cf_clearance", "img-cookie", siteHost)),
            )
            assertEquals(
                "cf_clearance=img-cookie",
                store.getCookieHeader(SiteId.V2EX, "https://$siteHost/"),
            )
            val userAgentProvider = SiteUserAgentProvider()
            userAgentProvider.setUserAgent(SiteId.V2EX, "V2EX-Image-UA/1.0")
            val factory = SiteHttpClientFactory(store, userAgentProvider)
            val baseClient = OkHttpClient.Builder()
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> =
                        if (hostname == "tracker.example") {
                            listOf(trackerAddr)
                        } else {
                            Dns.SYSTEM.lookup(hostname)
                        }
                })
                .build()
            val imageClient = factory.createMultiSiteImageClient(baseClient, enforcePublicAddresses = false)

            imageClient.newCall(
                Request.Builder().url(siteServer.url("/uploads/short-url/abc")).build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("image-bytes", response.body?.string())
            }

            val siteRequest = siteServer.takeRequest()
            assertEquals("/uploads/short-url/abc", siteRequest.path)
            // Plain HTTP must never receive site cookies, even for a registered site host.
            assertNull(siteRequest.getHeader("Cookie"))
            assertEquals("V2EX-Image-UA/1.0", siteRequest.getHeader("User-Agent"))

            val trackerRequest = trackerServer.takeRequest()
            assertNull(trackerRequest.getHeader("Cookie"))
            // The site's custom UA must not be injected for the unregistered redirect target either.
            assertFalse(trackerRequest.getHeader("User-Agent") == "V2EX-Image-UA/1.0")
        } finally {
            siteServer.shutdown()
            trackerServer.shutdown()
        }
    }

    @Test
    fun siteHttpClientFactory_preservesExplicitUserAgent_andDisablesSslRedirectFollow() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
            val store = SiteCookieStore()
            val userAgentProvider = SiteUserAgentProvider()
            userAgentProvider.setUserAgent(SiteId.V2EX, "V2EX-Default-UA/1.0")
            val factory = SiteHttpClientFactory(store, userAgentProvider)
            val client = factory.clientFor(SiteId.V2EX, server.url("/").toString())

            assertFalse(client.followRedirects)
            assertFalse(client.followSslRedirects)

            client.newCall(
                Request.Builder()
                    .url(server.url("/notifications"))
                    .header("User-Agent", "Desktop-UA/9.0")
                    .build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
            }

            assertEquals("Desktop-UA/9.0", server.takeRequest().getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun siteCookieStore_concurrentHydrate_blocksReadersUntilDiskMergeCompletes() {
        val persistence = BlockingSiteCookiePersistence(InMemorySiteCookiePersistence())
        persistence.save(
            SiteId.V2EX,
            listOf(cookie("A2", "persisted", "www.v2ex.com").toString()),
        )
        val store = SiteCookieStore(persistence = persistence)
        val url = "https://www.v2ex.com/".toHttpUrl()
        val executor = Executors.newFixedThreadPool(2)
        try {
            store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
            val registration = executor.submit {
                store.warmup(SiteId.V2EX)
            }
            assertTrue(persistence.loadStarted.await(5, TimeUnit.SECONDS))

            val secondLoad = executor.submit<String?> {
                store.getCookieHeader(SiteId.V2EX, url.toString())
            }
            // The second reader must wait for the in-flight disk load instead of observing empty memory.
            val timedOut = try {
                secondLoad.get(300, TimeUnit.MILLISECONDS)
                false
            } catch (_: TimeoutException) {
                true
            }
            assertTrue(timedOut)

            persistence.releaseLoad.countDown()
            registration.get(5, TimeUnit.SECONDS)

            assertEquals("A2=persisted", secondLoad.get(5, TimeUnit.SECONDS))
            assertEquals(
                listOf("A2" to "persisted"),
                store.cookieJarFor(SiteId.V2EX).loadForRequest(url).map { it.name to it.value },
            )
        } finally {
            persistence.releaseLoad.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun siteCookieStore_clearSiteDuringHydrate_discardsStaleDiskData() {
        val persistence = BlockingSiteCookiePersistence(InMemorySiteCookiePersistence())
        persistence.save(
            SiteId.V2EX,
            listOf(cookie("A2", "stale", "www.v2ex.com").toString()),
        )
        val store = SiteCookieStore(persistence = persistence)
        val url = "https://www.v2ex.com/".toHttpUrl()
        val executor = Executors.newSingleThreadExecutor()
        try {
            store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
            val hydrateFuture = executor.submit {
                store.warmup(SiteId.V2EX)
            }
            assertTrue(persistence.loadStarted.await(5, TimeUnit.SECONDS))

            store.clearSite(SiteId.V2EX)
            persistence.releaseLoad.countDown()
            hydrateFuture.get(5, TimeUnit.SECONDS)

            assertNull(store.getCookieHeader(SiteId.V2EX, url.toString()))
            assertTrue(store.cookieJarFor(SiteId.V2EX).loadForRequest(url).isEmpty())
        } finally {
            persistence.releaseLoad.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun siteCookieStore_syncFromWebView_bindsRootDomain_deduplicates_andExposesCookieValue() {
        val bridge = FakeSiteWebViewBridge()
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            "https://www.v2ex.com/".toHttpUrl(),
            listOf(cookie("cf_clearance", "stale-cf", "www.v2ex.com")),
        )

        bridge.cookies["https://www.v2ex.com/"] = "cf_clearance=fresh-cf; _t=session"
        store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")

        val wwwHeader = store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/t/1")
        val rootHeader = store.getCookieHeader(SiteId.V2EX, "https://v2ex.com/t/1")
        assertNotNull(wwwHeader)
        assertNotNull(rootHeader)
        assertTrue(wwwHeader!!.contains("cf_clearance=fresh-cf"))
        assertFalse(wwwHeader.contains("stale-cf"))
        assertEquals(1, Regex("cf_clearance=").findAll(wwwHeader).count())
        assertTrue(rootHeader!!.contains("cf_clearance=fresh-cf"))
        // Discourse 会话 Cookie 必须保持 host-only，不得改写为 rootDomain 暴露给根域/子域。
        assertFalse(rootHeader.contains("_t=session"))
        assertTrue(wwwHeader.contains("_t=session"))

        assertEquals("fresh-cf", store.cookieValue(SiteId.V2EX, "https://www.v2ex.com/", "cf_clearance"))
        assertEquals("fresh-cf", store.cfClearanceValue(SiteId.V2EX, "https://v2ex.com/"))
        assertNull(store.cookieValue(SiteId.V2EX, "https://www.v2ex.com/", "missing"))
        // WebView 会话 Cookie 绑定根域后仍应保持 session（非持久）语义。
        val synced = store.cookieJarFor(SiteId.V2EX).loadForRequest("https://www.v2ex.com/".toHttpUrl())
        assertTrue(synced.any { it.name == "cf_clearance" && !it.persistent })
        val sessionCookie = synced.single { it.name == "_t" }
        assertTrue(sessionCookie.hostOnly)
        assertEquals("www.v2ex.com", sessionCookie.domain)
        assertTrue(sessionCookie.secure)
        assertTrue(sessionCookie.httpOnly)
        assertFalse(sessionCookie.persistent)
    }

    @Test
    fun siteCookieStore_clearSiteDuringSave_doesNotResurrectDiskCookies() {
        val persistence = BlockingSaveSiteCookiePersistence(InMemorySiteCookiePersistence())
        val store = SiteCookieStore(persistence = persistence)
        val url = "https://www.v2ex.com/".toHttpUrl()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val executor = Executors.newFixedThreadPool(2)
        try {
            val saveFuture = executor.submit {
                store.cookieJarFor(SiteId.V2EX).saveFromResponse(
                    url,
                    listOf(cookie("A2", "late-token", "www.v2ex.com")),
                )
            }
            assertTrue(persistence.saveStarted.await(5, TimeUnit.SECONDS))
            val clearFuture = executor.submit { store.clearSite(SiteId.V2EX) }
            Thread.sleep(100)
            persistence.releaseSave.countDown()
            saveFuture.get(5, TimeUnit.SECONDS)
            clearFuture.get(5, TimeUnit.SECONDS)

            assertNull(store.getCookieHeader(SiteId.V2EX, url.toString()))
            assertTrue(persistence.load(SiteId.V2EX).isEmpty())
        } finally {
            persistence.releaseSave.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun siteCookieStore_hydrate_restoresSubdomainCookies() {
        val persistence = InMemorySiteCookiePersistence()
        val first = SiteCookieStore(persistence = persistence)
        first.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        first.cookieJarFor(SiteId.LINUX_DO).saveFromResponse(
            "https://api.linux.do/".toHttpUrl(),
            listOf(
                Cookie.Builder()
                    .name("_t")
                    .value("subdomain-session")
                    .domain("api.linux.do")
                    .path("/")
                    .build(),
            ),
        )
        assertTrue(persistence.load(SiteId.LINUX_DO).any { it.contains("domain=api.linux.do") })

        val second = SiteCookieStore(persistence = persistence)
        second.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        assertEquals(
            "_t=subdomain-session",
            second.getCookieHeader(SiteId.LINUX_DO, "https://api.linux.do/latest.json"),
        )
    }

    @Test
    fun challengeDetector_supports429_andRejectsJsonFalsePositives() {
        val detector = ChallengeDetector()

        assertTrue(detector.isCloudflareChallenge(429, emptyMap(), "<html>Just a moment...</html>"))
        assertTrue(
            detector.isCloudflareChallenge(
                403,
                mapOf("Content-Type" to "text/html; charset=UTF-8"),
                "<html>Just a moment...</html>",
            ),
        )
        assertTrue(
            detector.isCloudflareChallenge(
                403,
                mapOf("content-type" to "text/plain", "cf-ray" to "abc123"),
                "Just a moment",
            ),
        )

        assertFalse(
            detector.isCloudflareChallenge(
                403,
                mapOf("Content-Type" to "application/json"),
                "{\"error\":\"Just a moment\"}",
            ),
        )
        assertFalse(
            detector.isCloudflareChallenge(
                429,
                mapOf("content-type" to "application/json; charset=utf-8"),
                "{\"errors\":[\"Just a moment\"]}",
            ),
        )
        assertFalse(
            detector.isCloudflareChallenge(
                503,
                mapOf("content-type" to "text/plain"),
                "Just a moment",
            ),
        )
        assertTrue(
            detector.isCloudflareChallenge(
                429,
                mapOf("Cf-Mitigated" to "challenge", "content-type" to "application/json"),
                "{}",
            ),
        )
    }

    @Test
    fun encryptedSiteCookiePersistence_migratesPlaintext_andEncryptsOnSave() {
        val preferences = FakeSharedPreferences()
        val legacy = "A2=legacy-token; Domain=www.v2ex.com; Path=/"
        preferences.edit()
            .putStringSet("${SiteId.V2EX.value}:cookies", setOf(legacy))
            .apply()
        val persistence = EncryptedSiteCookiePersistence(preferences, FakeSiteCookieCipher())

        assertEquals(listOf(legacy), persistence.load(SiteId.V2EX))

        val fresh = "A2=new-token; Domain=www.v2ex.com; Path=/"
        persistence.save(SiteId.V2EX, listOf(fresh))

        val stored = preferences.getStringSet(
            "${SiteId.V2EX.value}:cookies",
            mutableSetOf(),
        ).orEmpty()
        assertEquals(1, stored.size)
        assertTrue(stored.single().startsWith(EncryptedSiteCookiePersistence.ENCRYPTED_PREFIX))
        assertFalse(stored.single().contains("new-token"))
        assertEquals(listOf(fresh), persistence.load(SiteId.V2EX))

        persistence.clear(SiteId.V2EX)
        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
    }

    @Test
    fun encryptedSiteCookiePersistence_skipsCorruptEntries_withoutCrashing() {
        val preferences = FakeSharedPreferences()
        val legacy = "A2=legacy; Domain=www.v2ex.com; Path=/"
        preferences.edit()
            .putStringSet(
                "${SiteId.V2EX.value}:cookies",
                setOf("enc:v1:not-valid-base64", legacy),
            )
            .apply()
        val persistence = EncryptedSiteCookiePersistence(preferences, FakeSiteCookieCipher())

        assertEquals(listOf(legacy), persistence.load(SiteId.V2EX))
    }

    @Test
    fun encryptedSiteCookiePersistence_failsClosedWhenKeystoreUnavailable() {
        val preferences = FakeSharedPreferences()
        val persistence = EncryptedSiteCookiePersistence(preferences)
        val cookie = "A2=plain-fallback; Domain=www.v2ex.com; Path=/"

        val error = runCatching { persistence.save(SiteId.V2EX, listOf(cookie)) }.exceptionOrNull()

        assertTrue(error is EncryptedStorageUnavailableException)
        assertTrue(preferences.getStringSet("${SiteId.V2EX.value}:cookies", mutableSetOf()).isNullOrEmpty())
        assertTrue(persistence.load(SiteId.V2EX).isEmpty())
    }

    @Test
    fun siteCookieJar_rejectsHttpAndCrossSiteCookieAccess() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        val jar = store.cookieJarFor(SiteId.V2EX)

        jar.saveFromResponse(
            "http://www.v2ex.com/".toHttpUrl(),
            listOf(cookie("A2", "insecure", "www.v2ex.com")),
        )
        assertTrue(jar.loadForRequest("http://www.v2ex.com/".toHttpUrl()).isEmpty())
        assertNull(store.getCookieHeader(SiteId.V2EX, "http://www.v2ex.com/"))

        jar.saveFromResponse(
            "https://linux.do/".toHttpUrl(),
            listOf(cookie("_t", "cross-site", "linux.do")),
        )
        assertTrue(jar.loadForRequest("https://linux.do/".toHttpUrl()).isEmpty())
        assertTrue(jar.loadForRequest("https://www.v2ex.com/".toHttpUrl()).isEmpty())

        jar.saveFromResponse(
            "https://www.v2ex.com/".toHttpUrl(),
            listOf(cookie("A2", "ok", "www.v2ex.com")),
        )
        assertEquals(
            listOf("A2" to "ok"),
            jar.loadForRequest("https://www.v2ex.com/".toHttpUrl()).map { it.name to it.value },
        )
        assertTrue(jar.loadForRequest("http://www.v2ex.com/".toHttpUrl()).isEmpty())
    }

    @Test
    fun siteCookieStore_syncFromWebView_usesCookieInfoAttributes_andKeepsSessionCookiesHostOnly() {
        val info = mapOf(
            "https://www.v2ex.com/" to listOf(
                "A2=v2ex-token; domain=www.v2ex.com; path=/; secure; httponly; samesite=lax",
                "_t=session; domain=www.v2ex.com; path=/; secure; httponly; expires=Fri, 01 Jan 2100 00:00:00 GMT",
                "_forum_session=forum; path=/; secure",
                "pref=normal; path=/; secure",
            ),
        )
        val bridge = object : SiteWebViewBridge {
            override fun getCookie(url: String): String? = null
            override fun setCookie(url: String, cookieHeader: String) = Unit
            override fun flush() = Unit
            override fun getCookieInfo(url: String): List<String> = info[url].orEmpty()
        }
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")

        val cookies = store.cookieJarFor(SiteId.V2EX)
            .loadForRequest("https://www.v2ex.com/".toHttpUrl())
        val a2 = cookies.single { it.name == "A2" }
        // A2 is a sensitive V2EX session cookie and must be pinned host-only.
        assertTrue(a2.hostOnly)
        assertEquals("www.v2ex.com", a2.domain)
        assertTrue(a2.secure)
        assertTrue(a2.httpOnly)

        val session = cookies.single { it.name == "_t" }
        assertTrue(session.hostOnly)
        assertEquals("www.v2ex.com", session.domain)
        assertTrue(session.secure)
        assertTrue(session.httpOnly)
        assertTrue(session.persistent)

        val forumSession = cookies.single { it.name == "_forum_session" }
        assertTrue(forumSession.hostOnly)
        assertEquals("www.v2ex.com", forumSession.domain)
        assertTrue(forumSession.secure)
        assertTrue(forumSession.httpOnly)

        val normal = cookies.single { it.name == "pref" }
        assertTrue(normal.hostOnly)
        assertEquals("www.v2ex.com", normal.domain)
        assertTrue(normal.secure)

        val rootHeader = store.getCookieHeader(SiteId.V2EX, "https://v2ex.com/")
        assertNull(rootHeader)
    }

    @Test
    fun siteCookieStore_syncFromWebView_preservesDistinctHostOnlySessionCookiesAcrossWwwAndRoot() {
        val info = mapOf(
            "https://www.v2ex.com/" to listOf(
                "A2=v2ex-token; domain=.v2ex.com; path=/; secure; httponly",
            ),
            "https://v2ex.com/" to listOf(
                "A2=v2ex-token; domain=.v2ex.com; path=/; secure; httponly",
            ),
        )
        val bridge = object : SiteWebViewBridge {
            override fun getCookie(url: String): String? = null
            override fun setCookie(url: String, cookieHeader: String) = Unit
            override fun flush() = Unit
            override fun getCookieInfo(url: String): List<String> = info[url].orEmpty()
        }
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")
        store.syncFromWebView(SiteId.V2EX, "https://v2ex.com/")

        // Syncing root v2ex.com must NOT wipe out www.v2ex.com's host-only A2 cookie.
        assertEquals("v2ex-token", store.cookieValue(SiteId.V2EX, "https://www.v2ex.com/mission/daily", "A2"))
        assertEquals("v2ex-token", store.cookieValue(SiteId.V2EX, "https://v2ex.com/", "A2"))
        assertNull(store.cookieValue(SiteId.V2EX, "https://api.v2ex.com/", "A2"))
    }

    @Test
    fun siteCookieStore_syncFromWebView_rejectsPublicSuffixDomainCookiesInFallback() {
        val bridge = object : SiteWebViewBridge {
            override fun getCookie(url: String): String? = null
            override fun setCookie(url: String, cookieHeader: String) = Unit
            override fun flush() = Unit
            override fun getCookieInfo(url: String): List<String> = listOf(
                "tracker=evil; domain=.com; path=/; secure",
                "ok=1; domain=.v2ex.com; path=/; secure",
            )
        }
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")

        assertNull(store.cookieValue(SiteId.V2EX, "https://www.v2ex.com/", "tracker"))
        assertEquals("1", store.cookieValue(SiteId.V2EX, "https://www.v2ex.com/", "ok"))
    }

    @Test
    fun siteCookieStore_doesNotPersistTemporaryCfCookies_andIgnoresLegacyPersistedCf() {
        val persistence = InMemorySiteCookiePersistence()
        val store = SiteCookieStore(persistence)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val url = "https://www.v2ex.com/".toHttpUrl()
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            url,
            listOf(
                cookie("cf_clearance", "cf-token", "www.v2ex.com"),
                cookie("__cf_bm", "cf-bm", "www.v2ex.com"),
                cookie("_cfuvid", "cf-uvid", "www.v2ex.com"),
                cookie("A2", "business-session", "www.v2ex.com"),
            ),
        )

        val persisted = persistence.load(SiteId.V2EX)
        assertEquals(1, persisted.size)
        assertTrue(persisted.single().contains("A2=business-session"))
        assertFalse(persisted.single().contains("cf_clearance"))
        assertFalse(persisted.single().contains("__cf_bm"))
        assertFalse(persisted.single().contains("_cfuvid"))

        val inMemoryHeader = store.getCookieHeader(SiteId.V2EX, url.toString())!!
        assertTrue(inMemoryHeader.contains("cf_clearance=cf-token"))
        assertTrue(inMemoryHeader.contains("A2=business-session"))

        val legacyPersistence = InMemorySiteCookiePersistence()
        legacyPersistence.save(
            SiteId.V2EX,
            listOf(
                "cf_clearance=zombie; path=/; domain=www.v2ex.com",
                "A2=live; path=/; domain=www.v2ex.com",
            ),
        )
        val restored = SiteCookieStore(legacyPersistence)
        restored.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val restoredHeader = restored.getCookieHeader(SiteId.V2EX, url.toString())!!
        assertFalse(restoredHeader.contains("cf_clearance=zombie"))
        assertTrue(restoredHeader.contains("A2=live"))
    }

    @Test
    fun siteCookieStore_skipsPersistenceWriteWhenBusinessCookiesUnchanged() {
        val saves = mutableListOf<List<String>>()
        val persistence = object : SiteCookiePersistence {
            override fun load(siteId: SiteId): List<String> = emptyList()
            override fun save(siteId: SiteId, cookies: List<String>) {
                saves += cookies
            }
            override fun clear(siteId: SiteId) = Unit
        }
        val store = SiteCookieStore(persistence)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val url = "https://www.v2ex.com/".toHttpUrl()
        val jar = store.cookieJarFor(SiteId.V2EX)

        jar.saveFromResponse(url, listOf(cookie("A2", "one", "www.v2ex.com")))
        assertEquals(1, saves.size)

        jar.saveFromResponse(url, listOf(cookie("cf_clearance", "cf-a", "www.v2ex.com")))
        jar.saveFromResponse(url, listOf(cookie("__cf_bm", "cf-b", "www.v2ex.com")))
        assertEquals(1, saves.size)

        jar.saveFromResponse(url, listOf(cookie("A2", "one", "www.v2ex.com")))
        assertEquals(1, saves.size)

        jar.saveFromResponse(url, listOf(cookie("A2", "two", "www.v2ex.com")))
        assertEquals(2, saves.size)
    }

    @Test
    fun siteCookieStore_clearSite_usesCompleteExpiryHeaders_andVerifiesWebView() {
        val cookiesByUrl = mutableMapOf<String, MutableMap<String, String>>()
        cookiesByUrl["https://www.v2ex.com/"] = linkedMapOf("A2" to "old", "legacy" to "x")
        var ignoreFirstA2Expiry = true
        val setCalls = mutableListOf<String>()
        val bridge = object : SiteWebViewBridge {
            override fun getCookie(url: String): String? =
                cookiesByUrl[url]?.entries?.joinToString("; ") { "${it.key}=${it.value}" }

            override fun setCookie(url: String, cookieHeader: String) {
                setCalls += cookieHeader
                val name = cookieHeader.substringBefore('=').trim()
                val bucket = cookiesByUrl.getOrPut(url) { linkedMapOf() }
                if (cookieHeader.contains("Max-Age=0")) {
                    if (name == "A2" && ignoreFirstA2Expiry) {
                        ignoreFirstA2Expiry = false
                        return
                    }
                    bucket.remove(name)
                } else {
                    val pair = cookieHeader.substringBefore(';')
                    bucket[pair.substringBefore('=').trim()] = pair.substringAfter('=').trim()
                }
            }

            override fun flush() = Unit
        }
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            "https://www.v2ex.com/".toHttpUrl(),
            listOf(cookie("A2", "old", "www.v2ex.com")),
        )

        store.clearSite(SiteId.V2EX)

        assertTrue(
            setCalls.any {
                it.startsWith("A2=;") &&
                    it.contains("Expires=Thu, 01 Jan 1970 00:00:00 GMT") &&
                    it.contains("Secure; HttpOnly")
            },
        )
        assertTrue(
            setCalls.any {
                it.startsWith("A2=;") &&
                    it.contains("Expires=Thu, 01 Jan 1970 00:00:00 GMT") &&
                    !it.contains("Secure")
            },
        )
        assertTrue(
            setCalls.any {
                it.startsWith("A2=;") &&
                    it.contains("Path=/") &&
                    !it.contains("Domain=")
            },
        )
        // First A2 expiry was ignored by the bridge; read-back verification must retry it.
        val a2Expiries = setCalls.count {
            it.startsWith("A2=;") && it.contains("Max-Age=0")
        }
        assertTrue(a2Expiries >= 2)
        assertFalse(bridge.getCookie("https://www.v2ex.com/")?.contains("A2=") == true)
        assertTrue(bridge.getCookie("https://www.v2ex.com/")?.contains("legacy=") != true)
    }

    @Test
    fun mirrorAwareCookieJar_preservesSessionCookie_andRejectsHttp() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val provider = SiteNetworkConfigProvider {
            NetworkExitConfig(mirrorOrigin = "https://mirror.example.com")
        }
        val factory = SiteHttpClientFactory(store, SiteUserAgentProvider(), provider)
        var savedUrl: HttpUrl? = null
        var savedCookies: List<Cookie> = emptyList()
        val delegate = object : CookieJar {
            override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                savedUrl = url
                savedCookies = cookies
            }

            override fun loadForRequest(url: HttpUrl): List<Cookie> = emptyList()
        }
        val jar = factory.createMirrorAwareCookieJar(SiteId.V2EX, delegate, provider)
        val session = Cookie.Builder()
            .name("A2")
            .value("mirror-session")
            .hostOnlyDomain("mirror.example.com")
            .path("/")
            .build()
        assertFalse(session.persistent)

        jar.saveFromResponse("https://mirror.example.com/t/1".toHttpUrl(), listOf(session))
        assertEquals("www.v2ex.com", savedUrl?.host)
        val normalized = savedCookies.single()
        assertFalse(normalized.persistent)
        assertTrue(normalized.hostOnly)
        assertEquals("www.v2ex.com", normalized.domain)

        savedUrl = null
        jar.saveFromResponse("http://mirror.example.com/t/1".toHttpUrl(), listOf(session))
        assertNull(savedUrl)
        assertTrue(jar.loadForRequest("http://mirror.example.com/t/1".toHttpUrl()).isEmpty())
    }

    @Test
    fun siteCookieStore_registerSiteHost_doesNotHydrateSynchronously_andWarmupLoadsLazily() {
        val loadedSites = mutableListOf<SiteId>()
        val persistence = object : SiteCookiePersistence {
            override fun load(siteId: SiteId): List<String> {
                loadedSites += siteId
                return emptyList()
            }

            override fun save(siteId: SiteId, cookies: List<String>) = Unit

            override fun clear(siteId: SiteId) = Unit
        }
        val store = SiteCookieStore(persistence)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        assertTrue(loadedSites.isEmpty())

        store.warmup(SiteId.V2EX)
        assertEquals(listOf(SiteId.V2EX), loadedSites)

        store.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        assertFalse(SiteId.LINUX_DO in loadedSites)
        store.getCookieHeader(SiteId.LINUX_DO, "https://linux.do/")
        assertTrue(SiteId.LINUX_DO in loadedSites)
    }

    @Test
    fun siteCookieStore_skipsPersistenceWriteUntilInitialHydrationSucceeds() {
        val saves = mutableListOf<List<String>>()
        val persistence = object : SiteCookiePersistence {
            override fun load(siteId: SiteId): List<String> =
                throw EncryptedStorageUnavailableException("keystore temporarily unavailable")

            override fun save(siteId: SiteId, cookies: List<String>) {
                saves += cookies
            }

            override fun clear(siteId: SiteId) = Unit
        }
        val store = SiteCookieStore(persistence)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val url = "https://www.v2ex.com/".toHttpUrl()
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            url,
            listOf(cookie("A2", "memory-only", "www.v2ex.com")),
        )
        // Transient load failure must not overwrite the persisted login state.
        assertTrue(saves.isEmpty())
        assertNotNull(store.getCookieHeader(SiteId.V2EX, url.toString()))

        val bridge = FakeSiteWebViewBridge()
        bridge.cookies["https://www.v2ex.com/"] = "A2=webview-session"
        val webStore = SiteCookieStore(persistence, bridge)
        webStore.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        webStore.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/")
        assertTrue(saves.isEmpty())
        assertNotNull(webStore.getCookieHeader(SiteId.V2EX, url.toString()))
    }

    @Test
    fun siteCookieStore_mirrorHost_cannotHijackAnotherSitesBaseDomain() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")

        store.setSiteMirrorHost(SiteId.V2EX, "https://linux.do")
        assertEquals(SiteId.LINUX_DO, store.findSiteIdForHost("linux.do"))

        store.setSiteMirrorHost(SiteId.V2EX, "https://www.linux.do")
        assertEquals(SiteId.LINUX_DO, store.findSiteIdForHost("linux.do"))
        assertEquals(SiteId.LINUX_DO, store.findSiteIdForHost("www.linux.do"))

        store.setSiteMirrorHost(SiteId.V2EX, "https://mirror.example.com")
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("mirror.example.com"))
    }

    @Test
    fun siteCookieStore_clearMirrorHost_restoresBaseDomainOwner() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.setSiteMirrorHost(SiteId.V2EX, "https://shared.example.com")
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("shared.example.com"))

        store.registerSiteHost(SiteId.LINUX_DO, "https://shared.example.com")
        assertEquals(SiteId.LINUX_DO, store.findSiteIdForHost("shared.example.com"))

        store.setSiteMirrorHost(SiteId.V2EX, null)
        assertEquals(SiteId.LINUX_DO, store.findSiteIdForHost("shared.example.com"))
    }

    @Test
    fun siteCookieStore_clearSite_alsoExpiresRootDomainForWwwBase() {
        val targets = mutableListOf<String>()
        val bridge = object : SiteWebViewBridge {
            override fun getCookie(url: String): String? = null

            override fun setCookie(url: String, cookieHeader: String) {
                targets += url
            }

            override fun flush() = Unit
        }
        val store = SiteCookieStore(webViewBridge = bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            "https://www.v2ex.com/".toHttpUrl(),
            listOf(cookie("A2", "old", "www.v2ex.com")),
        )
        targets.clear()

        store.clearSite(SiteId.V2EX)

        assertTrue(targets.any { it == "https://v2ex.com/" })
    }

    @Test
    fun siteImageInterceptor_neverSendsSensitiveSessionCookiesToSubdomains() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            "https://www.v2ex.com/".toHttpUrl(),
            listOf(
                Cookie.Builder()
                    .name("A2")
                    .value("v2ex-session")
                    .domain("v2ex.com")
                    .path("/")
                    .build(),
                Cookie.Builder()
                    .name("PB3_SESSION")
                    .value("pb3-session")
                    .domain("v2ex.com")
                    .path("/")
                    .build(),
                Cookie.Builder()
                    .name("theme")
                    .value("dark")
                    .domain("v2ex.com")
                    .path("/")
                    .build(),
            ),
        )
        val interceptor = SiteImageInterceptor(store, SiteUserAgentProvider())

        fun capture(url: String): Request {
            var captured: Request? = null
            val client = OkHttpClient.Builder()
                .addInterceptor(interceptor)
                .addInterceptor { chain ->
                    captured = chain.request()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("".toResponseBody())
                        .build()
                }
                .build()
            client.newCall(Request.Builder().url(url).build()).execute().use { }
            return captured!!
        }

        val subdomainCookie = capture("https://cdn.v2ex.com/avatar.png")
            .header("Cookie")
            .orEmpty()
        assertFalse(subdomainCookie.contains("A2="))
        assertFalse(subdomainCookie.contains("PB3_SESSION="))
        assertTrue(subdomainCookie.contains("theme=dark"))

        val canonicalCookie = capture("https://www.v2ex.com/avatar.png")
            .header("Cookie")
            .orEmpty()
        assertTrue(canonicalCookie.contains("A2=v2ex-session"))
        assertTrue(canonicalCookie.contains("PB3_SESSION=pb3-session"))
    }

    @Test
    fun publicClient_hasNoSiteCookieJar() {
        val store = SiteCookieStore()
        val factory = SiteHttpClientFactory(store, SiteUserAgentProvider())
        assertNotSame(store.cookieJarFor(SiteId.V2EX), factory.publicClient.cookieJar)
        assertEquals(CookieJar.NO_COOKIES, factory.publicClient.cookieJar)
    }

    @Test
    fun siteHttpClientFactory_verboseLoggingRedactsCredentialsAndCookies() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Set-Cookie", "A2=response-cookie-secret; Path=/; HttpOnly")
                    .setBody("ok"),
            )
            val logs = mutableListOf<String>()
            val factory = SiteHttpClientFactory(
                cookieStore = SiteCookieStore(),
                userAgentProvider = SiteUserAgentProvider(),
                proxySelector = null,
                dns = null,
                siteNetworkConfigProvider = null,
                sessionGeneration = SiteSessionGeneration(),
                enableVerboseLogging = true,
                logger = { logs += it },
            )
            val client = factory.clientFor(SiteId.V2EX, server.url("/").toString())
            client.newCall(
                Request.Builder()
                    .url(server.url("/redact"))
                    .header("Authorization", "Bearer request-token-secret")
                    .header("Cookie", "A2=request-cookie-secret")
                    .build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
            }

            assertTrue(logs.any { it.contains("/redact") })
            assertFalse(logs.any { it.contains("request-token-secret") })
            assertFalse(logs.any { it.contains("request-cookie-secret") })
            assertFalse(logs.any { it.contains("response-cookie-secret") })
        } finally {
            server.shutdown()
        }
    }

    private fun cookie(name: String, value: String, host: String): Cookie =
        Cookie.Builder()
            .name(name)
            .value(value)
            .hostOnlyDomain(host)
            .path("/")
            .build()

    private class BlockingSiteCookiePersistence(
        private val delegate: InMemorySiteCookiePersistence,
    ) : SiteCookiePersistence {
        val loadStarted = CountDownLatch(1)
        val releaseLoad = CountDownLatch(1)

        override fun load(siteId: SiteId): List<String> {
            val snapshot = delegate.load(siteId)
            loadStarted.countDown()
            releaseLoad.await(5, TimeUnit.SECONDS)
            return snapshot
        }

        override fun save(siteId: SiteId, cookies: List<String>) = delegate.save(siteId, cookies)

        override fun clear(siteId: SiteId) = delegate.clear(siteId)
    }

    private class BlockingSaveSiteCookiePersistence(
        private val delegate: InMemorySiteCookiePersistence,
    ) : SiteCookiePersistence {
        val saveStarted = CountDownLatch(1)
        val releaseSave = CountDownLatch(1)

        override fun load(siteId: SiteId): List<String> = delegate.load(siteId)

        override fun save(siteId: SiteId, cookies: List<String>) {
            saveStarted.countDown()
            releaseSave.await(5, TimeUnit.SECONDS)
            delegate.save(siteId, cookies)
        }

        override fun clear(siteId: SiteId) = delegate.clear(siteId)
    }

    private class FakeSiteCookieCipher : SiteCookieCipher {
        override fun encrypt(plaintext: String): String =
            Base64.getEncoder().encodeToString(plaintext.toByteArray(Charsets.UTF_8))

        override fun decrypt(payload: String): String = try {
            String(Base64.getDecoder().decode(payload), Charsets.UTF_8)
        } catch (error: IllegalArgumentException) {
            throw SiteCiphertextCorruptedException(null, "invalid payload", error)
        }

        override fun rotateKey() = Unit
    }

    private class FakeSharedPreferences : SharedPreferences {
        private val values = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

        override fun getString(key: String, defValue: String?): String? =
            values[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            values[key] as? Boolean ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearRequested = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putStringSet(
                key: String,
                values: MutableSet<String>?,
            ): SharedPreferences.Editor {
                pending[key] = values?.toSet()
                return this
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun remove(key: String): SharedPreferences.Editor {
                removals.add(key)
                pending.remove(key)
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearRequested = true
                pending.clear()
                removals.clear()
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearRequested) values.clear()
                removals.forEach { values.remove(it) }
                for ((key, value) in pending) {
                    if (value == null) values.remove(key) else values[key] = value
                }
            }
        }
    }

    private class FakeSiteWebViewBridge : SiteWebViewBridge {
        val cookies = mutableMapOf<String, String>()
        override fun getCookie(url: String): String? = cookies[url]
        override fun setCookie(url: String, cookieHeader: String) {
            val pair = cookieHeader.substringBefore(';')
            val existing = cookies[url].orEmpty()
            cookies[url] = if (existing.isEmpty()) pair else "$existing; $pair"
        }
        override fun flush() = Unit
    }
}
