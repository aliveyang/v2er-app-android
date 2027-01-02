package me.ghui.v2er.v4.core.network

import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v3.core.model.NetworkExitConfig
import me.ghui.v2er.v3.core.network.client.HttpStatusException
import me.ghui.v2er.v3.core.network.client.SensitiveLogRedactor
import me.ghui.v2er.v3.core.network.client.SiteRequestInterceptor
import me.ghui.v2er.v3.core.network.client.awaitBodyResult
import me.ghui.v2er.v4.core.forum.SiteId
import okhttp3.Cookie
import okhttp3.Dns
import okhttp3.FormBody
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

class NetworkSecurityHardeningTest {

    @Test
    fun imageNetworkGuard_blocksLoopbackPrivateLinkLocalAndIpv4MappedAddresses() {
        val blocked = listOf(
            "127.0.0.1",
            "10.0.0.1",
            "172.16.5.10",
            "192.168.1.1",
            "169.254.169.254",
            "100.64.0.1",
            "0.0.0.0",
            "::1",
            "fc00::1",
            "fe80::1",
            "::ffff:127.0.0.1",
            "::ffff:10.0.0.1",
        )
        for (ip in blocked) {
            val addr = InetAddress.getByName(ip)
            assertTrue("Expected $ip to be blocked", ImageNetworkGuard.isBlockedAddress(addr))
        }

        val publicIps = listOf("1.1.1.1", "8.8.8.8", "93.184.216.34", "2606:4700:4700::1111")
        for (ip in publicIps) {
            val addr = InetAddress.getByName(ip)
            assertFalse("Expected $ip to be allowed", ImageNetworkGuard.isBlockedAddress(addr))
        }

        val guardedDns = ImageNetworkGuard.wrapDns(
            delegate = Dns { listOf(InetAddress.getByName("127.0.0.1")) },
        )
        try {
            guardedDns.lookup("internal.test")
            fail("Expected UnknownHostException for loopback address")
        } catch (_: UnknownHostException) {
            // expected
        }
    }

    @Test
    fun imageNetworkGuard_defaultMultiSiteImageClientRejectsLocalhostMockServer() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("secret"))
            val factory = SiteHttpClientFactory(SiteCookieStore(), SiteUserAgentProvider())
            val client = factory.createMultiSiteImageClient()
        try {
            client.newCall(Request.Builder().url(server.url("/uploads/a.png")).build()).execute().use { }
            fail("Expected SSRF guard to block localhost image request")
        } catch (_: BlockedImageTargetException) {
            // expected (blocked before DNS / proxy dispatch)
        } catch (_: UnknownHostException) {
            // also acceptable
        }
        assertEquals(0, server.requestCount)
    } finally {
        server.shutdown()
    }
}

    @Test
    fun imageNetworkGuard_blocksEncodedTraversalPathsAndLocalhostEvenWhenLocalProxyConfigured() {
        assertFalse(ImageNetworkGuard.isAllowedImageCookiePath("/uploads/..%2fsignout"))
        assertFalse(ImageNetworkGuard.isAllowedImageCookiePath("/uploads/%2e%2e/signout"))
        assertFalse(ImageNetworkGuard.isAllowedImageCookiePath("/uploads/a%5cb.png"))
        assertTrue(ImageNetworkGuard.isAllowedImageCookiePath("/uploads/default/original/1.png"))

        val provider = SiteNetworkConfigProvider {
            NetworkExitConfig(
                proxyEnabled = true,
                proxyHost = "127.0.0.1",
                proxyPort = 7897,
            )
        }
        val factory = SiteHttpClientFactory(
            cookieStore = SiteCookieStore(),
            userAgentProvider = SiteUserAgentProvider(),
            siteNetworkConfigProvider = provider,
        )
        val client = factory.createMultiSiteImageClient()
        for (evilUrl in listOf(
            "http://127.0.0.1:7897/internal.png",
            "https://169.254.169.254/latest/meta-data.png",
            "https://localhost/admin.png",
            "https://0177.0.0.1/octal-loopback.png",
            "https://1.1.1.1:22/ssh.png",
            "http://93.184.216.34:25/smtp.png",
        )) {
            try {
                client.newCall(Request.Builder().url(evilUrl).build()).execute().use { }
                fail("Expected $evilUrl to be blocked even with local proxy configured")
            } catch (_: BlockedImageTargetException) {
                // expected
            }
        }
        // 公网常规/高位图床端口允许通过 URL 校验
        ImageNetworkGuard.validateTargetUrl("https://93.184.216.34:8443/pic.png".toHttpUrl())
    }

    @Test
    fun imageNetworkGuard_blocksDirectImageRequestToPrivateDomainProxyHost() {
        val provider = SiteNetworkConfigProvider {
            NetworkExitConfig(
                proxyEnabled = true,
                proxyHost = "proxy.lan",
                proxyPort = 7897,
            )
        }
        val factory = SiteHttpClientFactory(
            cookieStore = SiteCookieStore(),
            userAgentProvider = SiteUserAgentProvider(),
            proxySelector = null,
            dns = Dns { hostname ->
                when (hostname.lowercase()) {
                    "proxy.lan" -> listOf(
                        InetAddress.getByName("192.168.1.10"),
                        InetAddress.getByName("93.184.216.34"),
                    )
                    else -> listOf(InetAddress.getByName("93.184.216.34"))
                }
            },
            siteNetworkConfigProvider = provider,
        )
        val client = factory.createMultiSiteImageClient()
        try {
            client.newCall(Request.Builder().url("http://proxy.lan:7897/secret.png").build()).execute().use { }
            fail("Expected private domain proxy host target to be blocked")
        } catch (_: BlockedImageTargetException) {
            // expected
        }
    }

    @Test
    fun siteImageInterceptor_blocksCookiesOnNonImagePathsAndCrossSiteRedirects() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.LINUX_DO, "https://linux.do")
        store.cookieJarFor(SiteId.LINUX_DO).saveFromResponse(
            "https://linux.do/".toHttpUrl(),
            listOf(
                Cookie.Builder()
                    .name("_t")
                    .value("linux-session")
                    .hostOnlyDomain("linux.do")
                    .path("/")
                    .secure()
                    .httpOnly()
                    .build(),
            ),
        )
        val interceptor = SiteImageInterceptor(store, SiteUserAgentProvider())

        fun capture(url: String, initialSite: SiteId?): Request {
            var captured: Request? = null
            val client = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .tag(ImageInitialSiteTag::class.java, ImageInitialSiteTag(initialSite))
                            .build(),
                    )
                }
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

        // 同站图片路径允许携带 Cookie
        val allowed = capture("https://linux.do/uploads/default/original/1.png", SiteId.LINUX_DO)
        assertEquals("_t=linux-session", allowed.header("Cookie"))
        assertEquals("image", allowed.header("Sec-Fetch-Dest"))

        // 同站非图片路径（如 /t/123 或 /session/logout）严禁携带 Cookie
        val nonImage = capture("https://linux.do/t/123", SiteId.LINUX_DO)
        assertNull(nonImage.header("Cookie"))

        // 第三方站点重定向回站内图片路径（initialSite = null 或其他站点）严禁携带 Cookie
        val fromExternal = capture("https://linux.do/uploads/default/original/1.png", null)
        assertNull(fromExternal.header("Cookie"))

        val fromOtherSite = capture("https://linux.do/uploads/default/original/1.png", SiteId.V2EX)
        assertNull(fromOtherSite.header("Cookie"))
    }

    @Test
    fun siteRequestInterceptor_blocksCrossOrigin307PostRedirectToPreventBodyLeak() {
        val originServer = MockWebServer()
        val evilServer = MockWebServer()
        originServer.start()
        evilServer.start()
        try {
            originServer.enqueue(
                MockResponse()
                    .setResponseCode(307)
                    .addHeader("Location", evilServer.url("/steal").toString()),
            )
            evilServer.enqueue(MockResponse().setResponseCode(200).setBody("STOLEN"))

            val client = OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(SiteRequestInterceptor(NetworkExitConfig()))
                .build()

            val request = Request.Builder()
                .url(originServer.url("/t/123"))
                .post(FormBody.Builder().add("once", "secret-once").add("content", "hello").build())
                .build()

            client.newCall(request).execute().use { response ->
                assertEquals(307, response.code)
            }
            assertEquals(0, evilServer.requestCount)
        } finally {
            originServer.shutdown()
            evilServer.shutdown()
        }
    }

    @Test
    fun okHttpCallExt_enforcesMaxBodyBytesAndStripsQueryFromHttpStatusException() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("A".repeat(2048)))
            server.enqueue(MockResponse().setResponseCode(403).setBody("forbidden"))
            val client = OkHttpClient()

            try {
                client.newCall(Request.Builder().url(server.url("/huge")).build())
                    .awaitBodyResult(maxBytes = 1024L)
                fail("Expected IOException when body exceeds limit")
            } catch (e: IOException) {
                assertTrue(e.message.orEmpty().contains("exceeds limit"))
            }

            try {
                client.newCall(Request.Builder().url(server.url("/thank/topic/1?once=supersecret")).build())
                    .awaitBodyResult()
                fail("Expected HttpStatusException")
            } catch (e: HttpStatusException) {
                assertEquals(403, e.code)
                assertFalse("Exception message must not contain query/once", e.message.orEmpty().contains("supersecret"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun siteCookieStore_mirrorHostDoesNotPolluteSharedHostingSuffix() {
        val store = SiteCookieStore()
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        store.setSiteMirrorHost(SiteId.V2EX, "https://www.pages.dev")

        assertEquals(SiteId.V2EX, store.findSiteIdForHost("www.pages.dev"))
        assertNull(store.findSiteIdForHost("other.pages.dev"))
        assertNull(store.findSiteIdForHost("pages.dev"))
    }

    @Test
    fun siteCookieStore_delayedHydrationDoesNotOverwriteNewerInMemoryCookie() {
        var failLoad = true
        val persisted = mutableListOf(
            "@host=www.v2ex.com\tA2=old-disk-token; Path=/; Secure; HttpOnly; Max-Age=3600",
            "@host=www.v2ex.com\tV2EX_TAB=tech; Path=/; Secure; Max-Age=3600",
        )
        val persistence = object : SiteCookiePersistence {
            override fun load(siteId: SiteId): List<String> {
                if (failLoad) throw IllegalStateException("Keystore transiently locked")
                return persisted.toList()
            }

            override fun save(siteId: SiteId, serializedCookies: List<String>) {
                persisted.clear()
                persisted.addAll(serializedCookies)
            }

            override fun clear(siteId: SiteId) {
                persisted.clear()
            }
        }

        val store = SiteCookieStore(persistence = persistence)
        store.registerSiteHost(SiteId.V2EX, "https://www.v2ex.com")
        // 1. 首次读取失败（Keystore 不可用），随后新会话写入内存 Cookie
        assertNull(store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/"))
        store.cookieJarFor(SiteId.V2EX).saveFromResponse(
            "https://www.v2ex.com/".toHttpUrl(),
            listOf(
                Cookie.Builder()
                    .name("A2")
                    .value("new-memory-token")
                    .hostOnlyDomain("www.v2ex.com")
                    .path("/")
                    .secure()
                    .httpOnly()
                    .build(),
            ),
        )
        // 2. Keystore 恢复，延迟 hydrate 触发时不应以旧盘值覆盖新内存值，同时保留磁盘其他 Cookie 并补落盘避免重启丢失
        failLoad = false
        val header = store.getCookieHeader(SiteId.V2EX, "https://www.v2ex.com/").orEmpty()
        assertTrue("Expected newer in-memory A2 token, was: $header", header.contains("A2=new-memory-token"))
        assertTrue("Expected non-conflicting disk cookie to be preserved, was: $header", header.contains("V2EX_TAB=tech"))
        assertFalse("Old disk A2 token must not overwrite newer memory token", header.contains("A2=old-disk-token"))
        store.flushPersistence(SiteId.V2EX)
        assertTrue(
            "Delayed hydration must persist newer in-memory cookie back to disk",
            persisted.any { it.contains("A2=new-memory-token") },
        )
        assertTrue(
            "Non-conflicting disk cookie must remain persisted",
            persisted.any { it.contains("V2EX_TAB=tech") },
        )
        assertFalse(
            "Stale disk cookie must not remain after newer in-memory cookie is persisted",
            persisted.any { it.contains("A2=old-disk-token") },
        )
    }

    @Test
    fun sensitiveLogRedactor_redactsPb3SessionUserApiKeyAndBasicInline() {
        val redacted = SensitiveLogRedactor.redact(
            "PB3_SESSION=abc123&user_api_key=key999 Basic dXNlcjpwYXNz",
        )
        assertFalse(redacted.contains("abc123"))
        assertFalse(redacted.contains("key999"))
        assertFalse(redacted.contains("dXNlcjpwYXNz"))
    }
}
