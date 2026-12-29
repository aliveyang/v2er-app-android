package me.ghui.v2er.v3.feature.feed.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.theme.resolveDarkTheme

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun HomeDrawerContent(
    uiState: HomeUiState,
    onCloseDrawer: () -> Unit,
    onLoginClick: () -> Unit,
    onMemberClick: (String) -> Unit,
    onLogoutConfirm: () -> Unit,
    onCheckInClick: () -> Unit,
    onDailyHotClick: () -> Unit,
    onSpecialCareClick: () -> Unit,
    onStarClick: (Int) -> Unit,
    onCreateTopicClick: () -> Unit,
    onSettingsClick: () -> Unit,
    onFaqClick: () -> Unit,
    onVshareClick: () -> Unit,
    onToggleDarkMode: (Boolean) -> Unit,
) {
    var showLogoutDialog by remember { mutableStateOf(false) }
    val isSystemDark = isSystemInDarkTheme()
    val isCurrentlyDark = resolveDarkTheme(
        config = uiState.settings.darkModeConfig,
        isSystemDark = isSystemDark,
    )

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            title = { Text(text = "退出登录") },
            text = {
                Text(
                    text = "确定要退出当前账号 ${uiState.session?.username.orEmpty()} 吗？",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        onLogoutConfirm()
                        onCloseDrawer()
                    },
                ) {
                    Text(text = "退出", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text(text = "取消")
                }
            },
        )
    }

    ModalDrawerSheet(
        modifier = Modifier.width(300.dp),
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp),
        ) {
            // User Header
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    UserAvatar(
                        avatarUrl = uiState.session?.avatar.orEmpty(),
                        contentDescription = uiState.session?.username ?: "未登录",
                        size = 56.dp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .combinedClickable(
                                onClick = {
                                    onCloseDrawer()
                                    val username = uiState.session?.takeIf { it.isLoggedIn }?.username
                                    if (!username.isNullOrBlank()) {
                                        onMemberClick(username)
                                    } else {
                                        onLoginClick()
                                    }
                                },
                                onLongClick = {
                                    if (uiState.isLoggedIn) {
                                        showLogoutDialog = true
                                    }
                                },
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .combinedClickable(
                                onClick = {
                                    onCloseDrawer()
                                    val username = uiState.session?.takeIf { it.isLoggedIn }?.username
                                    if (!username.isNullOrBlank()) {
                                        onMemberClick(username)
                                    } else {
                                        onLoginClick()
                                    }
                                },
                                onLongClick = {
                                    if (uiState.isLoggedIn) {
                                        showLogoutDialog = true
                                    }
                                },
                            ),
                    ) {
                        Text(
                            text = uiState.session?.takeIf { it.isLoggedIn }?.username ?: "点击登录",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (uiState.isLoggedIn) "长按头像退出登录" else "登录后体验完整功能",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Daily Check-in Button
                val checkIn = uiState.checkInState
                val checkInLabel = when {
                    !uiState.isLoggedIn -> "每日签到"
                    checkIn.isLoading -> "签到中..."
                    checkIn.info?.hasCheckedIn == true && checkIn.info.consecutiveDays > 0 ->
                        "已签到 · 连续 ${checkIn.info.consecutiveDays} 天"
                    checkIn.info?.hasCheckedIn == true -> "今日已签到"
                    else -> "每日签到"
                }

                FilledTonalButton(
                    onClick = {
                        if (uiState.isLoggedIn) {
                            onCheckInClick()
                        } else {
                            onCloseDrawer()
                            onLoginClick()
                        }
                    },
                    enabled = !checkIn.isLoading,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (checkIn.isLoading) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            imageVector = if (checkIn.info?.hasCheckedIn == true) {
                                Icons.Outlined.CheckCircle
                            } else {
                                Icons.Outlined.EventAvailable
                            },
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = checkInLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // Primary Navigation Items
            DrawerItem(
                label = "每日热议",
                icon = Icons.Outlined.LocalFireDepartment,
                onClick = {
                    onCloseDrawer()
                    onDailyHotClick()
                },
            )
            DrawerItem(
                label = "特别关注",
                icon = Icons.Outlined.FavoriteBorder,
                onClick = {
                    onCloseDrawer()
                    onSpecialCareClick()
                },
            )
            DrawerItem(
                label = "收藏主题",
                icon = Icons.Outlined.BookmarkBorder,
                onClick = {
                    onCloseDrawer()
                    onStarClick(0)
                },
            )
            DrawerItem(
                label = "收藏节点",
                icon = Icons.Outlined.Tag,
                onClick = {
                    onCloseDrawer()
                    onStarClick(1)
                },
            )
            DrawerItem(
                label = "发布主题",
                icon = Icons.Outlined.EditNote,
                onClick = {
                    onCloseDrawer()
                    onCreateTopicClick()
                },
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // Secondary Items
            DrawerItem(
                label = "设置",
                icon = Icons.Outlined.Settings,
                onClick = {
                    onCloseDrawer()
                    onSettingsClick()
                },
            )
            DrawerItem(
                label = "FAQ",
                icon = Icons.AutoMirrored.Outlined.HelpOutline,
                onClick = {
                    onCloseDrawer()
                    onFaqClick()
                },
            )
            NavigationDrawerItem(
                label = { Text(text = "Vshare") },
                selected = false,
                onClick = {
                    onCloseDrawer()
                    onVshareClick()
                },
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.Explore,
                        contentDescription = null,
                    )
                },
                badge = if (uiState.vshareVersion > 0) {
                    {
                        Badge {
                            Text(text = "v${uiState.vshareVersion}")
                        }
                    }
                } else {
                    null
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // Dark Mode Quick Toggle
            NavigationDrawerItem(
                label = { Text(text = "深色模式") },
                selected = false,
                onClick = { onToggleDarkMode(isCurrentlyDark) },
                icon = {
                    Icon(
                        imageVector = if (isCurrentlyDark) {
                            Icons.Outlined.DarkMode
                        } else {
                            Icons.Outlined.LightMode
                        },
                        contentDescription = null,
                    )
                },
                badge = {
                    Switch(
                        checked = isCurrentlyDark,
                        onCheckedChange = { onToggleDarkMode(isCurrentlyDark) },
                    )
                },
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
            )
        }
    }
}

@Composable
private fun DrawerItem(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    NavigationDrawerItem(
        label = { Text(text = label) },
        selected = false,
        onClick = onClick,
        icon = {
            Icon(
                imageVector = icon,
                contentDescription = null,
            )
        },
        modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
    )
}
