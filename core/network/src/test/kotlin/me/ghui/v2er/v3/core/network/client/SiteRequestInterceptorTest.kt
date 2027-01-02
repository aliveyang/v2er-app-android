package me.ghui.v2er.v3.core.network.client

import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v4.core.network.SiteHttpClientFactory
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Proxy
import java.net.URI

class SiteRequestInterceptorTest {

    @Test
    fun sensitiveLogRedactor_redactsCredentialsTokensCookiesAndOnce() {
        val authLine = SensitiveLogRedactor.redact("Authorization: Bearer secret_v2_token_12345")
        assertTrue(authLine.contains("Bearer <REDACTED>"))
        assertFalse(authLine.contains("secret_v2_token_12345"))

        val cookieLine = SensitiveLogRedactor.redact("Cookie: A2=abc123; PB3_SESSION=xyz789")
        assertEquals("Cookie: <REDACTED>", cookieLine)

        val setCookieLine = SensitiveLogRedactor.redact("Set-Cookie: A2=abc123; Path=/; HttpOnly")
        assertEquals("Set-Cookie: <REDACTED>", setCookieLine)

        val onceQuery = SensitiveLogRedactor.redact("POST /thank/topic/123?once=98765 HTTP/1.1")
        assertTrue(onceQuery.contains("once=<REDACTED>"))
        assertFalse(onceQuery.contains("98765"))

        val signInBody = SensitiveLogRedactor.redact(
            "abc123=myuser&def456=mypassword&once=11223",
            isSignInContext = true,
        )
        assertFalse(signInBody.contains("myuser"))
        assertFalse(signInBody.contains("mypassword"))
        assertFalse(signInBody.contains("11223"))

        val hiddenInput = SensitiveLogRedactor.redact(
            """<input type="hidden" name="once" value="44556" />""",
        )
        assertTrue(hiddenInput.contains("value=\"<REDACTED>\""))
        assertFalse(hiddenInput.contains("44556"))
    }

    @Test
    fun siteEndpoint_rewritesMirrorOriginAndRestoresLogicalUrl() {
        val config = NetworkExitConfig(mirrorOrigin = "https://mirror.example.com/v2")
        val original = Request.Builder()
            .url("https://www.v2ex.com/t/12345?p=2")
            .header("Referer", "https://www.v2ex.com/go/android")
            .header("Origin", "https://www.v2ex.com")
            .build()

        val routed = SiteEndpoint.route(original, config)
        assertEquals("https://mirror.example.com/v2/t/12345?p=2", routed.url.toString())
        assertEquals("https://mirror.example.com/v2/go/android", routed.header("Referer"))
        assertEquals("https://mirror.example.com", routed.header("Origin"))

        val logical = SiteEndpoint.logicalUrl(routed.url, config)
        assertEquals("https://www.v2ex.com/t/12345?p=2", logical.toString())

        val redirected = SiteEndpoint.resolveRedirect(
            logicalRequestUrl = "https://www.v2ex.com/signin".toHttpUrl(),
            routedRequestUrl = "https://mirror.example.com/v2/signin".toHttpUrl(),
            location = "/v2/mission/daily",
            config = config,
        )
        assertEquals("https://www.v2ex.com/mission/daily", redirected.toString())
    }

    @Test
    fun siteRequestInterceptor_followsRedirectAndConvertsPostToGetOn302() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/final"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("OK"))

            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(SiteRequestInterceptor(NetworkExitConfig()))
                .build()

            val request = Request.Builder()
                .url(server.url("/submit"))
                .post(FormBody.Builder().add("once", "123").build())
                .build()

            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("OK", response.body.string())
            }

            val first = server.takeRequest()
            val second = server.takeRequest()
            assertEquals("POST", first.method)
            assertEquals("GET", second.method)
            assertEquals("/final", second.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun siteRequestInterceptor_stripsSensitiveHeadersCrossOrigin() {
        val originServer = MockWebServer()
        val targetServer = MockWebServer()
        originServer.start()
        targetServer.start()
        try {
            val targetUrl = targetServer.url("/landing")
            originServer.enqueue(
                MockResponse().setResponseCode(302).addHeader("Location", targetUrl.toString()),
            )
            targetServer.enqueue(MockResponse().setResponseCode(200).setBody("LANDED"))

            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(SiteRequestInterceptor(NetworkExitConfig()))
                .build()

            val request = Request.Builder()
                .url(originServer.url("/start"))
                .header("Authorization", "Bearer top-secret")
                .header("Origin", originServer.url("/").toString().trimEnd('/'))
                .header("Referer", originServer.url("/start").toString())
                .build()

            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
            }

            val targetReq = targetServer.takeRequest()
            assertNull(targetReq.getHeader("Authorization"))
            assertNull(targetReq.getHeader("Origin"))
            assertNull(targetReq.getHeader("Referer"))
        } finally {
            originServer.shutdown()
            targetServer.shutdown()
        }
    }

    @Test
    fun siteRequestInterceptor_stopsAfterMaxFollowUps() {
        val server = MockWebServer()
        server.start()
        try {
            repeat(SiteRequestInterceptor.MAX_FOLLOW_UPS + 2) {
                server.enqueue(MockResponse().setResponseCode(302).addHeader("Location", "/loop"))
            }

            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(SiteRequestInterceptor(NetworkExitConfig()))
                .build()

            try {
                client.newCall(Request.Builder().url(server.url("/loop")).build()).execute().close()
                fail("Expected ProtocolException for too many redirects")
            } catch (e: ProtocolException) {
                assertTrue(e.message.orEmpty().contains("Too many follow-up requests"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun siteRequestInterceptor_blocksHttpsToHttpDowngrade() {
        val interceptor = SiteRequestInterceptor(NetworkExitConfig())
        val httpsReq = Request.Builder().url("https://www.v2ex.com/start").build()
        val fakeChain = object : okhttp3.Interceptor.Chain {
            override fun request(): Request = httpsReq
            override fun proceed(request: Request): okhttp3.Response =
                okhttp3.Response.Builder()
                    .request(request)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(302)
                    .message("Found")
                    .addHeader("Location", "http://www.v2ex.com/insecure")
                    .body(okhttp3.ResponseBody.EMPTY)
                    .build()

            override fun connection() = null
            override fun call() = throw UnsupportedOperationException()
            override fun connectTimeoutMillis() = 1000
            override fun withConnectTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
            override fun readTimeoutMillis() = 1000
            override fun withReadTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
            override fun writeTimeoutMillis() = 1000
            override fun withWriteTimeout(timeout: Int, unit: java.util.concurrent.TimeUnit) = this
        }

        try {
            interceptor.intercept(fakeChain).close()
            fail("Expected ProtocolException for HTTPS -> HTTP downgrade")
        } catch (e: ProtocolException) {
            assertTrue(e.message.orEmpty().contains("insecure redirect", ignoreCase = true))
        }
    }

    @Test
    fun siteHttpClientFactory_supportsIpv6ProxyLiterals() {
        val config = NetworkExitConfig(
            proxyEnabled = true,
            proxyType = ProxyType.SOCKS5,
            proxyHost = "[::1]",
            proxyPort = 1080,
        )
        val proxies = SiteHttpClientFactory.selectProxy(config, URI.create("https://www.v2ex.com"), null)
        assertEquals(1, proxies.size)
        assertEquals(Proxy.Type.SOCKS, proxies[0].type())
        val addr = proxies[0].address() as InetSocketAddress
        assertEquals("::1", addr.hostString)
        assertEquals(1080, addr.port)
    }

    @Test
    fun siteHttpClientFactory_nonMirrorClient_stripsSensitiveHeadersOnCrossOriginRedirect() {
        val originServer = MockWebServer()
        val targetServer = MockWebServer()
        originServer.start()
        targetServer.start()
        try {
            val targetUrl = targetServer.url("/landing")
            originServer.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", targetUrl.toString()),
            )
            targetServer.enqueue(MockResponse().setResponseCode(200).setBody("ok"))

            val factory = SiteHttpClientFactory(
                cookieStore = me.ghui.v2er.v4.core.network.SiteCookieStore(),
                userAgentProvider = me.ghui.v2er.v4.core.network.SiteUserAgentProvider(),
            )
            val client = factory.clientFor(
                siteId = me.ghui.v2er.v4.core.forum.SiteId("linuxdo-redirect-test"),
                baseUrl = originServer.url("/").toString(),
                supportsMirrorRewrite = false,
            )

            val request = Request.Builder()
                .url(originServer.url("/start"))
                .header("X-CSRF-Token", "secret-csrf")
                .header("Authorization", "Bearer secret-auth")
                .header("User-Api-Key", "secret-uak")
                .header("Origin", originServer.url("/").toString().trimEnd('/'))
                .header("Referer", originServer.url("/start").toString())
                .build()

            client.newCall(request).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("ok", response.body?.string())
            }

            val redirected = targetServer.takeRequest()
            assertNull(redirected.getHeader("X-CSRF-Token"))
            assertNull(redirected.getHeader("Authorization"))
            assertNull(redirected.getHeader("User-Api-Key"))
            assertNull(redirected.getHeader("Origin"))
            assertNull(redirected.getHeader("Referer"))
        } finally {
            originServer.shutdown()
            targetServer.shutdown()
        }
    }
}
