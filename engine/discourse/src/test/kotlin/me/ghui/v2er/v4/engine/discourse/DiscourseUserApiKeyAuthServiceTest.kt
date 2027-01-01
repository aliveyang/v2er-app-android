package me.ghui.v2er.v4.engine.discourse

import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.network.ChallengeDetector
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

class DiscourseUserApiKeyAuthServiceTest {

    private val siteId = SiteId("discourse-test")

    private class RecordingCookieJar : CookieJar {
        private val stored = mutableListOf<Cookie>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            stored.addAll(cookies)
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            stored.filter { it.matches(url) }

        fun value(name: String): String? = stored.lastOrNull { it.name == name }?.value
    }

    private data class ServiceFixture(
        val service: DiscourseUserApiKeyAuthService,
        val http: DiscourseHttpClient,
        val cookieJar: RecordingCookieJar,
        val baseUrl: String,
    )

    private fun newFixture(
        server: MockWebServer,
        clock: () -> Long = System::currentTimeMillis,
        cookieJar: RecordingCookieJar = RecordingCookieJar(),
    ): ServiceFixture {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val client = OkHttpClient.Builder()
            .cookieJar(cookieJar)
            .build()
        val http = DiscourseHttpClient(
            siteId = siteId,
            baseUrl = baseUrl,
            okHttpClient = client,
            challengeDetector = ChallengeDetector(),
        )
        val service = DiscourseUserApiKeyAuthService(
            siteId = siteId,
            baseUrl = baseUrl,
            http = http,
            baseOkHttpClient = client,
            clock = clock,
        )
        return ServiceFixture(service = service, http = http, cookieJar = cookieJar, baseUrl = baseUrl)
    }

    @Test
    fun `full flow decrypts validates opens session without following redirect and revokes key`() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}"
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = authRedirect,
                sessionGen = 3L,
            )

            assertTrue(authorizeUrl.startsWith("${fixture.baseUrl}/user-api-key/new?"))
            val params = parseQuery(authorizeUrl)
            assertEquals("V2er", params["application_name"])
            assertEquals("one_time_password", params["scopes"])
            assertEquals(authRedirect, params["auth_redirect"])
            assertFalse(params["client_id"].isNullOrBlank())
            assertFalse(params["nonce"].isNullOrBlank())
            val publicKeyPem = params["public_key"]
            assertNotNull(publicKeyPem)
            assertTrue(publicKeyPem!!.startsWith("-----BEGIN PUBLIC KEY-----"))

            val callbackUrl = buildCallbackUrl(
                publicKeyPem = publicKeyPem,
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"csrf":"csrf-token-1"}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(302)
                    .setHeader("Location", "${fixture.baseUrl}/")
                    .addHeader("Set-Cookie", "_t=session-cookie; Path=/; HttpOnly"),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"ok":true}"""),
            )

            val result = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 3L)

            assertTrue(result.success)

            val csrfRequest = server.takeRequest()
            assertEquals("GET", csrfRequest.method)
            assertEquals("/session/csrf.json", csrfRequest.path)

            val otpRequest = server.takeRequest()
            assertEquals("POST", otpRequest.method)
            assertEquals("/session/otp/abcdef0123456789", otpRequest.path)
            assertEquals("csrf-token-1", otpRequest.getHeader("X-CSRF-Token"))
            assertEquals("XMLHttpRequest", otpRequest.getHeader("X-Requested-With"))

            val revokeRequest = server.takeRequest()
            assertEquals("POST", revokeRequest.method)
            assertEquals("/user-api-key/revoke", revokeRequest.path)
            assertEquals("test-api-key", revokeRequest.getHeader("User-Api-Key"))

            // 302 未被跟随，CookieJar 已持久化 `_t` 会话 Cookie。
            assertEquals("session-cookie", fixture.cookieJar.value("_t"))
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `nonce mismatch is rejected`() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authorizeUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = "tampered-nonce",
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            val result = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)

            assertFalse(result.success)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `redirect older than five minutes is rejected`() {
        val server = MockWebServer()
        server.start()
        try {
            var now = 1_000_000L
            val fixture = newFixture(server, clock = { now })
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authorizeUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            now += DiscourseUserApiKeyAuthService.TTL_MS + 1

            val result = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)

            assertFalse(result.success)
            assertTrue(result.message.contains("超时"))
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `callback can only be consumed once`() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authorizeUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"csrf":"csrf-token-1"}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"success":true}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"ok":true}"""),
            )

            val first = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)
            assertTrue(first.success)
            assertEquals(3, server.requestCount)

            val replay = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)
            assertFalse(replay.success)
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `session generation change rejects callback and consumes pending`() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 5L,
            )
            val params = parseQuery(authorizeUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            val mismatched = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 6L)
            assertFalse(mismatched.success)
            assertEquals(0, server.requestCount)

            val afterConsume = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 5L)
            assertFalse(afterConsume.success)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `invalid one time password is rejected and api key is still revoked`() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authorizeUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "not-hex-token",
                extraQuery = "siteId=${siteId.value}",
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"ok":true}"""),
            )

            val result = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)

            assertFalse(result.success)
            val revokeRequest = server.takeRequest()
            assertEquals("/user-api-key/revoke", revokeRequest.path)
            assertEquals("test-api-key", revokeRequest.getHeader("User-Api-Key"))
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `callback missing params does not consume pending authorization`() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authorizeUrl)
            val validCallbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            val empty = fixture.service.handleAuthRedirect(
                "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                currentSessionGen = 0L,
            )
            assertFalse(empty.success)
            assertEquals(0, server.requestCount)

            val malformed = fixture.service.handleAuthRedirect(
                "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}&payload=x&oneTimePassword=y",
                currentSessionGen = 0L,
            )
            assertFalse(malformed.success)
            assertEquals(0, server.requestCount)

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"csrf":"csrf-token-1"}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"success":true}"""),
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"ok":true}"""),
            )

            val result = fixture.service.handleAuthRedirect(validCallbackUrl, currentSessionGen = 0L)
            assertTrue(result.success)
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `cancel clears pending authorization`() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authorizeUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = fixture.baseUrl,
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authorizeUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            fixture.service.cancel()

            val result = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)
            assertFalse(result.success)
            assertEquals(0, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun otp302RedirectToLogin_isRejected() {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = server.url("/").toString().trimEnd('/'),
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"csrf":"anon-csrf"}"""))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/login"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

            val result = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)
            assertFalse(result.success)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun otp303SeeOther_succeedsAndClearsAnonymousCsrf() = kotlinx.coroutines.test.runTest {
        val server = MockWebServer()
        server.start()
        try {
            val fixture = newFixture(server)
            val authUrl = fixture.service.buildAuthorizeUrl(
                siteId = siteId,
                baseUrl = server.url("/").toString().trimEnd('/'),
                applicationName = "V2er",
                authRedirect = "v2er://me.ghui.v2er.v4/auth/discourse?siteId=${siteId.value}",
                sessionGen = 0L,
            )
            val params = parseQuery(authUrl)
            val callbackUrl = buildCallbackUrl(
                publicKeyPem = params.getValue("public_key"),
                nonce = params.getValue("nonce"),
                apiKey = "test-api-key",
                oneTimePassword = "abcdef0123456789",
                extraQuery = "siteId=${siteId.value}",
            )

            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"csrf":"anon-csrf"}"""))
            server.enqueue(MockResponse().setResponseCode(303).setHeader("Location", "/"))
            server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

            val result = fixture.service.handleAuthRedirect(callbackUrl, currentSessionGen = 0L)
            assertTrue(result.success)

            // 验证登录后已清除匿名 CSRF，后续请求会重新拉取登录后 CSRF。
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"csrf":"authed-csrf"}"""))
            assertEquals("authed-csrf", fixture.http.ensureCsrfToken(forceRefresh = false))
        } finally {
            server.shutdown()
        }
    }

    private fun parseQuery(url: String): Map<String, String> {
        val rawQuery = URI(url).rawQuery.orEmpty()
        return rawQuery.split('&')
            .filter { it.isNotEmpty() }
            .associate { pair ->
                val index = pair.indexOf('=')
                val name = URLDecoder.decode(pair.substring(0, index), "UTF-8")
                val value = URLDecoder.decode(pair.substring(index + 1), "UTF-8")
                name to value
            }
    }

    private fun buildCallbackUrl(
        publicKeyPem: String,
        nonce: String,
        apiKey: String,
        oneTimePassword: String,
        extraQuery: String = "",
    ): String {
        val publicKey = parsePublicKey(publicKeyPem)
        val payload = """{"key":"$apiKey","nonce":"$nonce"}"""
        val encryptedPayload = encrypt(publicKey, payload)
        val encryptedOneTimePassword = encrypt(publicKey, oneTimePassword)
        val query = buildList {
            if (extraQuery.isNotBlank()) add(extraQuery)
            add("payload=${URLEncoder.encode(encryptedPayload, "UTF-8")}")
            add("oneTimePassword=${URLEncoder.encode(encryptedOneTimePassword, "UTF-8")}")
        }.joinToString("&")
        return "v2er://me.ghui.v2er.v4/auth/discourse?$query"
    }

    private fun parsePublicKey(pem: String): PublicKey {
        val body = pem.lines()
            .filterNot { it.startsWith("-----") }
            .joinToString("")
        val bytes = Base64.getMimeDecoder().decode(body)
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes))
    }

    private fun encrypt(publicKey: PublicKey, value: String): String {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(encrypted)
    }
}
