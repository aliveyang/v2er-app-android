package me.ghui.v2er.v3.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import me.ghui.v2er.v3.core.model.AppSettings
import me.ghui.v2er.v3.core.ui.browser.ExternalLinkOpener
import me.ghui.v2er.v3.feature.auth.GoogleSignInScreen
import me.ghui.v2er.v3.feature.auth.LoginScreen
import me.ghui.v2er.v3.feature.auth.TwoFactorScreen
import me.ghui.v2er.v3.feature.editor.AppendTopicScreen
import me.ghui.v2er.v3.feature.editor.CreateTopicScreen
import me.ghui.v2er.v3.feature.feed.dailyhot.DailyHotScreen
import me.ghui.v2er.v3.feature.feed.home.HomeScreen
import me.ghui.v2er.v3.feature.feed.specialcare.SpecialCareScreen
import me.ghui.v2er.v3.feature.feed.star.StarScreen
import me.ghui.v2er.v3.feature.gallery.GalleryScreen
import me.ghui.v2er.v3.feature.gallery.MyUploadsScreen
import me.ghui.v2er.v3.feature.member.MemberProfileScreen
import me.ghui.v2er.v3.feature.node.NodeTopicScreen
import me.ghui.v2er.v3.feature.notification.NotificationScreen
import me.ghui.v2er.v3.feature.search.SearchScreen
import me.ghui.v2er.v3.feature.settings.DarkModeSettingsScreen
import me.ghui.v2er.v3.feature.settings.FaqScreen
import me.ghui.v2er.v3.feature.settings.NetworkSettingsScreen
import me.ghui.v2er.v3.feature.settings.SettingsScreen
import me.ghui.v2er.v3.feature.settings.VshareScreen
import me.ghui.v2er.v3.feature.settings.WapBrowserScreen
import me.ghui.v2er.v3.feature.topic.TopicScreen

@Composable
fun V2erNavHost(
    navController: NavHostController,
    settings: AppSettings,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val toolbarColor = MaterialTheme.colorScheme.surface.toArgb()

    val safeNavigate: (Any, Boolean) -> Unit = { route, singleTop ->
        val currentState = navController.currentBackStackEntry?.lifecycle?.currentState
        if (currentState == Lifecycle.State.RESUMED) {
            navController.navigate(route) {
                launchSingleTop = singleTop
            }
        }
    }

    val openUrl: (String) -> Unit = { url ->
        val parsed = DeepLinkParser.parse(
            rawUrl = url,
            mirrorOrigin = settings.networkExitConfig.mirrorOrigin,
        )
        if (parsed != null) {
            safeNavigate(parsed.route, true)
        } else {
            ExternalLinkOpener.open(
                context = context,
                url = url,
                useBuiltInBrowser = settings.useBuiltInBrowser,
                toolbarColor = toolbarColor,
                onOpenBuiltInBrowser = { builtInUrl ->
                    safeNavigate(V2erRoute.WapBrowser(url = builtInUrl), true)
                },
            )
        }
    }

    val onTopicClick: (String) -> Unit = { topicId ->
        val id = topicId.trim()
        if (id.isNotEmpty()) {
            safeNavigate(V2erRoute.Topic(topicId = id), true)
        }
    }
    val onNodeClick: (String) -> Unit = { nodeName ->
        val name = nodeName.trim()
        if (name.isNotEmpty()) {
            safeNavigate(V2erRoute.Node(nodeName = name), true)
        }
    }
    val onMemberClick: (String) -> Unit = { username ->
        val user = username.trim()
        if (user.isNotEmpty()) {
            safeNavigate(V2erRoute.Member(username = user), true)
        }
    }
    val onLoginClick: () -> Unit = {
        safeNavigate(V2erRoute.Login, true)
    }
    val onOpenGallery: (List<String>, Int) -> Unit = { urls, index ->
        if (urls.isNotEmpty()) {
            safeNavigate(
                V2erRoute.Gallery(
                    imageUrls = urls,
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

    NavHost(
        navController = navController,
        startDestination = V2erRoute.Home,
        modifier = modifier,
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
        composable<V2erRoute.Home> {
            HomeScreen(
                notificationsContent = {
                    NotificationScreen(
                        showTopBar = false,
                        onTopicClick = onTopicClick,
                        onMemberClick = onMemberClick,
                        onLoginClick = onLoginClick,
                        onOpenUrl = openUrl,
                    )
                },
                onTopicClick = onTopicClick,
                onNodeClick = onNodeClick,
                onMemberClick = onMemberClick,
                onSearchClick = { safeNavigate(V2erRoute.Search, true) },
                onLoginClick = onLoginClick,
                onDailyHotClick = { safeNavigate(V2erRoute.DailyHot, true) },
                onSpecialCareClick = { safeNavigate(V2erRoute.SpecialCare, true) },
                onStarClick = { initialTab -> safeNavigate(V2erRoute.Star(initialTab = initialTab), true) },
                onCreateTopicClick = { safeNavigate(V2erRoute.CreateTopic(initialNodeName = null), true) },
                onSettingsClick = { safeNavigate(V2erRoute.Settings, true) },
                onFaqClick = { safeNavigate(V2erRoute.Faq, true) },
                onVshareClick = { safeNavigate(V2erRoute.Vshare, true) },
                onOpenUrl = openUrl,
            )
        }

        composable<V2erRoute.DailyHot> {
            DailyHotScreen(
                onBackClick = onBack,
                onTopicClick = onTopicClick,
                onNodeClick = onNodeClick,
                onMemberClick = onMemberClick,
            )
        }

        composable<V2erRoute.SpecialCare> {
            SpecialCareScreen(
                onBackClick = onBack,
                onTopicClick = onTopicClick,
                onNodeClick = onNodeClick,
                onMemberClick = onMemberClick,
                onLoginClick = onLoginClick,
            )
        }

        composable<V2erRoute.Star> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.Star>()
            StarScreen(
                onBackClick = onBack,
                onTopicClick = onTopicClick,
                onNodeClick = onNodeClick,
                onMemberClick = onMemberClick,
                onLoginClick = onLoginClick,
                initialTab = route.initialTab,
            )
        }

        composable<V2erRoute.Search> {
            SearchScreen(
                onBackClick = onBack,
                onTopicClick = onTopicClick,
            )
        }

        composable<V2erRoute.Topic> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.Topic>()
            TopicScreen(
                topicId = route.topicId,
                onBack = onBack,
                onNodeClick = onNodeClick,
                onMemberClick = onMemberClick,
                onAppendClick = { topicId ->
                    navController.navigate(V2erRoute.AppendTopic(topicId = topicId))
                },
                onOpenGallery = onOpenGallery,
                onOpenUrl = openUrl,
                onLoginClick = onLoginClick,
            )
        }

        composable<V2erRoute.Node> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.Node>()
            NodeTopicScreen(
                nodeName = route.nodeName,
                initialPage = route.initialPage,
                onBack = onBack,
                onTopicClick = onTopicClick,
                onMemberClick = onMemberClick,
                onCreateTopicInNode = { nodeName ->
                    navController.navigate(V2erRoute.CreateTopic(initialNodeName = nodeName))
                },
                onLoginClick = onLoginClick,
            )
        }

        composable<V2erRoute.Member> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.Member>()
            MemberProfileScreen(
                username = route.username,
                onBack = onBack,
                onTopicClick = onTopicClick,
                onNodeClick = onNodeClick,
                onOpenUrl = openUrl,
                onLoginClick = onLoginClick,
            )
        }

        composable<V2erRoute.Login> {
            LoginScreen(
                onBack = onBack,
                onLoginSuccess = onBack,
                onTwoFactorRequired = { once ->
                    navController.navigate(V2erRoute.TwoFactor(once = once))
                },
                onGoogleSignIn = { once ->
                    navController.navigate(V2erRoute.GoogleSignIn(once = once))
                },
            )
        }

        composable<V2erRoute.TwoFactor> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.TwoFactor>()
            TwoFactorScreen(
                once = route.once,
                onBack = onBack,
                onLoginSuccess = {
                    if (!navController.popBackStack<V2erRoute.Login>(inclusive = true) &&
                        navController.previousBackStackEntry != null
                    ) {
                        navController.popBackStack()
                    }
                },
            )
        }

        composable<V2erRoute.GoogleSignIn> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.GoogleSignIn>()
            GoogleSignInScreen(
                once = route.once,
                onBack = onBack,
                onLoginSuccess = {
                    if (!navController.popBackStack<V2erRoute.Login>(inclusive = true) &&
                        navController.previousBackStackEntry != null
                    ) {
                        navController.popBackStack()
                    }
                },
            )
        }

        composable<V2erRoute.CreateTopic> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.CreateTopic>()
            CreateTopicScreen(
                initialNodeName = route.initialNodeName,
                onBack = onBack,
                onTopicCreated = { topicId ->
                    navController.navigate(V2erRoute.Topic(topicId = topicId)) {
                        popUpTo<V2erRoute.CreateTopic> { inclusive = true }
                    }
                },
                onLoginClick = onLoginClick,
            )
        }

        composable<V2erRoute.AppendTopic> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.AppendTopic>()
            AppendTopicScreen(
                topicId = route.topicId,
                onBack = onBack,
                onAppended = {
                    if (navController.previousBackStackEntry != null) {
                        navController.popBackStack()
                    }
                },
            )
        }

        composable<V2erRoute.Gallery> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.Gallery>()
            GalleryScreen(
                imageUrls = route.imageUrls,
                initialIndex = route.initialIndex,
                onBack = onBack,
            )
        }

        composable<V2erRoute.MyUploads> {
            MyUploadsScreen(
                onBack = onBack,
                onOpenGallery = onOpenGallery,
            )
        }

        composable<V2erRoute.Settings> {
            SettingsScreen(
                onBack = onBack,
                onOpenDarkModeSettings = { navController.navigate(V2erRoute.DarkModeSettings) },
                onOpenNetworkSettings = { navController.navigate(V2erRoute.NetworkSettings) },
                onOpenMyUploads = { navController.navigate(V2erRoute.MyUploads) },
                onOpenFaq = { navController.navigate(V2erRoute.Faq) },
                onOpenVshare = { navController.navigate(V2erRoute.Vshare) },
                onOpenLogin = onLoginClick,
                onOpenUrl = openUrl,
            )
        }

        composable<V2erRoute.DarkModeSettings> {
            DarkModeSettingsScreen(onBack = onBack)
        }

        composable<V2erRoute.NetworkSettings> {
            NetworkSettingsScreen(onBack = onBack)
        }

        composable<V2erRoute.WapBrowser> { backStackEntry ->
            val route = backStackEntry.toRoute<V2erRoute.WapBrowser>()
            WapBrowserScreen(
                url = route.url,
                title = route.title,
                onBack = onBack,
            )
        }

        composable<V2erRoute.Faq> {
            FaqScreen(
                onBack = onBack,
                onOpenUrl = openUrl,
            )
        }

        composable<V2erRoute.Vshare> {
            VshareScreen(
                onBack = onBack,
                onOpenUrl = openUrl,
            )
        }
    }
}
