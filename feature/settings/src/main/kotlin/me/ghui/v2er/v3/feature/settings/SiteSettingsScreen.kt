package me.ghui.v2er.v3.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.ghui.v2er.v3.core.model.ProxyType
import me.ghui.v2er.v3.core.ui.component.LoadingState
import me.ghui.v2er.v3.core.ui.component.V2erTopBar
import me.ghui.v2er.v4.core.data.SiteNetworkMode
import me.ghui.v2er.v4.core.forum.SiteId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SiteSettingsScreen(
    onBack: () -> Unit,
    onOpenLogin: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SiteSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var tokenVisible by rememberSaveable { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is SiteSettingsEvent.Message -> snackbarHostState.showSnackbar(event.text)
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = "${uiState.siteName.ifBlank { "站点" }} 配置",
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                actions = {
                    TextButton(
                        onClick = viewModel::resetNetworkOverrides,
                        enabled = !uiState.isSaving,
                    ) {
                        Text("重置")
                    }
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (uiState.isLoading) {
                LoadingState()
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .imePadding()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = "站点状态",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "在站点切换器中显示 ${uiState.siteName}",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = uiState.baseUrl.ifBlank { "关闭后将从首页站点切换列表隐藏" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Switch(
                            checked = uiState.enabled,
                            onCheckedChange = viewModel::onEnabledChange,
                            enabled = !uiState.isSaving && (uiState.canDisable || !uiState.enabled),
                        )
                    }

                    HorizontalDivider()

                    Text(
                        text = "分站网络出口",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilterChip(
                            selected = uiState.networkMode == SiteNetworkMode.FOLLOW_GLOBAL,
                            onClick = { viewModel.onNetworkModeChange(SiteNetworkMode.FOLLOW_GLOBAL) },
                            enabled = !uiState.isSaving,
                            label = { Text("跟随全局默认") },
                        )
                        FilterChip(
                            selected = uiState.networkMode == SiteNetworkMode.CUSTOM,
                            onClick = { viewModel.onNetworkModeChange(SiteNetworkMode.CUSTOM) },
                            enabled = !uiState.isSaving,
                            label = { Text("本站独立配置") },
                        )
                    }

                    if (uiState.networkMode == SiteNetworkMode.CUSTOM) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "启用本站独立代理",
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                                Text(
                                    text = "仅对 ${uiState.siteName} 生效，不影响其他站点",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Switch(
                                checked = uiState.proxyEnabled,
                                onCheckedChange = viewModel::onProxyEnabledChange,
                                enabled = !uiState.isSaving,
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            ProxyType.entries.forEach { type ->
                                FilterChip(
                                    selected = uiState.proxyType == type,
                                    onClick = { viewModel.onProxyTypeChange(type) },
                                    enabled = uiState.proxyEnabled && !uiState.isSaving,
                                    label = { Text(type.name) },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = uiState.proxyHost,
                            onValueChange = viewModel::onProxyHostChange,
                            label = { Text("代理主机（支持 IPv6）") },
                            placeholder = { Text("例如 127.0.0.1 或 ::1") },
                            singleLine = true,
                            enabled = uiState.proxyEnabled && !uiState.isSaving,
                            isError = uiState.proxyHostError != null,
                            supportingText = uiState.proxyHostError?.let { { Text(it) } },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = uiState.proxyPortText,
                            onValueChange = viewModel::onProxyPortChange,
                            label = { Text("代理端口") },
                            placeholder = { Text("1 - 65535，例如 7890") },
                            singleLine = true,
                            enabled = uiState.proxyEnabled && !uiState.isSaving,
                            isError = uiState.proxyPortError != null,
                            supportingText = uiState.proxyPortError?.let { { Text(it) } },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                        )

                        OutlinedTextField(
                            value = uiState.dohUrl,
                            onValueChange = viewModel::onDohUrlChange,
                            label = { Text("本站 HTTPS DoH 地址（可选）") },
                            placeholder = { Text("https://cloudflare-dns.com/dns-query") },
                            singleLine = true,
                            enabled = !uiState.isSaving,
                            isError = uiState.dohUrlError != null,
                            supportingText = {
                                Text(uiState.dohUrlError ?: "留空则本站使用系统 DNS")
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            text = "当前将沿用「设置 -> 通用网络出口」中的代理与 DoH 配置。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (uiState.capabilities.supportsMirrorOrigin || uiState.capabilities.supportsApiV2Token) {
                        HorizontalDivider()

                        Text(
                            text = "${uiState.siteName} 专属适配",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )

                        if (uiState.capabilities.supportsMirrorOrigin) {
                            OutlinedTextField(
                                value = uiState.mirrorOrigin,
                                onValueChange = viewModel::onMirrorOriginChange,
                                label = { Text("HTTPS 镜像源（可选）") },
                                placeholder = { Text("https://mirror.example.com") },
                                singleLine = true,
                                enabled = !uiState.isSaving,
                                isError = uiState.mirrorOriginError != null,
                                supportingText = {
                                    Text(
                                        uiState.mirrorOriginError
                                            ?: "仅对 ${uiState.siteName} 生效，需使用 HTTPS 协议",
                                    )
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (uiState.capabilities.supportsApiV2Token) {
                            OutlinedTextField(
                                value = uiState.apiV2Token,
                                onValueChange = viewModel::onApiV2TokenChange,
                                label = { Text("Personal Access Token (API v2)") },
                                placeholder = { Text("留空则使用默认 HTML 通道") },
                                singleLine = true,
                                enabled = !uiState.isSaving,
                                isError = uiState.tokenError != null,
                                supportingText = {
                                    Text(
                                        uiState.tokenError
                                            ?: "仅对 ${uiState.siteName} 只读接口生效，失败自动回退",
                                    )
                                },
                                visualTransformation = if (tokenVisible) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                trailingIcon = {
                                    IconButton(onClick = { tokenVisible = !tokenVisible }) {
                                        Icon(
                                            imageVector = if (tokenVisible) {
                                                Icons.Outlined.VisibilityOff
                                            } else {
                                                Icons.Outlined.Visibility
                                            },
                                            contentDescription = if (tokenVisible) "隐藏 Token" else "显示 Token",
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    Button(
                        onClick = viewModel::save,
                        enabled = !uiState.isSaving,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp),
                    ) {
                        if (uiState.isSaving) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("正在保存...")
                        } else {
                            Text("保存并生效")
                        }
                    }

                    HorizontalDivider()

                    Text(
                        text = "账号与本站数据",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    if (uiState.isLoggedIn) {
                        ListItem(
                            headlineContent = {
                                Text(
                                    text = "退出 ${uiState.siteName} 登录",
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            supportingContent = { Text("当前账号：${uiState.accountName}") },
                            modifier = Modifier.clickable { showLogoutDialog = true },
                        )
                    } else {
                        ListItem(
                            headlineContent = { Text("登录 ${uiState.siteName}") },
                            supportingContent = { Text("仅作用于当前站点，与其他站点 Cookie 完全隔离") },
                            modifier = Modifier.clickable { onOpenLogin(uiState.siteId) },
                        )
                    }

                    ListItem(
                        headlineContent = { Text("清理本站已读记录与连接缓存") },
                        supportingContent = { Text("仅清理 ${uiState.siteName} 本地数据，不影响其他站点") },
                        modifier = Modifier.clickable(onClick = viewModel::clearSiteData),
                    )
                }
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text("退出登录") },
            text = { Text("确定要退出 ${uiState.siteName} 账号并清除本站登录 Cookie 吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        viewModel.logout()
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
