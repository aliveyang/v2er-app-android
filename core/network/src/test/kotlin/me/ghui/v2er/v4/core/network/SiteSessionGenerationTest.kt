package me.ghui.v2er.v4.core.network

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class SiteSessionGenerationTest {

    @Test
    fun generations_areIsolatedPerSite_andGraceWindowExpiresAfterEightSeconds() {
        var now = 1_000L
        val generations = SiteSessionGeneration { now }

        assertEquals(0L, generations.currentSessionGen(SiteId.V2EX))
        assertEquals(1L, generations.advanceSessionGen(SiteId.V2EX))
        assertEquals(2L, generations.advanceSessionGen(SiteId.V2EX))
        assertEquals(0L, generations.currentSessionGen(SiteId.LINUX_DO))
        assertEquals(2L, generations.currentSessionGen(SiteId.V2EX))

        assertEquals(0L, generations.currentClearanceGen(SiteId.V2EX))
        assertEquals(1L, generations.advanceClearanceGen(SiteId.V2EX, "fresh-ticket"))
        assertTrue(generations.isInFreshClearanceGrace(SiteId.V2EX))
        assertFalse(generations.isInFreshClearanceGrace(SiteId.LINUX_DO))

        now += SiteSessionGeneration.FRESH_CLEARANCE_GRACE_MS - 1
        assertTrue(generations.isInFreshClearanceGrace(SiteId.V2EX))

        now += 1
        assertFalse(generations.isInFreshClearanceGrace(SiteId.V2EX))
    }

    @Test
    fun invalidatedClearanceFingerprints_areBoundedTo32Entries() {
        val generations = SiteSessionGeneration()

        assertFalse(generations.isClearanceChallenged(null))
        assertFalse(generations.isClearanceChallenged("  "))
        generations.markClearanceChallenged("ticket-0")
        assertTrue(generations.isClearanceChallenged("ticket-0"))
        assertFalse(generations.isClearanceChallenged("ticket-1"))

        for (index in 1 until 40) {
            generations.markClearanceChallenged("ticket-$index")
        }
        assertEquals(32, SiteSessionGeneration.MAX_INVALIDATED_CLEARANCES)
        assertFalse(generations.isClearanceChallenged("ticket-0"))
        assertFalse(generations.isClearanceChallenged("ticket-7"))
        assertTrue(generations.isClearanceChallenged("ticket-8"))
        assertTrue(generations.isClearanceChallenged("ticket-39"))
    }

    @Test
    fun clientFor_attachesRequestSessionTag_andDiscardsStaleSessionResponses() {
        val generations = SiteSessionGeneration()
        val store = SiteCookieStore(sessionGeneration = generations)
        val factory = SiteHttpClientFactory(
            cookieStore = store,
            userAgentProvider = SiteUserAgentProvider(),
            proxySelector = null,
            dns = null,
            siteNetworkConfigProvider = null,
            sessionGeneration = generations,
        )

        // A fresh response carries the current generation tag.
        val freshClient = factory.clientFor(SiteId.V2EX, "https://www.v2ex.com")
            .newBuilder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("ok".toResponseBody())
                    .build()
            }
            .build()
        freshClient.newCall(Request.Builder().url("https://www.v2ex.com/").build())
            .execute()
            .use { response ->
                val tag = response.request.tag(RequestSessionTag::class.java)
                assertNotNull(tag)
                assertEquals(SiteId.V2EX, tag!!.siteId)
                assertEquals(0L, tag.sessionGen)
                assertEquals(0L, tag.clearanceGen)
            }

        // Advancing the session generation mid-flight makes the response stale.
        generations.advanceClearanceGen(SiteId.V2EX, "ticket")
        val staleClient = factory.clientFor(SiteId.V2EX, "https://www.v2ex.com")
            .newBuilder()
            .addInterceptor { chain ->
                generations.advanceSessionGen(SiteId.V2EX)
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("stale".toResponseBody())
                    .build()
            }
            .build()
        val error = runCatching {
            staleClient.newCall(Request.Builder().url("https://www.v2ex.com/").build())
                .execute()
                .use { }
        }.exceptionOrNull()
        assertTrue(error is SessionGenerationChangedException)
        assertTrue(error is IOException)
        assertEquals("Session generation changed", error?.message)
    }

    @Test
    fun staleRequest_cookiesAreNotWrittenBackToSiteCookieStore() {
        val generations = SiteSessionGeneration()
        val store = SiteCookieStore(sessionGeneration = generations)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        val factory = SiteHttpClientFactory(
            cookieStore = store,
            userAgentProvider = SiteUserAgentProvider(),
            proxySelector = null,
            dns = null,
            siteNetworkConfigProvider = null,
            sessionGeneration = generations,
        )
        val client = factory.clientFor(SiteId.V2EX, "https://www.v2ex.com")
            .newBuilder()
            .addInterceptor { chain ->
                generations.advanceSessionGen(SiteId.V2EX)
                store.cookieJarFor(SiteId.V2EX).saveFromResponse(
                    "https://www.v2ex.com/".toHttpUrl(),
                    listOf(
                        Cookie.Builder()
                            .name("A2")
                            .value("stale-session")
                            .hostOnlyDomain("www.v2ex.com")
                            .path("/")
                            .build(),
                    ),
                )
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("stale".toResponseBody())
                    .build()
            }
            .build()

        runCatching {
            client.newCall(Request.Builder().url("https://www.v2ex.com/").build())
                .execute()
                .use { }
        }

        assertNull(store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/"))
    }

    @Test
    fun cancelRequestsFor_cancelsInFlightSiteRequests() {
        val server = MockWebServer()
        val requestStarted = CountDownLatch(1)
        val releaseDispatcher = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestStarted.countDown()
                releaseDispatcher.await(5, TimeUnit.SECONDS)
                return MockResponse().setResponseCode(200).setBody("late")
            }
        }
        server.start()
        val executor = Executors.newSingleThreadExecutor()
        try {
            val factory = SiteHttpClientFactory(SiteCookieStore(), SiteUserAgentProvider())
            val client = factory.clientFor(SiteId.V2EX, server.url("/").toString())
            val call = client.newCall(Request.Builder().url(server.url("/slow")).build())
            val future = executor.submit<Boolean> {
                runCatching { call.execute().close() }.isSuccess
            }
            assertTrue(requestStarted.await(5, TimeUnit.SECONDS))

            factory.cancelRequestsFor(SiteId.V2EX)

            assertTrue(call.isCanceled())
            assertFalse(future.get(5, TimeUnit.SECONDS))
        } finally {
            releaseDispatcher.countDown()
            server.shutdown()
            executor.shutdownNow()
        }
    }

    @Test
    fun challengeBridge_staleClearanceGeneration_returnsTrueWithoutShowingChallenge() = runTest {
        val generations = SiteSessionGeneration()
        val bridge = ChallengeBridge(generations)
        generations.advanceClearanceGen(SiteId.V2EX, "old-ticket")
        generations.advanceClearanceGen(SiteId.V2EX, "new-ticket")
        assertEquals(2L, generations.currentClearanceGen(SiteId.V2EX))

        val staleResult = bridge.requestChallenge(
            siteId = SiteId.V2EX,
            url = "https://www.v2ex.com/t/1",
            reason = "cf",
            usedClearanceGen = 1L,
        )

        assertTrue(staleResult)
        assertNull(bridge.pendingChallenge.value)

        // Requests using the current clearance generation still surface a normal challenge.
        val current = async {
            bridge.requestChallenge(
                siteId = SiteId.V2EX,
                url = "https://www.v2ex.com/t/2",
                reason = "cf",
                usedClearanceGen = 2L,
            )
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        bridge.completeChallenge(pending!!.id, true)
        assertTrue(current.await())
    }
}
