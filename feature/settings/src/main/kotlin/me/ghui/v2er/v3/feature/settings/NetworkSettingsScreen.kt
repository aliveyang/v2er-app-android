package me.ghui.v2er.v3.feature.settings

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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: NetworkSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var tokenVisible by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                NetworkSettingsEvent.Saved -> {
                    snackbarHostState.showSnackbar("网络出口配置已生效，连接池与缓存已刷新")
                }
                is NetworkSettingsEvent.Error -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            V2erTopBar(
                title = "网络出口配置",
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
                        onClick = viewModel::resetToDefault,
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
                        text = "代理设置",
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
                                text = "启用代理",
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = "支持 HTTP 与 SOCKS5，主机支持域名、IPv4 及 IPv6",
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

                    HorizontalDivider()

                    Text(
                        text = "HTTPS 镜像与 DoH",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )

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
                                    ?: "仅支持 HTTPS，保存时会自动同步登录 Cookie 并清理旧镜像 Cookie",
                            )
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    OutlinedTextField(
                        value = uiState.dohUrl,
                        onValueChange = viewModel::onDohUrlChange,
                        label = { Text("HTTPS DoH 地址（可选）") },
                        placeholder = { Text("https://cloudflare-dns.com/dns-query") },
                        singleLine = true,
                        enabled = !uiState.isSaving,
                        isError = uiState.dohUrlError != null,
                        supportingText = {
                            Text(uiState.dohUrlError ?: "DNS over HTTPS 解析端点，留空使用系统 DNS")
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    HorizontalDivider()

                    Text(
                        text = "V2EX API v2（可选）",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )

                    OutlinedTextField(
                        value = uiState.v2exApiV2Token,
                        onValueChange = viewModel::onApiV2TokenChange,
                        label = { Text("Personal Access Token (Bearer)") },
                        placeholder = { Text("留空则纯使用 HTML 解析通道") },
                        singleLine = true,
                        enabled = !uiState.isSaving,
                        isError = uiState.tokenError != null,
                        supportingText = {
                            Text(
                                uiState.tokenError
                                    ?: "配置后对支持的只读接口优先走 API v2 JSON 通道，失败自动回退 HTML",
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

                    Spacer(modifier = Modifier.height(4.dp))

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
                }
            }
        }
    }
}
