package me.ghui.v2er.v4.feature.forum

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.ghui.v2er.v4.core.data.MultiSitePreferencesStore
import me.ghui.v2er.v4.core.data.SiteSessionCoordinator
import me.ghui.v2er.v4.core.forum.ActionFeedback
import me.ghui.v2er.v4.core.forum.AuthSource
import me.ghui.v2er.v4.core.forum.BoardGroup
import me.ghui.v2er.v4.core.forum.BoardSource
import me.ghui.v2er.v4.core.forum.FeedSource
import me.ghui.v2er.v4.core.forum.FeedTab
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.InMemorySiteRegistry
import me.ghui.v2er.v4.core.forum.PageCursor
import me.ghui.v2er.v4.core.forum.PagedResult
import me.ghui.v2er.v4.core.forum.PostItem
import me.ghui.v2er.v4.core.forum.ReplyDraft
import me.ghui.v2er.v4.core.forum.SiteCapabilities
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.forum.TopicCard
import me.ghui.v2er.v4.core.forum.TopicDetailPage
import me.ghui.v2er.v4.core.forum.TopicSource
import me.ghui.v2er.v4.core.forum.UserAccount
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.InMemorySiteCookiePersistence
import me.ghui.v2er.v4.core.network.SiteCookieStore
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.core.network.SiteUserAgentProvider
import me.ghui.v2er.v4.core.network.SiteWebViewBridge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SiteWebAuthViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `login mode refreshes account only after leaving login page with new cookie`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = ChallengeBridge(generation),
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        viewModel.trackLogin(SiteId.LINUX_DO, "https://linux.do/login")
        webViewCookies["https://linux.do/login"] = "_t=session"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/login",
            initialUrl = "https://linux.do/login",
            loginMode = true,
            challengeRequestId = null,
        )
        advanceUntilIdle()
        assertEquals(0, site.fetchAccountCalls)

        webViewCookies["https://linux.do/latest"] = "_t=session; _forum_session=abc"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/login",
            loginMode = true,
            challengeRequestId = null,
        )
        advanceUntilIdle()
        assertEquals(1, site.fetchAccountCalls)

        // Repeating the same finished page with unchanged cookies must not re-hit refreshAccount.
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/login",
            loginMode = true,
            challengeRequestId = null,
        )
        advanceUntilIdle()
        assertEquals(1, site.fetchAccountCalls)
    }

    @Test
    fun `challenge manual complete without fresh clearance fails verification`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        viewModel.trackChallenge(pending!!.id, SiteId.LINUX_DO, "https://linux.do/latest")

        viewModel.complete(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
            onFinished = {},
        )
        advanceUntilIdle()

        assertFalse(result.await())
        assertNull(bridge.pendingChallenge.value)
        assertEquals(0L, generation.currentClearanceGen(SiteId.LINUX_DO))
    }

    @Test
    fun `challenge manual complete on challenge url does not settle succeeded`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/challenge", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        viewModel.trackChallenge(pending!!.id, SiteId.LINUX_DO, "https://linux.do/challenge")

        webViewCookies["https://linux.do/challenge"] = "cf_clearance=fresh"
        viewModel.complete(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/challenge",
            loginMode = false,
            challengeRequestId = pending.id,
            onFinished = {},
        )
        advanceUntilIdle()

        assertFalse(result.await())
        assertNull(bridge.pendingChallenge.value)
        assertEquals(0L, generation.currentClearanceGen(SiteId.LINUX_DO))
    }

    @Test
    fun `manual complete without baseline rejects preexisting stale clearance`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        webViewCookies["https://linux.do/"] = "cf_clearance=stale-clearance"
        cookieStore.syncFromWebView(SiteId.LINUX_DO, "https://linux.do/")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        viewModel.complete(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending!!.id,
            onFinished = {},
        )
        advanceUntilIdle()

        assertFalse(result.await())
        assertNull(bridge.pendingChallenge.value)
        assertEquals(0L, generation.currentClearanceGen(SiteId.LINUX_DO))
        assertTrue(generation.isClearanceChallenged("stale-clearance"))
    }

    @Test
    fun `challenge page finished with fresh clearance advances generation and settles`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        viewModel.trackChallenge(pending!!.id, SiteId.LINUX_DO, "https://linux.do/latest")

        webViewCookies["https://linux.do/latest"] = "cf_clearance=passed; _t=session"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
        )
        advanceUntilIdle()

        assertTrue(result.await())
        assertNull(bridge.pendingChallenge.value)
        assertEquals(1L, generation.currentClearanceGen(SiteId.LINUX_DO))
    }

    @Test
    fun `challenge baseline marks initial clearance as challenged`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        webViewCookies["https://linux.do/"] = "cf_clearance=stale-clearance"
        cookieStore.syncFromWebView(SiteId.LINUX_DO, "https://linux.do/")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        viewModel.trackChallenge(pending!!.id, SiteId.LINUX_DO, "https://linux.do/latest")
        advanceUntilIdle()

        assertTrue(generation.isClearanceChallenged("stale-clearance"))

        viewModel.cancel(pending.id)
        assertFalse(result.await())
    }

    @Test
    fun `site page domain check accepts site subdomains and rejects third party hosts`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val cookieStore = newCookieStore(mutableMapOf(), SiteId.LINUX_DO, "https://linux.do")
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore),
            challengeBridge = ChallengeBridge(SiteSessionGeneration()),
            ioDispatcher = testDispatcher,
            siteRegistry = env.registry,
        )

        assertTrue(viewModel.isSitePage(SiteId.LINUX_DO, "https://linux.do/latest"))
        assertTrue(viewModel.isSitePage(SiteId.LINUX_DO, "https://www.linux.do/latest"))
        assertFalse(viewModel.isSitePage(SiteId.LINUX_DO, "https://challenges.cloudflare.com/"))
        assertFalse(viewModel.isSitePage(SiteId.LINUX_DO, "https://linux.do.evil.example/"))
    }

    @Test
    fun `challenge auto verification rejects challenged clearance and accepts fresh clearance`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        viewModel.trackChallenge(pending!!.id, SiteId.LINUX_DO, "https://linux.do/latest")
        generation.markClearanceChallenged("blocked-clearance")

        webViewCookies["https://linux.do/latest"] = "cf_clearance=blocked-clearance; _t=session"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
        )
        advanceUntilIdle()

        assertFalse(result.isCompleted)
        assertEquals(0L, generation.currentClearanceGen(SiteId.LINUX_DO))
        assertNotNull(bridge.pendingChallenge.value)

        webViewCookies["https://linux.do/latest"] = "cf_clearance=fresh-clearance; _t=session"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
        )
        advanceUntilIdle()

        assertTrue(result.await())
        assertNull(bridge.pendingChallenge.value)
        assertEquals(1L, generation.currentClearanceGen(SiteId.LINUX_DO))
    }

    @Test
    fun `challenge manual complete rejects challenged clearance`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value
        assertNotNull(pending)
        viewModel.trackChallenge(pending!!.id, SiteId.LINUX_DO, "https://linux.do/latest")
        generation.markClearanceChallenged("blocked-clearance")

        webViewCookies["https://linux.do/latest"] = "cf_clearance=blocked-clearance; _t=session"
        viewModel.complete(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
            onFinished = {},
        )
        advanceUntilIdle()

        assertFalse(result.await())
        assertNull(bridge.pendingChallenge.value)
        assertEquals(0L, generation.currentClearanceGen(SiteId.LINUX_DO))
    }

    @Test
    fun `stale clearance challenge error retries silently without showing challenge`() = runTest {
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        var attempts = 0

        val value = runWithChallengeRetry(bridge, generation, SiteId.LINUX_DO) {
            attempts++
            if (attempts == 1) {
                // Simulate a fresh clearance being installed by another flow while this request was in flight.
                generation.advanceClearanceGen(SiteId.LINUX_DO, "new-clearance")
                throw ForumError.ChallengeRequired(
                    siteId = SiteId.LINUX_DO,
                    challengeUrl = "https://linux.do/latest",
                    reason = "cf",
                )
            }
            "ok"
        }

        assertEquals("ok", value)
        assertEquals(2, attempts)
        assertNull(bridge.pendingChallenge.value)
    }

    @Test
    fun `auto settled challenge followed by manual complete does not poison fresh clearance`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value!!
        viewModel.trackChallenge(pending.id, SiteId.LINUX_DO, "https://linux.do/latest")
        advanceUntilIdle()

        // 1. Auto-settle via onPageFinished with fresh clearance
        webViewCookies["https://linux.do/latest"] = "cf_clearance=brand-new-clearance"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
        )
        advanceUntilIdle()
        assertTrue(result.await())
        assertEquals(1L, generation.currentClearanceGen(SiteId.LINUX_DO))
        assertFalse(generation.isClearanceChallenged("brand-new-clearance"))

        // 2. User taps "完成" after auto-settle: must finish navigation cleanly WITHOUT poisoning brand-new-clearance
        var finishedCalls = 0
        viewModel.complete(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
            onFinished = { finishedCalls++ },
        )
        advanceUntilIdle()

        assertEquals(1, finishedCalls)
        assertFalse(generation.isClearanceChallenged("brand-new-clearance"))
        assertTrue(viewModel.sessionState.value is WebAuthSessionState.Settled)
    }

    @Test
    fun `popup page finished does not cancel main page challenge verification`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/latest", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value!!
        viewModel.trackChallenge(pending.id, SiteId.LINUX_DO, "https://linux.do/latest")
        advanceUntilIdle()

        webViewCookies["https://linux.do/latest"] = "cf_clearance=main-fresh"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/latest",
            initialUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
            isPopup = false,
        )
        // Popup finishes on a challenge/auth URL right away; must NOT cancel the main job.
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/challenge",
            initialUrl = "https://linux.do/latest",
            loginMode = false,
            challengeRequestId = pending.id,
            isPopup = true,
        )
        advanceUntilIdle()

        assertTrue(result.await())
        assertEquals(1L, generation.currentClearanceGen(SiteId.LINUX_DO))
    }

    @Test
    fun `topic url containing login or challenge slug is not treated as challenge page`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val bridge = ChallengeBridge(generation)
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = bridge,
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        val result = async {
            bridge.requestChallenge(SiteId.LINUX_DO, "https://linux.do/t/login-issue/123", "cf")
        }
        runCurrent()
        val pending = bridge.pendingChallenge.value!!
        viewModel.trackChallenge(pending.id, SiteId.LINUX_DO, "https://linux.do/t/login-issue/123")
        advanceUntilIdle()

        webViewCookies["https://linux.do/t/login-issue/123"] = "cf_clearance=passed-on-topic"
        viewModel.onPageFinished(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/t/login-issue/123",
            initialUrl = "https://linux.do/t/login-issue/123",
            loginMode = false,
            challengeRequestId = pending.id,
        )
        advanceUntilIdle()

        assertTrue(result.await())
        assertEquals(1L, generation.currentClearanceGen(SiteId.LINUX_DO))
    }

    @Test
    fun `login complete reports incomplete message instead of closing when not logged in`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = ChallengeBridge(generation),
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        var finishedCalls = 0
        var incompleteMessage: String? = null
        viewModel.complete(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/login",
            loginMode = true,
            challengeRequestId = null,
            onFinished = { finishedCalls++ },
            onIncomplete = { incompleteMessage = it },
        )
        advanceUntilIdle()

        assertEquals(0, finishedCalls)
        assertNotNull(incompleteMessage)
        assertFalse(viewModel.isCompleting.value)
        assertEquals(WebAuthSessionState.Active, viewModel.sessionState.value)

        // Once account resolves, complete closes cleanly.
        site.fetchedAccount = UserAccount(SiteId.LINUX_DO, "u1", "alice")
        viewModel.complete(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/",
            loginMode = true,
            challengeRequestId = null,
            onFinished = { finishedCalls++ },
            onIncomplete = { incompleteMessage = it },
        )
        advanceUntilIdle()

        assertEquals(1, finishedCalls)
        assertEquals(WebAuthSessionState.Settled(succeeded = true), viewModel.sessionState.value)
    }

    @Test
    fun `login finishOnBack refreshes account when cookie present and exits immediately when untouched`() = runTest {
        val site = FakeAuthSite(linuxDoDescriptor())
        site.fetchedAccount = UserAccount(SiteId.LINUX_DO, "u1", "alice")
        val env = TestAuthEnv(listOf(site))
        val webViewCookies = mutableMapOf<String, String>()
        val cookieStore = newCookieStore(webViewCookies, SiteId.LINUX_DO, "https://linux.do")
        val generation = SiteSessionGeneration()
        val viewModel = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = ChallengeBridge(generation),
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )

        // Case 1: User opens login page, anonymous _forum_session is set, then presses Back -> no network refresh.
        viewModel.trackLogin(SiteId.LINUX_DO, "https://linux.do/login")
        advanceUntilIdle()
        webViewCookies["https://linux.do/"] = "_forum_session=anon"
        webViewCookies["https://linux.do/login"] = "_forum_session=anon"
        var exited = 0
        viewModel.finishOnBack(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/login",
            loginMode = true,
            challengeRequestId = null,
            onFinished = { exited++ },
        )
        advanceUntilIdle()
        assertEquals(1, exited)
        assertEquals(0, site.fetchAccountCalls)

        // Case 2: Fresh VM where user logged in via SPA (_t written on canonical root) then presses Back.
        val viewModel2 = SiteWebAuthViewModel(
            cookieStore = cookieStore,
            userAgentProvider = SiteUserAgentProvider(),
            sessionCoordinator = SiteSessionCoordinator(env.registry, env.prefs, cookieStore, generation),
            challengeBridge = ChallengeBridge(generation),
            ioDispatcher = testDispatcher,
            sessionGeneration = generation,
            siteRegistry = env.registry,
        )
        viewModel2.trackLogin(SiteId.LINUX_DO, "https://linux.do/login")
        advanceUntilIdle()
        webViewCookies["https://linux.do/"] = "_t=spa-session; _forum_session=anon"
        viewModel2.finishOnBack(
            siteId = SiteId.LINUX_DO,
            currentUrl = "https://linux.do/login",
            loginMode = true,
            challengeRequestId = null,
            onFinished = { exited++ },
        )
        advanceUntilIdle()
        assertEquals(2, exited)
        assertEquals(1, site.fetchAccountCalls)
    }

    // ---------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------

    private fun newCookieStore(
        webViewCookies: MutableMap<String, String>,
        siteId: SiteId,
        baseUrl: String,
    ): SiteCookieStore {
        val store = SiteCookieStore(
            persistence = InMemorySiteCookiePersistence(),
            webViewBridge = object : SiteWebViewBridge {
                override fun getCookie(url: String): String? = webViewCookies[url]

                override fun setCookie(url: String, cookieHeader: String) = Unit

                override fun flush() = Unit
            },
        )
        store.registerSiteHost(siteId, baseUrl)
        return store
    }

    private class TestAuthEnv(sites: List<ForumSite>) {
        val prefs = MultiSitePreferencesStore(InMemoryPreferencesDataStore())
        val registry: SiteRegistry = InMemorySiteRegistry(sites)
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> get() = state

        override suspend fun updateData(
            transform: suspend (t: Preferences) -> Preferences,
        ): Preferences {
            val updated = transform(state.value)
            state.value = updated
            return updated
        }
    }

    private class FakeAuthSite(
        override val descriptor: SiteDescriptor,
    ) : ForumSite {
        var fetchAccountCalls = 0
        var fetchedAccount: UserAccount? = null

        override val feed: FeedSource = object : FeedSource {
            override suspend fun getTabs(): List<FeedTab> = emptyList()

            override suspend fun getFeed(
                tabId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val topic: TopicSource = object : TopicSource {
            override suspend fun getTopicDetail(
                topicId: String,
                initialFloor: Int?,
            ): TopicDetailPage = error("unused")

            override suspend fun getMorePosts(
                topicId: String,
                cursor: PageCursor,
            ): PagedResult<PostItem> = PagedResult(items = emptyList())

            override suspend fun reply(draft: ReplyDraft): PostItem = error("unused")

            override suspend fun setBookmarked(
                topicId: String,
                bookmarked: Boolean,
            ): ActionFeedback = ActionFeedback(success = true)

            override suspend fun likeTopic(topicId: String): ActionFeedback =
                ActionFeedback(success = true)

            override suspend fun likePost(
                topicId: String,
                postId: String,
            ): ActionFeedback = ActionFeedback(success = true)
        }

        override val boards: BoardSource = object : BoardSource {
            override suspend fun getBoardGroups(forceRefresh: Boolean): List<BoardGroup> = emptyList()

            override suspend fun getBoardTopics(
                boardId: String,
                cursor: PageCursor,
                forceRefresh: Boolean,
            ): PagedResult<TopicCard> = PagedResult(items = emptyList())
        }

        override val auth: AuthSource = object : AuthSource {
            override val loginWebUrl: String = "${descriptor.baseUrl}/login"

            override suspend fun fetchCurrentAccount(): UserAccount? {
                fetchAccountCalls++
                return fetchedAccount
            }

            override suspend fun logout() = Unit
        }
    }

    private companion object {
        fun linuxDoDescriptor(): SiteDescriptor = SiteDescriptor(
            id = SiteId.LINUX_DO,
            displayName = "LINUX DO",
            baseUrl = "https://linux.do",
            engineType = "discourse",
            capabilities = SiteCapabilities(
                supportsTags = true,
                supportsAppendix = false,
                supportsReactions = true,
                supportsQuoteReply = false,
            ),
        )
    }
}
