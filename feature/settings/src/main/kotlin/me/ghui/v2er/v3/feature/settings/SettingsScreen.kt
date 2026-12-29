package me.ghui.v2er.v3.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.ghui.v2er.v3.core.model.DarkModeMode
import me.ghui.v2er.v3.core.model.FontScale
import me.ghui.v2er.v3.core.model.ThemeStyle
import me.ghui.v2er.v3.core.ui.component.V2erTopBar

private const val V2ER_TWITTER_URL = "https://twitter.com/v2er_app"
private const val V2ER_TELEGRAM_URL = "https://t.me/v2er_app"
private const val V2ER_HELP_URL = "https://v2er.app/help"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenDarkModeSettings: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onOpenMyUploads: () -> Unit,
    onOpenFaq: () -> Unit,
    onOpenVshare: () -> Unit,
    onOpenLogin: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    var showThemeStyleDialog by remember { mutableStateOf(false) }
    var showFontScaleDialog by remember { mutableStateOf(false) }
    var showImgurClientIdDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }

    val versionName = remember(context) {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
    }

    LaunchedEffect(Unit) {
        viewModel.refreshCacheSize(context)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = "设置",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            item { SettingsSectionHeader("外观与显示") }

            item {
                SettingsClickRow(
                    title = "主题风格",
                    subtitle = settings.themeStyle.displayLabel(),
                    onClick = { showThemeStyleDialog = true },
                )
            }

            item {
                SettingsClickRow(
                    title = "深色模式",
                    subtitle = when (settings.darkModeConfig.mode) {
                        DarkModeMode.FOLLOW_SYSTEM -> "跟随系统"
                        DarkModeMode.SCHEDULED ->
                            "定时切换（${settings.darkModeConfig.dayStartTime} - ${settings.darkModeConfig.nightStartTime}）"
                        DarkModeMode.ALWAYS_LIGHT -> "始终浅色"
                        DarkModeMode.ALWAYS_DARK -> "始终深色"
                    },
                    onClick = onOpenDarkModeSettings,
                )
            }

            item {
                SettingsClickRow(
                    title = "字体大小",
                    subtitle = settings.fontScale.displayLabel(),
                    onClick = { showFontScaleDialog = true },
                )
            }

            item {
                SettingsSwitchRow(
                    title = "标题最多显示两行",
                    subtitle = "开启后帖子列表标题超长时省略，保持列表紧凑",
                    checked = settings.titleOverviewTwoLines,
                    onCheckedChange = viewModel::updateTitleOverviewTwoLines,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "滑动时自动折叠顶栏",
                    subtitle = "向下滑动列表时收起顶部标题栏以扩大阅读视野",
                    checked = settings.scrollToCollapseTopBar,
                    onCheckedChange = viewModel::updateScrollToCollapseTopBar,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "高亮回复数",
                    subtitle = "使用强调色突出显示帖子回复数量",
                    checked = settings.highlightCommentCount,
                    onCheckedChange = viewModel::updateHighlightCommentCount,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "高亮楼主回复",
                    subtitle = "在帖子评论区高亮标识发帖人的回复",
                    checked = settings.highlightOpReply,
                    onCheckedChange = viewModel::updateHighlightOpReply,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "关闭列表动画",
                    subtitle = "禁用列表项滚动过渡动画",
                    checked = settings.disableListAnimation,
                    onCheckedChange = viewModel::updateDisableListAnimation,
                )
            }

            item { HorizontalDivider() }
            item { SettingsSectionHeader("阅读与交互") }

            item {
                SettingsSwitchRow(
                    title = "启动时自动签到",
                    subtitle = "登录状态下打开应用自动领取每日登录奖励",
                    checked = settings.autoCheckIn,
                    onCheckedChange = viewModel::updateAutoCheckIn,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "长按感谢回复",
                    subtitle = "需要长按确认发送感谢，避免误触消耗铜币",
                    checked = settings.longPressToThank,
                    onCheckedChange = viewModel::updateLongPressToThank,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "默认倒序查看回复",
                    subtitle = "打开帖子时优先从最新回复开始浏览",
                    checked = settings.reverseReplyOrder,
                    onCheckedChange = viewModel::updateReverseReplyOrder,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "隐藏悬浮回复按钮",
                    subtitle = "在帖子详情页隐藏底部快速回复按钮",
                    checked = settings.hideReplyButton,
                    onCheckedChange = viewModel::updateHideReplyButton,
                )
            }

            item {
                SettingsSwitchRow(
                    title = "使用内置浏览器打开链接",
                    subtitle = "关闭时优先使用 Chrome Custom Tabs",
                    checked = settings.useBuiltInBrowser,
                    onCheckedChange = viewModel::updateUseBuiltInBrowser,
                )
            }

            item { HorizontalDivider() }
            item { SettingsSectionHeader("图床与网络") }

            item {
                SettingsClickRow(
                    title = "自定义 Imgur Client-ID",
                    subtitle = settings.imgurClientId.ifBlank { "使用默认配置" },
                    onClick = { showImgurClientIdDialog = true },
                )
            }

            item {
                SettingsClickRow(
                    title = "我的上传",
                    subtitle = "查看或管理 Imgur 本地上传历史",
                    onClick = onOpenMyUploads,
                )
            }

            item {
                SettingsClickRow(
                    title = "网络出口配置",
                    subtitle = uiState.networkExitSummary,
                    onClick = onOpenNetworkSettings,
                )
            }

            item {
                SettingsClickRow(
                    title = "清理缓存",
                    subtitle = if (uiState.isClearingCache) {
                        "正在清理..."
                    } else {
                        "当前图片与内存缓存：${formatCacheSize(uiState.cacheSizeBytes)}"
                    },
                    showArrow = false,
                    onClick = {
                        viewModel.clearCache(context) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("缓存已清理")
                            }
                        }
                    },
                )
            }

            item { HorizontalDivider() }
            item { SettingsSectionHeader("帮助与关于") }

            item {
                SettingsClickRow(
                    title = "常见问题（FAQ）",
                    subtitle = "V2er 使用说明与问题排查",
                    onClick = onOpenFaq,
                )
            }

            item {
                SettingsClickRow(
                    title = "Vshare 资源推荐",
                    subtitle = "社区工具与精选资源",
                    onClick = onOpenVshare,
                )
            }

            item {
                SettingsClickRow(
                    title = "V2er 帮助文档",
                    subtitle = V2ER_HELP_URL,
                    onClick = { onOpenUrl(V2ER_HELP_URL) },
                )
            }

            item {
                SettingsClickRow(
                    title = "Twitter",
                    subtitle = "@v2er_app",
                    onClick = { onOpenUrl(V2ER_TWITTER_URL) },
                )
            }

            item {
                SettingsClickRow(
                    title = "Telegram 群组",
                    subtitle = "t.me/v2er_app",
                    onClick = { onOpenUrl(V2ER_TELEGRAM_URL) },
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("应用版本") },
                    supportingContent = {
                        Text(if (versionName.isNotBlank()) "v$versionName" else "v3")
                    },
                )
            }

            item { HorizontalDivider() }
            item { SettingsSectionHeader("账号") }

            item {
                if (uiState.isLoggedIn) {
                    ListItem(
                        headlineContent = {
                            Text(
                                text = "退出登录",
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        supportingContent = {
                            Text("当前账号：${uiState.session?.username.orEmpty()}")
                        },
                        modifier = Modifier.clickable { showLogoutDialog = true },
                    )
                } else {
                    SettingsClickRow(
                        title = "登录 V2EX",
                        subtitle = "登录后可发帖、回复、感谢、签到及同步收藏",
                        onClick = onOpenLogin,
                    )
                }
            }
        }
    }

    if (showThemeStyleDialog) {
        SingleChoiceDialog(
            title = "主题风格",
            options = ThemeStyle.entries.map { it to it.displayLabel() },
            selected = settings.themeStyle,
            onSelect = { style ->
                viewModel.updateThemeStyle(style)
                showThemeStyleDialog = false
            },
            onDismiss = { showThemeStyleDialog = false },
        )
    }

    if (showFontScaleDialog) {
        SingleChoiceDialog(
            title = "字体大小",
            options = FontScale.entries.map { it to it.displayLabel() },
            selected = settings.fontScale,
            onSelect = { scale ->
                viewModel.updateFontScale(scale)
                showFontScaleDialog = false
            },
            onDismiss = { showFontScaleDialog = false },
        )
    }

    if (showImgurClientIdDialog) {
        ImgurClientIdDialog(
            initialValue = settings.imgurClientId,
            onConfirm = { newId ->
                viewModel.updateImgurClientId(newId)
                showImgurClientIdDialog = false
                coroutineScope.launch {
                    snackbarHostState.showSnackbar("Imgur Client-ID 已保存")
                }
            },
            onDismiss = { showImgurClientIdDialog = false },
        )
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出登录") },
            text = { Text("确定要退出当前 V2EX 账号并清除本地登录 Cookie 吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        viewModel.logout {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("已退出登录")
                            }
                        }
                    },
                ) {
                    Text("退出登录", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp),
    )
}

@Composable
private fun SettingsClickRow(
    title: String,
    subtitle: String? = null,
    showArrow: Boolean = true,
    onClick: () -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = if (showArrow) {
            {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                )
            }
        } else {
            null
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = subtitle?.let { { Text(it) } },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
        },
        modifier = Modifier.clickable { onCheckedChange(!checked) },
    )
}

@Composable
private fun <T> SingleChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                options.forEach { (value, label) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(value) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = value == selected,
                            onClick = { onSelect(value) },
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun ImgurClientIdDialog(
    initialValue: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义 Imgur Client-ID") },
        text = {
            Column {
                Text(
                    text = "留空则使用默认 Client-ID。如遇匿名上传限流，可在 Imgur 开发者后台申请并填入。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text("Client-ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

private fun ThemeStyle.displayLabel(): String = when (this) {
    ThemeStyle.DYNAMIC -> "动态取色（Material You）"
    ThemeStyle.CLASSIC_MONOCHROME -> "经典极简黑白灰"
}

private fun FontScale.displayLabel(): String = when (this) {
    FontScale.SMALL -> "小（88%）"
    FontScale.MEDIUM -> "标准（100%）"
    FontScale.LARGE -> "大（112%）"
    FontScale.EXTRA_LARGE -> "特大（125%）"
}
