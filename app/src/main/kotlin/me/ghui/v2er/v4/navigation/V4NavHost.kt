package me.ghui.v2er.v4.navigation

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.ui.browser.ExternalLinkOpener
import me.ghui.v2er.v3.feature.gallery.GalleryScreen
import me.ghui.v2er.v3.feature.gallery.MyUploadsScreen
import me.ghui.v2er.v3.feature.settings.DarkModeSettingsScreen
import me.ghui.v2er.v3.feature.settings.FaqScreen
import me.ghui.v2er.v3.feature.settings.NetworkSettingsScreen
import me.ghui.v2er.v3.feature.settings.SettingsScreen
import me.ghui.v2er.v3.feature.settings.SiteSettingsScreen
import me.ghui.v2er.v3.feature.settings.WapBrowserScreen
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.SiteRegistry
import me.ghui.v2er.v4.core.network.ChallengeBridge
import me.ghui.v2er.v4.feature.forum.ForumBoardTopicsScreen
import me.ghui.v2er.v4.feature.forum.ForumBoardsScreen
import me.ghui.v2er.v4.feature.forum.ForumFeedScreen
import me.ghui.v2er.v4.feature.forum.ForumMemberScreen
import me.ghui.v2er.v4.feature.forum.ForumNotificationScreen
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

    // 登录/验证完成回调可能发生在页面短暂非 RESUMED 状态，不能复用带 RESUMED 防抖的 onBack。
    val onWebAuthDone: () -> Unit = {
        if (navController.previousBackStackEntry != null) {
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
                    onBoardClick = { siteId, boardId ->
                        navController.navigate(V4Route.BoardTopics(siteId.value, boardId))
                    },
                )
            }

            composable<V4Route.Boards> {
                ForumBoardsScreen(
                    onBack = onBack,
                    onBoardClick = { siteId, board ->
                        safeNavigate(
                            V4Route.BoardTopics(
                                siteId = siteId.value,
                                boardId = board.id,
                                boardName = board.name,
                            ),
                            true,
                        )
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

            composable<V4Route.Notifications> {
                ForumNotificationScreen(
                    onBack = onBack,
                    onOpenTopic = { siteId, topicId, floor ->
                        safeNavigate(
                            V4Route.Topic(
                                siteId = siteId.value,
                                topicId = topicId,
                                initialFloor = floor,
                            ),
                            true,
                        )
                    },
                    onOpenUrl = openUrl,
                    onLoginClick = openLogin,
                )
            }

            composable<V4Route.WebAuth> { backStackEntry ->
                val route = backStackEntry.toRoute<V4Route.WebAuth>()
                SiteWebAuthScreen(
                    siteId = SiteId(route.siteId),
                    url = route.url,
                    title = route.title,
                    challengeRequestId = null,
                    onDone = onWebAuthDone,
                    onCancel = onBack,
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

            composable<V4Route.MyUploads> {
                MyUploadsScreen(
                    onBack = onBack,
                    onOpenGallery = openGallery,
                )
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
            key(challenge.id) {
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
                        viewModel = hiltViewModel(key = "challenge-${challenge.id}"),
                    )
                }
            }
        }
    }
}
