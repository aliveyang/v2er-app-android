package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.UserAccount

@Composable
internal fun ForumDrawer(
    activeSiteId: SiteId?,
    activeSiteName: String,
    account: UserAccount?,
    sites: List<ForumFeedViewModel.SiteOption>,
    isDarkTheme: Boolean,
    onSwitchSite: (SiteId) -> Unit,
    onAccountClick: () -> Unit,
    onToggleDarkMode: () -> Unit,
    onOpenActiveSiteSettings: (SiteId) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenFaq: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ModalDrawerSheet(modifier = modifier.width(300.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(vertical = 12.dp),
        ) {
            // 顶部账号卡片（回归 v3 简洁头部）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onAccountClick)
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ForumAvatar(
                    author = AuthorSummary(
                        id = account?.username.orEmpty(),
                        username = account?.username.orEmpty(),
                        displayName = account?.displayName?.ifBlank { account.username }
                            ?: activeSiteName.ifBlank { "?" },
                        avatarUrl = account?.avatarUrl.orEmpty(),
                    ),
                    size = 48.dp,
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = account?.displayName?.ifBlank { account.username } ?: "点击登录",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (account != null) {
                            "$activeSiteName · @${account.username}"
                        } else {
                            "登录 $activeSiteName 体验完整功能"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )

            // 站点快速切换区
            Text(
                text = "站点切换",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
            )

            sites.forEach { option ->
                val isSelected = option.descriptor.id == activeSiteId
                NavigationDrawerItem(
                    label = {
                        Column {
                            Text(
                                text = option.descriptor.displayName,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = option.account?.let {
                                    "已登录 · ${it.displayName.ifBlank { it.username }}"
                                } ?: "未登录",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    selected = isSelected,
                    onClick = { onSwitchSite(option.descriptor.id) },
                    badge = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = "当前站点",
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 8.dp),
            )

            // 深色模式快捷开关
            NavigationDrawerItem(
                icon = {
                    Icon(
                        imageVector = if (isDarkTheme) Icons.Outlined.DarkMode else Icons.Outlined.LightMode,
                        contentDescription = null,
                    )
                },
                label = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(text = "深色模式")
                        Switch(
                            checked = isDarkTheme,
                            onCheckedChange = { onToggleDarkMode() },
                        )
                    }
                },
                selected = false,
                onClick = onToggleDarkMode,
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
            )

            if (activeSiteId != null) {
                NavigationDrawerItem(
                    icon = { Icon(Icons.Outlined.Tune, contentDescription = null) },
                    label = { Text(text = "$activeSiteName 站点配置") },
                    selected = false,
                    onClick = { onOpenActiveSiteSettings(activeSiteId) },
                    modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
                )
            }

            NavigationDrawerItem(
                icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                label = { Text(text = "通用设置") },
                selected = false,
                onClick = onOpenSettings,
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
            )

            NavigationDrawerItem(
                icon = { Icon(Icons.AutoMirrored.Outlined.HelpOutline, contentDescription = null) },
                label = { Text(text = "常见问题（FAQ）") },
                selected = false,
                onClick = onOpenFaq,
                modifier = Modifier.padding(NavigationDrawerItemDefaults.ItemPadding),
            )
        }
    }
}
