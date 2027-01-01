package me.ghui.v2er.v4.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.ui.browser.ExternalLinkOpener
import me.ghui.v2er.v3.feature.gallery.GalleryScreen
import me.ghui.v2er.v3.feature.settings.DarkModeSettingsScreen
import me.ghui.v2er.v3.feature.settings.FaqScreen
import me.ghui.v2er.v3.feature.settings.NetworkSettingsScreen
import me.ghui.v2er.v3.feature.settings.SettingsScreen
import me.ghui.v2er.v3.feature.settings.SiteSettingsScreen
import me.ghui.v2er.v3.feature.settings.WapBrowserScreen
import me.ghui.v2er.v4.core.forum.ForumSite
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.core.network.SiteSessionGeneration
import me.ghui.v2er.v4.feature.forum.ForumBoardTopicsScreen
import me.ghui.v2er.v4.feature.forum.ForumFeedScreen
import me.ghui.v2er.v4.feature.forum.ForumMemberScreen
import me.ghui.v2er.v4.feature.forum.ForumSearchScreen
import me.ghui.v2er.v4.feature.forum.ForumTopicScreen
import me.ghui.v2er.v4.feature.forum.SiteWebAuthScreen

@Composable
fun V4NavHost(
    navController: NavHostController,
    siteRegistry: SiteRegistry,
    challengeBridge: ChallengeBridge,
    settings: AppSettings,
    isDarkTheme: Boolean = false,
    onToggleDarkMode: () -> Unit = {},
    siteSessionGeneration: SiteSessionGeneration? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val toolbarColor = MaterialTheme.colorScheme.surface.toArgb()
    val pendingChallenge by challengeBridge.pendingChallenge.collectAsStateWithLifecycle()

    val safeNavigate: (Any, Boolean) -> Unit = { route, singleTop ->
        val currentState = navController.currentBackStackEntry?.lifecycle?.currentState
        if (currentState == Lifecycle.State.RESUMED) {
            navController.navigate(route) {
                launchSingleTop = singleTop
            }
        }
    }

    val openInBrowser: (String) -> Unit = { url ->
        ExternalLinkOpener.open(
            context = context,
            url = url,
            useBuiltInBrowser = settings.useBuiltInBrowser,
            toolbarColor = toolbarColor,
            onOpenBuiltInBrowser = { builtInUrl ->
                safeNavigate(V4Route.WapBrowser(url = builtInUrl), true)
            },
        )
    }

    val openUrl: (String) -> Unit = { url ->
        val resolved = resolveV4Route(siteRegistry, url)
        if (resolved != null) {
            safeNavigate(resolved, true)
        } else {
            openInBrowser(url)
        }
    }

    val openLogin: (SiteId) -> Unit = { siteId ->
        val site = siteRegistry.find(siteId)
        val loginUrl = site?.auth?.loginWebUrl.orEmpty()
        if (loginUrl.isNotBlank()) {
            val siteName = site?.descriptor?.displayName.orEmpty()
            safeNavigate(
                V4Route.WebAuth(
                    siteId = siteId.value,
                    url = loginUrl,
                    title = if (siteName.isNotBlank()) "登录 $siteName" else "登录",
                ),
                true,
            )
        }
    }

    val openMember: (SiteId, String) -> Unit = { siteId, username ->
        val normalized = username.trim().removePrefix("@")
        if (normalized.isNotEmpty()) {
            safeNavigate(V4Route.Member(siteId = siteId.value, username = normalized), true)
        }
    }

    val openGallery: (List<String>, Int) -> Unit = { urls, index ->
        if (urls.isNotEmpty()) {
            val galleryId = GallerySessionStore.put(urls)
            safeNavigate(
                V4Route.Gallery(
                    galleryId = galleryId,
                    initialIndex = index.coerceIn(0, urls.lastIndex),
                ),
                true,
            )
        }
    }

    val onBack: () -> Unit = {
        val currentState = navController.currentBackStackEntry?.lifecycle?.currentState
        if (currentState == Lifecycle.State.RESUMED && navController.previousBackStackEntry != null) {
            navController.popBackStack()
        }
    }

    // 登录/验证完成或返回回调可能发生在页面短暂非 RESUMED 状态，不能复用带 RESUMED 防抖的 onBack；
    // 通过校验栈顶仍是 V4Route.WebAuth 保证幂等，避免重复触发误弹下层页面。
    val onWebAuthExit: () -> Unit = {
        val isWebAuthTop = runCatching {
            navController.currentBackStackEntry?.toRoute<V4Route.WebAuth>()
        }.getOrNull() != null
        if (isWebAuthTop && navController.previousBackStackEntry != null) {
            navController.popBackStack()
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        NavHost(
            navController = navController,
            startDestination = V4Route.Home,
            modifier = Modifier.fillMaxSize(),
            enterTransition = {
                slideInHorizontally(animationSpec = tween(240)) { it / 6 } + fadeIn(animationSpec = tween(240))
            },
            exitTransition = {
                slideOutHorizontally(animationSpec = tween(240)) { -it / 12 } + fadeOut(animationSpec = tween(180))
            },
            popEnterTransition = {
                slideInHorizontally(animationSpec = tween(240)) { -it / 12 } + fadeIn(animationSpec = tween(240))
            },
            popExitTransition = {
                slideOutHorizontally(animationSpec = tween(240)) { it / 6 } + fadeOut(animationSpec = tween(180))
            },
        ) {
            composable<V4Route.Home> {
                ForumFeedScreen(
                    isDarkTheme = isDarkTheme,
                    onToggleDarkMode = onToggleDarkMode,
                    onTopicClick = { siteId, topicId ->
                        safeNavigate(V4Route.Topic(siteId = siteId.value, topicId = topicId), true)
                    },
                    onTopicFloorClick = { siteId, topicId, floor ->
                        safeNavigate(
                            V4Route.Topic(
                                siteId = siteId.value,
                                topicId = topicId,
                                initialFloor = floor,
                            ),
                            true,
                        )
                    },
                    onBoardClick = { siteId, boardId, boardName ->
                        if (boardId.isNotBlank()) {
                            safeNavigate(
                                V4Route.BoardTopics(
                                    siteId = siteId.value,
                                    boardId = boardId,
                                    boardName = boardName,
                                ),
                                true,
                            )
                        }
                    },
                    onMemberClick = openMember,
                    onSearchClick = { siteId ->
                        safeNavigate(V4Route.Search(siteId = siteId.value), true)
                    },
                    onOpenUrl = openUrl,
                    onLoginClick = openLogin,
                    onSiteSettingsClick = { siteId ->
                        safeNavigate(V4Route.SiteSettings(siteId = siteId.value), true)
                    },
                    onSettingsClick = { safeNavigate(V4Route.Settings, true) },
                    onFaqClick = { safeNavigate(V4Route.Faq, true) },
                )
            }

            composable<V4Route.Topic> {
                ForumTopicScreen(
                    onBack = onBack,
                    onOpenGallery = openGallery,
                    onOpenUrl = openUrl,
                    onOpenBrowser = openInBrowser,
                    onOpenMember = openMember,
                    onLoginClick = openLogin,
                    onBoardClick = { siteId, boardId, boardName ->
                        if (boardId.isNotBlank()) {
                            safeNavigate(
                                V4Route.BoardTopics(
                                    siteId = siteId.value,
                                    boardId = boardId,
                                    boardName = boardName,
                                ),
                                true,
                            )
                        }
                    },
                )
            }

            composable<V4Route.BoardTopics> {
                ForumBoardTopicsScreen(
                    onBack = onBack,
                    onTopicClick = { siteId, topicId ->
                        safeNavigate(V4Route.Topic(siteId = siteId.value, topicId = topicId), true)
                    },
                    onMemberClick = openMember,
                )
            }

            composable<V4Route.Search> {
                ForumSearchScreen(
                    onBack = onBack,
                    onTopicClick = { siteId, topicId ->
                        safeNavigate(V4Route.Topic(siteId = siteId.value, topicId = topicId), true)
                    },
                    onMemberClick = openMember,
                )
            }

            composable<V4Route.Member> {
                ForumMemberScreen(
                    onBack = onBack,
                    onTopicClick = { siteId, topicId ->
                        safeNavigate(V4Route.Topic(siteId = siteId.value, topicId = topicId), true)
                    },
                    onOpenBrowser = openInBrowser,
                )
            }

            composable<V4Route.WebAuth> { backStackEntry ->
                val route = backStackEntry.toRoute<V4Route.WebAuth>()
                val siteId = SiteId(route.siteId)
                val site = siteRegistry.find(siteId)
                val authScope = rememberCoroutineScope()
                var authLaunching by remember { mutableStateOf(false) }
                val browserAuthClick: (() -> Unit)? = if (
                    site != null && DiscourseUserApiKeyAuthBridge.supports(site)
                ) {
                    {
                        if (!authLaunching) {
                            authLaunching = true
                            authScope.launch {
                                try {
                                    val authRedirect = "v2er://${context.packageName}/auth/discourse" +
                                        "?siteId=${Uri.encode(siteId.value)}"
                                    val sessionGen = siteSessionGeneration?.currentSessionGen(siteId) ?: 0L
                                    val authUrl = withContext(Dispatchers.Default) {
                                        DiscourseUserApiKeyAuthBridge.buildAuthorizeUrl(
                                            site = site,
                                            siteId = siteId,
                                            applicationName = resolveApplicationName(context),
                                            authRedirect = authRedirect,
                                            sessionGen = sessionGen,
                                        )
                                    }
                                    if (!authUrl.isNullOrBlank()) {
                                        val launched = runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)),
                                            )
                                        }.isSuccess
                                        if (!launched) {
                                            openInBrowser(authUrl)
                                        }
                                    }
                                } finally {
                                    authLaunching = false
                                }
                            }
                        }
                    }
                } else {
                    null
                }
                SiteWebAuthScreen(
                    siteId = siteId,
                    url = route.url,
                    title = route.title,
                    challengeRequestId = null,
                    onDone = onWebAuthExit,
                    onCancel = onWebAuthExit,
                    onBrowserAuthClick = browserAuthClick,
                )
            }

            composable<V4Route.Gallery> { backStackEntry ->
                val route = backStackEntry.toRoute<V4Route.Gallery>()
                GalleryScreen(
                    imageUrls = GallerySessionStore.get(route.galleryId),
                    initialIndex = route.initialIndex,
                    onBack = onBack,
                )
            }

            composable<V4Route.Settings> {
                SettingsScreen(
                    onBack = onBack,
                    onOpenDarkModeSettings = { safeNavigate(V4Route.DarkModeSettings, true) },
                    onOpenNetworkSettings = { safeNavigate(V4Route.NetworkSettings, true) },
                    onOpenSiteSettings = { siteId ->
                        safeNavigate(V4Route.SiteSettings(siteId = siteId.value), true)
                    },
                    onOpenFaq = { safeNavigate(V4Route.Faq, true) },
                )
            }

            composable<V4Route.SiteSettings> {
                SiteSettingsScreen(
                    onBack = onBack,
                    onOpenLogin = openLogin,
                )
            }

            composable<V4Route.DarkModeSettings> {
                DarkModeSettingsScreen(onBack = onBack)
            }

            composable<V4Route.NetworkSettings> {
                NetworkSettingsScreen(onBack = onBack)
            }

            composable<V4Route.Faq> {
                FaqScreen(
                    onBack = onBack,
                    onOpenUrl = openUrl,
                )
            }

            composable<V4Route.WapBrowser> { backStackEntry ->
                val route = backStackEntry.toRoute<V4Route.WapBrowser>()
                WapBrowserScreen(
                    url = route.url,
                    title = route.title,
                    onBack = onBack,
                )
            }
        }

        val challenge = pendingChallenge
        if (challenge != null) {
            val parentOwner = LocalViewModelStoreOwner.current
            key(challenge.id) {
                val scopedOwner = remember(challenge.id, parentOwner) {
                    ScopedChallengeViewModelStoreOwner(parentOwner)
                }
                DisposableEffect(scopedOwner) {
                    onDispose { scopedOwner.clear() }
                }
                CompositionLocalProvider(LocalViewModelStoreOwner provides scopedOwner) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        SiteWebAuthScreen(
                            siteId = challenge.siteId,
                            url = challenge.url,
                            title = challenge.reason.ifBlank { "安全验证" },
                            challengeRequestId = challenge.id,
                            onDone = {},
                            onCancel = {
                                challengeBridge.completeChallenge(challenge.id, succeeded = false)
                            },
                            viewModel = hiltViewModel(),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 为每次过盾弹窗提供独立的 [ViewModelStore]，弹窗关闭时随 [DisposableEffect] 立即清理，
 * 既避免多站点排队复用旧状态，又避免在 Activity 级 ViewModelStore 中永久泄漏。
 */
private class ScopedChallengeViewModelStoreOwner(
    private val parent: ViewModelStoreOwner?,
) : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    override val viewModelStore: ViewModelStore = ViewModelStore()

    override val defaultViewModelProviderFactory: ViewModelProvider.Factory
        get() = (parent as? HasDefaultViewModelProviderFactory)?.defaultViewModelProviderFactory
            ?: ViewModelProvider.NewInstanceFactory()

    override val defaultViewModelCreationExtras: CreationExtras
        get() = (parent as? HasDefaultViewModelProviderFactory)?.defaultViewModelCreationExtras
            ?: CreationExtras.Empty

    fun clear() {
        viewModelStore.clear()
    }
}

private fun resolveApplicationName(context: Context): String {
    val label = runCatching {
        context.applicationInfo.loadLabel(context.packageManager).toString()
    }.getOrNull()
    return label?.takeIf { it.isNotBlank() } ?: "v2er"
}

/**
 * `:app` 不直接依赖 `:engine:discourse`，通过反射桥接 Discourse 站点的 User API Key 授权能力。
 * 引擎侧相关类已标注 `@Serializable(with = ...)`，以复用 `app/proguard-rules.pro` 的 keep 规则。
 */
object DiscourseUserApiKeyAuthBridge {

    data class RedirectResult(
        val success: Boolean,
        val message: String,
    )

    fun supports(site: ForumSite?): Boolean = authService(site) != null

    fun buildAuthorizeUrl(
        site: ForumSite,
        siteId: SiteId,
        applicationName: String,
        authRedirect: String,
        sessionGen: Long,
    ): String? = runCatching {
        val service = authService(site) ?: return@runCatching null
        val method = service.javaClass.getMethod(
            "buildAuthorizeUrl",
            String::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Long::class.javaPrimitiveType!!,
        )
        method.invoke(
            service,
            siteId.value,
            site.descriptor.baseUrl,
            applicationName,
            authRedirect,
            sessionGen,
        ) as? String
    }.getOrNull()

    fun handleAuthRedirect(
        site: ForumSite,
        redirectUrl: String,
        sessionGen: Long,
    ): RedirectResult {
        return try {
            val service = authService(site)
                ?: return RedirectResult(false, "当前站点不支持浏览器授权")
            val method = service.javaClass.getMethod(
                "handleAuthRedirect",
                String::class.java,
                Long::class.javaPrimitiveType!!,
            )
            val result = method.invoke(service, redirectUrl, sessionGen)
                ?: return RedirectResult(false, "授权回调处理失败")
            val success = result.javaClass.getMethod("getSuccess").invoke(result) as? Boolean ?: false
            val message = result.javaClass.getMethod("getMessage").invoke(result) as? String ?: ""
            RedirectResult(success, message)
        } catch (_: Throwable) {
            RedirectResult(false, "授权回调处理失败")
        }
    }

    private fun authService(site: ForumSite?): Any? {
        if (site == null) return null
        return runCatching {
            site.javaClass.getMethod("getUserApiKeyAuth").invoke(site)
        }.getOrNull()
    }
}
