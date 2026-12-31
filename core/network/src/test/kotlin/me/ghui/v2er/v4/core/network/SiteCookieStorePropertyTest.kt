package me.ghui.v2er.v4.core.network

import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

class SiteCookieStorePropertyTest {

    private class NoOpWebViewBridge : SiteWebViewBridge {
        override fun getCookie(url: String): String? = null
        override fun setCookie(url: String, cookieHeader: String) = Unit
        override fun flush() = Unit
    }

    @Test
    fun hostOnlySubdomainCookie_andDomainNamedCookie_roundTripAcrossRestart() {
        val persistence = InMemorySiteCookiePersistence()
        val store1 = SiteCookieStore(persistence, NoOpWebViewBridge())
        store1.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        store1.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        // CE-1.1: non-baseUrl host-only cookie must NOT rebind to baseUrl on restart.
        val apiUrl = "https://api.linux.do/".toHttpUrl()
        val rootUrl = "https://linux.do/".toHttpUrl()
        store1.cookieJarFor(SiteId.LINUX_DO).saveFromResponse(
            apiUrl,
            listOf(
                Cookie.Builder()
                    .name("csrf")
                    .value("tok-api")
                    .hostOnlyDomain("api.linux.do")
                    .path("/")
                    .secure()
                    .build(),
            ),
        )

        // CE-1.2: cookie literally named "domain" must NOT be mistaken for Domain= attribute.
        val v2exUrl = "https://www.v2ex.com/".toHttpUrl()
        store1.cookieJarFor(SiteId.V2EX).saveFromResponse(
            v2exUrl,
            listOf(
                Cookie.Builder()
                    .name("domain")
                    .value("evil.com")
                    .hostOnlyDomain("www.v2ex.com")
                    .path("/")
                    .secure()
                    .build(),
            ),
        )

        val store2 = SiteCookieStore(persistence, NoOpWebViewBridge())
        store2.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        store2.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        assertEquals("csrf=tok-api", store2.getCookieHeader(SiteId.LINUX_DO, apiUrl.toString()))
        assertNull("host-only api cookie must not leak to root", store2.getCookieHeader(SiteId.LINUX_DO, rootUrl.toString()))
        assertEquals("domain=evil.com", store2.getCookieHeader(SiteId.V2EX, v2exUrl.toString()))
        assertNull(store2.getCookieHeader(SiteId.V2EX, "https://evil.com/"))
    }

    @Test
    fun mirrorAndBaseHostRegistration_preventsSubdomainHijack_siblingSteal_andTwoLabelWwwTld() {
        val store = SiteCookieStore(InMemorySiteCookiePersistence(), NoOpWebViewBridge())
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")

        // CE-1.4A: V2EX cannot hijack a subdomain of LINUX_DO as its mirror.
        store.setSiteMirrorHost(SiteId.V2EX, "https://cdn.linux.do")
        assertEquals(SiteId.LINUX_DO, store.findSiteIdForHost("cdn.linux.do"))

        // CE-1.4B: LINUX_DO cannot steal V2EX's mirror, and clearing LINUX_DO must not break V2EX's mirror.
        store.setSiteMirrorHost(SiteId.V2EX, "https://m.example.org")
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("m.example.org"))
        store.setSiteMirrorHost(SiteId.LINUX_DO, "https://m.example.org")
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("m.example.org"))
        store.setSiteMirrorHost(SiteId.LINUX_DO, null)
        assertEquals(SiteId.V2EX, store.findSiteIdForHost("m.example.org"))

        // CE-1.4C: Two-label www.com must not claim the entire .com TLD.
        val siteC = SiteId("site_c")
        store.registerSiteHost(siteC, "https://www.com")
        assertEquals(siteC, store.findSiteIdForHost("www.com"))
        assertNull(store.findSiteIdForHost("unrelated.com"))
    }

    @Test
    fun syncFromWebView_preservesSameNameDifferentPathCookies() {
        val bridge = object : SiteWebViewBridge {
            override fun getCookie(url: String): String? = null
            override fun setCookie(url: String, cookieHeader: String) = Unit
            override fun flush() = Unit
            override fun getCookieInfo(url: String): List<String> = listOf(
                "pref=root; Path=/; Secure",
                "pref=sub; Path=/t; Secure",
            )
        }
        val store = SiteCookieStore(InMemorySiteCookiePersistence(), bridge)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")

        store.syncFromWebView(SiteId.V2EX, "https://www.v2ex.com/t/123")

        val cookies = store.cookieJarFor(SiteId.V2EX)
            .loadForRequest("https://www.v2ex.com/t/123".toHttpUrl())
            .filter { it.name == "pref" }
        assertEquals(listOf("/t" to "sub", "/" to "root"), cookies.map { it.path to it.value })
    }

    @Test
    fun staleSaveFromResponse_blockedInsideLockAfterConcurrentLogoutAndClearSite() {
        val sessionGen = SiteSessionGeneration()
        val persistence = InMemorySiteCookiePersistence()
        val loadStarted = CountDownLatch(1)
        val releaseLoad = CountDownLatch(1)
        val gate = AtomicInteger(0)
        val blockingPersistence = object : SiteCookiePersistence by persistence {
            override fun load(siteId: SiteId): List<String> {
                if (gate.incrementAndGet() == 1) {
                    loadStarted.countDown()
                    releaseLoad.await(5, TimeUnit.SECONDS)
                }
                return persistence.load(siteId)
            }
        }
        val store = SiteCookieStore(blockingPersistence, NoOpWebViewBridge(), sessionGen)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val url = "https://www.v2ex.com/".toHttpUrl()

        val executor = Executors.newSingleThreadExecutor()
        try {
            val workerError = AtomicReference<Throwable?>(null)
            val done = CountDownLatch(1)
            executor.execute {
                try {
                    val tag = RequestSessionTag(SiteId.V2EX, sessionGen = 0L, clearanceGen = 0L)
                    sessionGen.setThreadRequestTag(tag)
                    try {
                        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
                            url,
                            listOf(
                                Cookie.Builder()
                                    .name("A2")
                                    .value("stale-token")
                                    .hostOnlyDomain("www.v2ex.com")
                                    .path("/")
                                    .secure()
                                    .httpOnly()
                                    .build(),
                            ),
                        )
                    } finally {
                        sessionGen.clearThreadRequestTag()
                    }
                } catch (t: Throwable) {
                    workerError.set(t)
                } finally {
                    done.countDown()
                }
            }

            assertTrue(loadStarted.await(5, TimeUnit.SECONDS))
            // Advance generation & clear site while saveFromResponse is suspended in hydrate().
            sessionGen.advanceSessionGen(SiteId.V2EX)
            store.clearSite(SiteId.V2EX)
            releaseLoad.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertNull(workerError.get())

            // Stale cookie must NOT have resurrected in memory or persistence.
            assertNull(store.getCookieHeader(SiteId.V2EX, url.toString()))
            val restarted = SiteCookieStore(persistence, NoOpWebViewBridge(), sessionGen)
            restarted.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
            assertNull(restarted.getCookieHeader(SiteId.V2EX, url.toString()))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun randomizedMultiSiteCookieModel_preservesIsolationAndRestartRoundTrip() {
        val seeds = listOf(1L, 42L, 2026L, 0xCAFEBABEL, 99991L)
        val sites = listOf(
            SiteId.V2EX to "https://www.v2ex.com",
            SiteId.LINUX_DO to "https://linux.do",
            SiteId("custom_forum") to "https://forum.example.net",
        )
        val hostPools = mapOf(
            SiteId.V2EX to listOf("www.v2ex.com", "v2ex.com", "api.v2ex.com"),
            SiteId.LINUX_DO to listOf("linux.do", "api.linux.do", "cdn.linux.do"),
            SiteId("custom_forum") to listOf("forum.example.net", "img.forum.example.net"),
        )
        val cookieNames = listOf("A2", "_t", "domain", "theme", "csrf", "cf_clearance", "__cf_bm")
        val paths = listOf("/", "/t", "/api")

        for (seed in seeds) {
            val rng = Random(seed)
            val persistence = InMemorySiteCookiePersistence()
            var store = SiteCookieStore(persistence, NoOpWebViewBridge())
            sites.forEach { (id, url) -> store.registerSiteHost(id, url) }

            val trace = mutableListOf<String>()
            for (step in 0 until 120) {
                val (siteId, _) = sites[rng.nextInt(sites.size)]
                val otherSites = sites.filter { it.first != siteId }
                val hosts = hostPools[siteId]!!

                when (rng.nextInt(6)) {
                    0, 1, 2 -> {
                        val host = hosts[rng.nextInt(hosts.size)]
                        val name = cookieNames[rng.nextInt(cookieNames.size)]
                        val value = "v_${seed}_${step}"
                        val path = paths[rng.nextInt(paths.size)]
                        val hostOnly = rng.nextBoolean()
                        val https = rng.nextInt(10) != 0
                        val url = "${if (https) "https" else "http"}://$host$path".toHttpUrl()
                        val cookie = Cookie.Builder()
                            .name(name)
                            .value(value)
                            .path(path)
                            .apply {
                                if (hostOnly) hostOnlyDomain(host) else domain(host)
                                if (https) secure()
                            }
                            .build()

                        val otherSnapshotsBefore = otherSites.associate { (oid, _) ->
                            oid to hostPools[oid]!!.map { h -> store.getCookieHeader(oid, "https://$h/t") }
                        }
                        trace += "step=$step save($siteId, $url, $name, hostOnly=$hostOnly)"
                        store.cookieJarFor(siteId).saveFromResponse(url, listOf(cookie))

                        // Invariant: HTTP never stores or serves cookies.
                        if (!https) {
                            assertNull("seed=$seed $trace", store.getCookieHeader(siteId, url.toString()))
                        }
                        // Invariant: other sites completely untouched.
                        for ((oid, before) in otherSnapshotsBefore) {
                            val after = hostPools[oid]!!.map { h -> store.getCookieHeader(oid, "https://$h/t") }
                            assertEquals("cross-site mutation seed=$seed $trace", before, after)
                        }
                    }

                    3 -> {
                        val otherSnapshotsBefore = otherSites.associate { (oid, _) ->
                            oid to hostPools[oid]!!.map { h -> store.getCookieHeader(oid, "https://$h/t") }
                        }
                        trace += "step=$step clear($siteId)"
                        store.clearSite(siteId)
                        for (h in hosts) {
                            assertNull("seed=$seed $trace", store.getCookieHeader(siteId, "https://$h/t"))
                        }
                        for ((oid, before) in otherSnapshotsBefore) {
                            val after = hostPools[oid]!!.map { h -> store.getCookieHeader(oid, "https://$h/t") }
                            assertEquals("cross-site clear seed=$seed $trace", before, after)
                        }
                    }

                    4 -> {
                        // Restart process: non-CF cookies must match identically across all hosts & paths.
                        val expectedBySite = sites.associate { (sid, _) ->
                            sid to hostPools[sid]!!.flatMap { h ->
                                paths.map { p ->
                                    val url = "https://$h$p".toHttpUrl()
                                    val loaded = store.cookieJarFor(sid).loadForRequest(url)
                                    // RFC 6265 invariant: path lengths are monotonically non-increasing.
                                    assertTrue(
                                        loaded.zipWithNext().all { (a, b) -> a.path.length >= b.path.length },
                                    )
                                    val nonCf = loaded
                                        .filterNot { it.name == "cf_clearance" || it.name.startsWith("__cf") }
                                        .map { Triple(it.name, it.value, it.hostOnly) }
                                        .toSet()
                                    (h to p) to nonCf
                                }
                            }
                        }
                        trace += "step=$step restart"
                        store = SiteCookieStore(persistence, NoOpWebViewBridge())
                        sites.forEach { (id, url) -> store.registerSiteHost(id, url) }

                        for ((sid, expected) in expectedBySite) {
                            val actual = hostPools[sid]!!.flatMap { h ->
                                paths.map { p ->
                                    val url = "https://$h$p".toHttpUrl()
                                    val loaded = store.cookieJarFor(sid).loadForRequest(url)
                                    assertTrue(
                                        loaded.zipWithNext().all { (a, b) -> a.path.length >= b.path.length },
                                    )
                                    val nonCf = loaded
                                        .map { Triple(it.name, it.value, it.hostOnly) }
                                        .toSet()
                                    (h to p) to nonCf
                                }
                            }
                            assertEquals("restart mismatch sid=$sid seed=$seed trace=${trace.takeLast(8)}", expected, actual)
                        }
                    }

                    5 -> {
                        // Attempt mirror conflict against another site's subdomain — must be rejected.
                        val victim = otherSites[rng.nextInt(otherSites.size)].first
                        val victimHost = hostPools[victim]!!.first()
                        trace += "step=$step hijackMirror($siteId -> sub.$victimHost)"
                        store.setSiteMirrorHost(siteId, "https://sub.$victimHost")
                        assertEquals(
                            "mirror hijack seed=$seed $trace",
                            victim,
                            store.findSiteIdForHost("sub.$victimHost"),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun debouncedPersistence_coalescesBurstWrites_andSkipsCfOnlyResponses() {
        val saveCalls = AtomicInteger(0)
        val delegate = InMemorySiteCookiePersistence()
        val countingPersistence = object : SiteCookiePersistence by delegate {
            override fun save(siteId: SiteId, cookies: List<String>) {
                saveCalls.incrementAndGet()
                delegate.save(siteId, cookies)
            }
        }
        val store = SiteCookieStore(
            persistence = countingPersistence,
            webViewBridge = NoOpWebViewBridge(),
            persistDebounceMs = 80L,
        )
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val url = "https://www.v2ex.com/".toHttpUrl()
        val jar = store.cookieJarFor(SiteId.V2EX)

        // 10 CF-only responses -> 0 persistence writes.
        repeat(10) { i ->
            jar.saveFromResponse(
                url,
                listOf(Cookie.Builder().name("__cf_bm").value("cf$i").hostOnlyDomain("www.v2ex.com").path("/").secure().build()),
            )
        }
        store.flushAllPersistence()
        assertEquals("CF-only cookies should trigger 0 persistence saves", 0, saveCalls.get())

        // 20 rapid session cookie updates -> coalesced into 1 save on flush.
        repeat(20) { i ->
            jar.saveFromResponse(
                url,
                listOf(Cookie.Builder().name("A2").value("tok$i").hostOnlyDomain("www.v2ex.com").path("/").secure().httpOnly().build()),
            )
        }
        store.flushPersistence(SiteId.V2EX)
        assertEquals("20 burst writes should coalesce to 1 save", 1, saveCalls.get())

        val reloaded = SiteCookieStore(delegate, NoOpWebViewBridge())
        reloaded.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        assertEquals("A2=tok19", reloaded.getCookieHeader(SiteId.V2EX, url.toString()))
    }
}
