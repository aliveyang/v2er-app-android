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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import me.ghui.v2er.v4.core.data.HomeNavTab
import me.ghui.v2er.v4.core.data.StartupSiteMode
import me.ghui.v2er.v4.core.data.StartupSitePolicy
import me.ghui.v2er.v4.core.forum.SiteId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenDarkModeSettings: () -> Unit,
    onOpenNetworkSettings: () -> Unit,
    onOpenSiteSettings: (SiteId) -> Unit,
    onOpenFaq: () -> Unit,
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
    var showBottomTabsDialog by remember { mutableStateOf(false) }
    var showStartupSiteDialog by remember { mutableStateOf(false) }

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
                SettingsClickRow(
                    title = "底部导航栏",
                    subtitle = uiState.bottomTabsSummary,
                    onClick = { showBottomTabsDialog = true },
                )
            }

            item { HorizontalDivider() }
            item { SettingsSectionHeader("站点配置（按站隔离）") }

            items(
                items = uiState.siteSummaries,
                key = { it.siteId.value },
            ) { site ->
                SettingsClickRow(
                    title = site.displayName,
                    subtitle = site.subtitle,
                    onClick = { onOpenSiteSettings(site.siteId) },
                )
            }

            item {
                SettingsClickRow(
                    title = "默认启动站点",
                    subtitle = uiState.startupSiteSummary,
                    onClick = { showStartupSiteDialog = true },
                )
            }

            item { HorizontalDivider() }
            item { SettingsSectionHeader("浏览与全局网络") }

            item {
                SettingsSwitchRow(
                    title = "使用内置浏览器打开链接",
                    subtitle = "关闭时优先使用 Chrome Custom Tabs",
                    checked = settings.useBuiltInBrowser,
                    onCheckedChange = viewModel::updateUseBuiltInBrowser,
                )
            }

            item {
                SettingsClickRow(
                    title = "通用网络出口",
                    subtitle = uiState.globalNetworkSummary,
                    onClick = onOpenNetworkSettings,
                )
            }

            item {
                SettingsClickRow(
                    title = "清理全局图片缓存",
                    subtitle = if (uiState.isClearingCache) {
                        "正在清理..."
                    } else {
                        "当前图片与内存缓存：${formatCacheSize(uiState.cacheSizeBytes)}（不影响各站已读记录）"
                    },
                    showArrow = false,
                    onClick = {
                        viewModel.clearGlobalCache(context) {
                            coroutineScope.launch {
                                snackbarHostState.showSnackbar("全局图片缓存已清理")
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
                    subtitle = "使用说明与问题排查",
                    onClick = onOpenFaq,
                )
            }

            item {
                ListItem(
                    headlineContent = { Text("应用版本") },
                    supportingContent = {
                        Text(if (versionName.isNotBlank()) "v$versionName" else "v4")
                    },
                )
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

    if (showBottomTabsDialog) {
        BottomTabsChoiceDialog(
            selectedTabs = uiState.bottomTabs,
            onConfirm = { nextTabs ->
                viewModel.updateBottomTabs(nextTabs)
                showBottomTabsDialog = false
            },
            onDismiss = { showBottomTabsDialog = false },
        )
    }

    if (showStartupSiteDialog) {
        val enabledSites = uiState.siteSummaries.filter { it.enabled }
        val options = buildList {
            add(StartupSitePolicy(mode = StartupSiteMode.LAST_ACTIVE) to "记住上次访问的站点")
            enabledSites.forEach { site ->
                add(
                    StartupSitePolicy(
                        mode = StartupSiteMode.FIXED,
                        fixedSiteId = site.siteId.value,
                    ) to "始终打开 ${site.displayName}",
                )
            }
        }
        SingleChoiceDialog(
            title = "默认启动站点",
            options = options,
            selected = uiState.startupSitePolicy,
            onSelect = { policy ->
                viewModel.updateStartupSitePolicy(policy)
                showStartupSiteDialog = false
            },
            onDismiss = { showStartupSiteDialog = false },
        )
    }
}

@Composable
private fun BottomTabsChoiceDialog(
    selectedTabs: List<HomeNavTab>,
    onConfirm: (List<HomeNavTab>) -> Unit,
    onDismiss: () -> Unit,
) {
    var draft by remember(selectedTabs) { mutableStateOf(selectedTabs.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自定义底部导航栏") },
        text = {
            Column {
                Text(
                    text = "自由选择要显示的底栏入口（动态为主入口常驻，默认显示前 4 项）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                HomeNavTab.entries.forEach { tab ->
                    val isFeed = tab == HomeNavTab.FEED
                    val checked = isFeed || tab in draft
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isFeed) {
                                draft = if (tab in draft) draft - tab else draft + tab
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            enabled = !isFeed,
                            onCheckedChange = { isChecked ->
                                if (!isFeed) {
                                    draft = if (isChecked) draft + tab else draft - tab
                                }
                            },
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (isFeed) "${tab.label}（常驻）" else tab.label,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(HomeNavTab.normalize(draft.toList())) }) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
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
