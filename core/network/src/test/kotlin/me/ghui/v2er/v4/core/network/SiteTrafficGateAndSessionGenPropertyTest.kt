package me.ghui.v2er.v4.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

class SiteTrafficGateAndSessionGenPropertyTest {

    @Test
    fun rateLimitBackoffModel_isBounded_siteIsolated_andResilientToClockRollbackAndOverflow() {
        val seeds = listOf(1L, 42L, 2026L, 0xCAFEBABEL)
        val sites = listOf(SiteId.V2EX, SiteId.LINUX_DO, SiteId("a:b"))

        for (seed in seeds) {
            val rng = Random(seed)
            var now = 1_000_000L
            val gate = SiteTrafficGate(clock = { now }, maxConcurrentReads = 2)

            repeat(300) { step ->
                val site = sites[rng.nextInt(sites.size)]
                val otherSites = sites.filter { it != site }
                val otherBefore = otherSites.associateWith { gate.remainingCooldownSeconds(it) }

                when (rng.nextInt(4)) {
                    0, 1 -> {
                        val retryAfter = when (rng.nextInt(6)) {
                            0 -> null
                            1 -> -10L
                            2 -> 0L
                            3 -> 5L
                            4 -> 120L
                            else -> 999L
                        }
                        val sec = gate.recordRateLimit(site, retryAfter)
                        assertTrue(
                            "seed=$seed step=$step sec=$sec out of bounds",
                            sec in SiteTrafficGate.MIN_COOLDOWN_SECONDS..SiteTrafficGate.MAX_COOLDOWN_SECONDS,
                        )
                        val rem = gate.remainingCooldownSeconds(site)
                        assertTrue(
                            "seed=$seed step=$step rem=$rem out of bounds",
                            rem in 0L..SiteTrafficGate.MAX_COOLDOWN_SECONDS,
                        )
                    }

                    2 -> {
                        gate.recordSuccess(site)
                    }

                    3 -> {
                        // Include backward clock jumps.
                        now += rng.nextLong(-500_000L, 150_000L)
                        for (s in sites) {
                            val rem = gate.remainingCooldownSeconds(s)
                            assertTrue(
                                "clock jump exceeded max cooldown: seed=$seed step=$step rem=$rem",
                                rem in 0L..SiteTrafficGate.MAX_COOLDOWN_SECONDS,
                            )
                        }
                        return@repeat
                    }
                }

                for ((other, before) in otherBefore) {
                    assertEquals("cross-site cooldown leak seed=$seed step=$step", before, gate.remainingCooldownSeconds(other))
                }
            }
        }
    }

    @Test
    fun writeAction_isolatesColonSiteIds_andDoesNotReturnStaleCompletedResult() = runTest {
        val gate = SiteTrafficGate(clock = { 10_000L })
        val gateA = CompletableDeferred<Unit>()
        val gateB = CompletableDeferred<Unit>()
        val callsA = AtomicInteger(0)
        val callsB = AtomicInteger(0)

        // CE-4.2: SiteId("a") + "b:like" must NOT collide with SiteId("a:b") + "like".
        val d1 = async {
            gate.withWriteAction(SiteId("a"), "b:like") {
                callsA.incrementAndGet()
                gateA.await()
                "result-A"
            }
        }
        val d2 = async {
            gate.withWriteAction(SiteId("a:b"), "like") {
                callsB.incrementAndGet()
                gateB.await()
                "result-B"
            }
        }
        gateA.complete(Unit)
        gateB.complete(Unit)
        assertEquals("result-A", d1.await())
        assertEquals("result-B", d2.await())
        assertEquals(1, callsA.get())
        assertEquals(1, callsB.get())

        // CE-4.1: sequential invocations of same key always execute fresh block.
        val seqCalls = AtomicInteger(0)
        val r1 = gate.withWriteAction(SiteId.V2EX, "toggle:1") { seqCalls.incrementAndGet() }
        val r2 = gate.withWriteAction(SiteId.V2EX, "toggle:1") { seqCalls.incrementAndGet() }
        assertEquals(1, r1)
        assertEquals(2, r2)
    }

    @Test
    fun readPermits_respectPerSiteConcurrencyLimit_andRecoverFromCancellation() = runTest {
        val gate = SiteTrafficGate(clock = { 1_000L }, maxConcurrentReads = 2)
        val active = AtomicInteger(0)
        val maxSeen = AtomicInteger(0)

        val jobs = (1..12).map { i ->
            async {
                gate.withReadPermit(SiteId.V2EX) {
                    val cur = active.incrementAndGet()
                    maxSeen.accumulateAndGet(cur, ::maxOf)
                    kotlinx.coroutines.yield()
                    active.decrementAndGet()
                    i
                }
            }
        }
        assertEquals((1..12).toList(), jobs.awaitAll())
        assertTrue("max concurrent reads exceeded limit: ${maxSeen.get()}", maxSeen.get() <= 2)

        // Cancelled leader hands over cleanly to active follower.
        val started = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<Unit>()
        val leaderCalls = AtomicInteger(0)
        val leader = launch {
            gate.withWriteAction(SiteId.V2EX, "reply:1") {
                leaderCalls.incrementAndGet()
                started.complete(Unit)
                hold.await()
            }
        }
        started.await()
        val follower = async {
            gate.withWriteAction(SiteId.V2EX, "reply:1") {
                leaderCalls.incrementAndGet()
                "follower-won"
            }
        }
        kotlinx.coroutines.yield()
        leader.cancelAndJoin()
        assertEquals("follower-won", follower.await())
        assertEquals(2, leaderCalls.get())
    }

    @Test
    fun nestedThreadRequestTag_preservesOuterTagAfterInnerCompletes() {
        val gen = SiteSessionGeneration { 1_000L }
        val outer = RequestSessionTag(SiteId.V2EX, sessionGen = 0L, clearanceGen = 0L)
        val inner = RequestSessionTag(SiteId.LINUX_DO, sessionGen = 0L, clearanceGen = 0L)

        val prevOuter = gen.pushThreadRequestTag(outer)
        try {
            val prevInner = gen.pushThreadRequestTag(inner)
            try {
                assertEquals(inner, gen.currentThreadRequestTag())
            } finally {
                gen.restoreThreadRequestTag(prevInner)
            }
            // CE-3.1: outer tag must still be active after inner completes!
            assertEquals(outer, gen.currentThreadRequestTag())
            gen.advanceSessionGen(SiteId.V2EX)
            assertTrue(gen.isCurrentRequestStaleFor(SiteId.V2EX))
        } finally {
            gen.restoreThreadRequestTag(prevOuter)
        }
        assertEquals(null, gen.currentThreadRequestTag())
    }

    @Test
    fun mirrorAwareCookieJar_stripsPathPrefixForMirrorOriginWithSubpath() {
        val cookieStore = SiteCookieStore(
            persistence = InMemorySiteCookiePersistence(),
            webViewBridge = object : SiteWebViewBridge {
                override fun getCookie(url: String): String? = null
                override fun setCookie(url: String, cookieHeader: String) = Unit
                override fun flush() = Unit
            },
        )
        cookieStore.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val config = NetworkExitConfig(mirrorOrigin = "https://mirror.example.com/v2ex")
        val provider = SiteNetworkConfigProvider { config }
        val factory = SiteHttpClientFactory(cookieStore, SiteUserAgentProvider(), provider)
        val jar = factory.createMirrorAwareCookieJar(
            SiteId.V2EX,
            cookieStore.cookieJarFor(SiteId.V2EX),
            provider,
        )

        // CE-3.2: Mirror sets cookie with Path=/v2ex; subsequent requests to /v2ex/t/1 must send it!
        val setUrl = "https://mirror.example.com/v2ex/signin".toHttpUrl()
        val cookie = Cookie.Builder()
            .name("A2")
            .value("mirror-session")
            .hostOnlyDomain("mirror.example.com")
            .path("/v2ex")
            .secure()
            .httpOnly()
            .build()
        jar.saveFromResponse(setUrl, listOf(cookie))

        val loaded = jar.loadForRequest("https://mirror.example.com/v2ex/t/1".toHttpUrl())
        assertEquals(listOf("A2" to "mirror-session"), loaded.map { it.name to it.value })
    }

    @Test
    fun freshClearanceGrace_clampsBackwardClockJump() {
        var now = 100_000L
        val gen = SiteSessionGeneration { now }
        gen.advanceClearanceGen(SiteId.LINUX_DO, newClearance = "fresh-token")
        assertTrue(gen.isInFreshClearanceGrace(SiteId.LINUX_DO))

        // Roll clock backwards by 1 hour: grace must remain bounded to <= 8s from new clock.
        now -= 3_600_000L
        assertTrue(gen.isInFreshClearanceGrace(SiteId.LINUX_DO))
        now += SiteSessionGeneration.FRESH_CLEARANCE_GRACE_MS + 1L
        assertFalse(gen.isInFreshClearanceGrace(SiteId.LINUX_DO))
    }
}
