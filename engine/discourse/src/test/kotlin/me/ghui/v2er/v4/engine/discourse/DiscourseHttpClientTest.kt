package me.ghui.v2er.v4.engine.discourse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class DiscourseHttpClientTest {

    private val testSiteId = SiteId("linuxdo-test")

    @Test
    fun csrfRefresh_sendsDiscourseBackgroundHeader_withoutDiscoursePresent() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(jsonResponse("""{"csrf":"tok-bg-1"}"""))
            server.enqueue(jsonResponse("""{"ok":true}"""))

            val client = newClient(server)
            client.postJson("/posts.json", JsonObject(emptyMap()))

            val csrfReq = server.takeRequest()
            assertEquals("/session/csrf.json", csrfReq.path)
            assertEquals("true", csrfReq.getHeader("Discourse-Background"))
            assertNull(csrfReq.getHeader("Discourse-Present"))

            val writeReq = server.takeRequest()
            assertEquals("/posts.json", writeReq.path)
            assertEquals("true", writeReq.getHeader("Discourse-Present"))
            assertNull(writeReq.getHeader("Discourse-Background"))
            assertEquals("tok-bg-1", writeReq.getHeader("X-CSRF-Token"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ensureCsrfToken_forceRefresh_deduplicatesWithinWindow() = runTest {
        val server = MockWebServer()
        val csrfHits = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path == "/session/csrf.json") {
                    val count = csrfHits.incrementAndGet()
                    Thread.sleep(60)
                    jsonResponse("""{"csrf":"tok-$count"}""")
                } else {
                    MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            var now = 1_000L
            val client = newClient(server, clock = { now }, csrfRefreshWindowMs = 2_000L)

            val tokens = coroutineScope {
                (1..5).map {
                    async(Dispatchers.IO) {
                        client.ensureCsrfToken(forceRefresh = true)
                    }
                }.awaitAll()
            }

            assertEquals(1, csrfHits.get())
            assertTrue(tokens.all { it == "tok-1" })

            // After the dedupe window expires, a forced refresh fetches a fresh token.
            now += 2_000L
            val refreshed = client.ensureCsrfToken(forceRefresh = true)
            assertEquals(2, csrfHits.get())
            assertEquals("tok-2", refreshed)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun concurrent403BadCsrf_refreshesOnceAndRetriesOnce() = runTest {
        val server = MockWebServer()
        val csrfHits = AtomicInteger(0)
        val postHits = AtomicInteger(0)
        val concurrency = 4
        val allStalePostsArrived = CountDownLatch(concurrency)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/session/csrf.json" -> {
                        val n = csrfHits.incrementAndGet()
                        jsonResponse("""{"csrf":"fresh-$n"}""")
                    }
                    "/posts.json" -> {
                        postHits.incrementAndGet()
                        if (request.getHeader("X-CSRF-Token") == "stale-token") {
                            allStalePostsArrived.countDown()
                            check(allStalePostsArrived.await(5, TimeUnit.SECONDS)) {
                                "Timed out waiting for all $concurrency stale POST requests"
                            }
                            MockResponse()
                                .setResponseCode(403)
                                .setHeader("Content-Type", "application/json")
                                .setBody("""{"errors":["BAD CSRF"]}""")
                        } else {
                            jsonResponse("""{"id":42}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val now = 1_000L
            val client = newClient(server, clock = { now })
            client.seedCsrfToken("stale-token")

            val results = coroutineScope {
                (1..concurrency).map {
                    async(Dispatchers.IO) {
                        client.postJson("/posts.json", JsonObject(emptyMap()))
                    }
                }.awaitAll()
            }

            assertEquals(1, csrfHits.get())
            assertEquals(concurrency * 2, postHits.get())
            assertTrue(results.all { it.contains("42") })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cloudflareChallenge403_doesNotRefreshCsrf_andTripsCircuitBreaker() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            var now = 10_000L
            val client = newClient(server, clock = { now }, cfCooldownMs = 15_000L)
            client.seedCsrfToken("valid-token")

            server.enqueue(cfChallengeResponse(403))

            try {
                client.postJson("/posts.json", JsonObject(emptyMap()))
                fail("Expected ForumError.ChallengeRequired")
            } catch (_: ForumError.ChallengeRequired) {
                // expected
            }
            assertEquals(1, server.requestCount)
            assertEquals("/posts.json", server.takeRequest().path)

            // Subsequent request within cooldown fails fast without touching the server.
            try {
                client.get("/latest.json")
                fail("Expected ForumError.ChallengeRequired during cooldown")
            } catch (_: ForumError.ChallengeRequired) {
                // expected
            }
            assertEquals(1, server.requestCount)

            // After cooldown elapses, request hits the server again.
            now += 15_000L
            server.enqueue(jsonResponse("""{"topic_list":{}}"""))
            val body = client.get("/latest.json")
            assertTrue(body.contains("topic_list"))
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun cloudflareChallenge503_tripsCircuitBreaker_andSurfacesChallengeRequired() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val now = 20_000L
            val client = newClient(server, clock = { now }, cfCooldownMs = 15_000L)
            server.enqueue(cfChallengeResponse(503))

            try {
                client.get("/latest.json")
                fail("Expected ForumError.ChallengeRequired for CF 503")
            } catch (_: ForumError.ChallengeRequired) {
                // expected
            }
            assertEquals(1, server.requestCount)

            try {
                client.ensureCsrfToken(forceRefresh = true)
                fail("Expected ForumError.ChallengeRequired during cooldown")
            } catch (_: ForumError.ChallengeRequired) {
                // expected
            }
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun responseBodyOverLimit_throwsNetworkFailure() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val client = newClient(server, maxResponseBodyBytes = 64L)
            server.enqueue(jsonResponse("""{"data":"${"a".repeat(128)}"}"""))

            try {
                client.get("/latest.json")
                fail("Expected ForumError.NetworkFailure for oversized response body")
            } catch (_: ForumError.NetworkFailure) {
                // expected
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun clearCsrfToken_doesNotClearChallengeCooldown() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val now = 30_000L
            val client = newClient(server, clock = { now }, cfCooldownMs = 15_000L)
            server.enqueue(cfChallengeResponse(403))

            try {
                client.get("/latest.json")
                fail("Expected ForumError.ChallengeRequired")
            } catch (_: ForumError.ChallengeRequired) {
                // expected
            }
            assertEquals(1, server.requestCount)

            client.clearCsrfToken()
            try {
                client.get("/latest.json")
                fail("Expected cooldown to remain active after clearCsrfToken()")
            } catch (_: ForumError.ChallengeRequired) {
                // expected
            }
            assertEquals(1, server.requestCount)

            client.clearChallengeCooldown()
            server.enqueue(jsonResponse("""{"topic_list":{}}"""))
            val body = client.get("/latest.json")
            assertTrue(body.contains("topic_list"))
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun seedCsrfToken_syncsRefreshTimestampWithinWindow() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            var now = 5_000L
            val client = newClient(server, clock = { now }, csrfRefreshWindowMs = 2_000L)
            client.seedCsrfToken("seeded-token")

            // Within window, forceRefresh reuses seeded token without hitting /session/csrf.json.
            val reused = client.ensureCsrfToken(forceRefresh = true)
            assertEquals("seeded-token", reused)
            assertEquals(0, server.requestCount)

            // Once window elapses, forceRefresh fetches a new token.
            now += 2_000L
            server.enqueue(jsonResponse("""{"csrf":"fetched-after-window"}"""))
            val refreshed = client.ensureCsrfToken(forceRefresh = true)
            assertEquals("fetched-after-window", refreshed)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    private fun newClient(
        server: MockWebServer,
        clock: () -> Long = System::currentTimeMillis,
        csrfRefreshWindowMs: Long = DiscourseHttpClient.DEFAULT_CSRF_REFRESH_WINDOW_MS,
        cfCooldownMs: Long = DiscourseHttpClient.DEFAULT_CF_COOLDOWN_MS,
        maxResponseBodyBytes: Long = DiscourseHttpClient.DEFAULT_MAX_RESPONSE_BODY_BYTES,
    ): DiscourseHttpClient = DiscourseHttpClient(
        siteId = testSiteId,
        baseUrl = server.url("/").toString().trimEnd('/'),
        okHttpClient = OkHttpClient(),
        challengeDetector = ChallengeDetector(),
        clock = clock,
        csrfRefreshWindowMs = csrfRefreshWindowMs,
        cfCircuitBreakerCooldownMs = cfCooldownMs,
        maxResponseBodyBytes = maxResponseBodyBytes,
    )

    private fun jsonResponse(body: String): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)

    private fun cfChallengeResponse(code: Int): MockResponse =
        MockResponse()
            .setResponseCode(code)
            .setHeader("Content-Type", "text/html; charset=UTF-8")
            .setHeader("cf-mitigated", "challenge")
            .setBody("<html><title>Just a moment...</title></html>")
}
