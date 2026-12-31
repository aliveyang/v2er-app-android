package me.ghui.v2er.v4.core.network

import android.content.SharedPreferences
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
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
    fun siteImageInterceptor_injectsOwningSiteCookieAndUserAgentByHost() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("image-bytes"))
            val baseUrl = server.url("/").toString()
            val host = server.url("/").host

            val store = SiteCookieStore()
            store.registerSiteHost(SiteId.V2EX, baseUrl)
            store.cookieJarFor(SiteId.V2EX).saveFromResponse(
                server.url("/"),
                listOf(cookie("cf_clearance", "img-cookie", host)),
            )

            val userAgentProvider = SiteUserAgentProvider()
            userAgentProvider.setUserAgent(SiteId.V2EX, "V2EX-Image-UA/1.0")
            val factory = SiteHttpClientFactory(store, userAgentProvider)
            val imageClient = factory.createMultiSiteImageClient(OkHttpClient.Builder().build())

            imageClient.newCall(
                Request.Builder().url(server.url("/avatar.png")).build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
            }

            val recorded = server.takeRequest()
            assertEquals("cf_clearance=img-cookie", recorded.getHeader("Cookie"))
            assertEquals("V2EX-Image-UA/1.0", recorded.getHeader("User-Agent"))
        } finally {
            server.shutdown()
        }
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
            val imageClient = factory.createMultiSiteImageClient(baseClient)

            assertTrue(imageClient.followRedirects)
            assertTrue(imageClient.followSslRedirects)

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
            store.cookieJarFor(SiteId.V2EX).saveFromResponse(
                siteServer.url("/"),
                listOf(cookie("cf_clearance", "img-cookie", siteServer.url("/").host)),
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
            val imageClient = factory.createMultiSiteImageClient(baseClient)

            imageClient.newCall(
                Request.Builder().url(siteServer.url("/uploads/short-url/abc")).build(),
            ).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("image-bytes", response.body?.string())
            }

            val siteRequest = siteServer.takeRequest()
            assertEquals("/uploads/short-url/abc", siteRequest.path)
            assertTrue(siteRequest.getHeader("Cookie")?.contains("cf_clearance=img-cookie") == true)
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

            assertTrue(client.followRedirects)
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
            val firstLoad = executor.submit<List<Cookie>> {
                store.cookieJarFor(SiteId.V2EX).loadForRequest(url)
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

            assertEquals(
                listOf("A2" to "persisted"),
                firstLoad.get(5, TimeUnit.SECONDS).map { it.name to it.value },
            )
            assertEquals("A2=persisted", secondLoad.get(5, TimeUnit.SECONDS))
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
            val hydrateFuture = executor.submit<List<Cookie>> {
                store.cookieJarFor(SiteId.V2EX).loadForRequest(url)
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
        assertTrue(rootHeader.contains("_t=session"))

        assertEquals("fresh-cf", store.cookieValue(SiteId.V2EX, "https://www.v2ex.com/", "cf_clearance"))
        assertEquals("fresh-cf", store.cfClearanceValue(SiteId.V2EX, "https://v2ex.com/"))
        assertNull(store.cookieValue(SiteId.V2EX, "https://www.v2ex.com/", "missing"))
        // WebView 会话 Cookie 绑定根域后仍应保持 session（非持久）语义。
        val synced = store.cookieJarFor(SiteId.V2EX).loadForRequest("https://www.v2ex.com/".toHttpUrl())
        assertTrue(synced.any { it.name == "cf_clearance" && !it.persistent })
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
    fun encryptedSiteCookiePersistence_degradesSafelyWhenKeystoreUnavailable() {
        val preferences = FakeSharedPreferences()
        val persistence = EncryptedSiteCookiePersistence(preferences)
        val cookie = "A2=plain-fallback; Domain=www.v2ex.com; Path=/"

        persistence.save(SiteId.V2EX, listOf(cookie))

        assertEquals(listOf(cookie), persistence.load(SiteId.V2EX))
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

        override fun decrypt(payload: String): String? =
            runCatching { String(Base64.getDecoder().decode(payload), Charsets.UTF_8) }.getOrNull()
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
