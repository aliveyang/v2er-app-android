package me.ghui.v2er.v4.feature.forum

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v4.core.forum.AuthorSummary
import me.ghui.v2er.v4.core.forum.SiteDescriptor
import me.ghui.v2er.v4.core.forum.SiteId
import me.ghui.v2er.v4.core.forum.UserAccount

@Composable
internal fun ForumProfilePane(
    site: SiteDescriptor?,
    account: UserAccount?,
    supportsMembers: Boolean,
    onLoginClick: (SiteId) -> Unit,
    onOpenMember: (SiteId, String) -> Unit,
    onOpenSiteSettings: (SiteId) -> Unit,
    onOpenSettings: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (site == null) {
        ForumLoading(modifier = modifier)
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable {
                    if (account != null && supportsMembers) {
                        onOpenMember(site.id, account.username)
                    } else if (account == null) {
                        onLoginClick(site.id)
                    }
                }
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ForumAvatar(
                author = AuthorSummary(
                    id = account?.username.orEmpty(),
                    username = account?.username.orEmpty(),
                    displayName = account?.displayName?.ifBlank { account.username }
                        ?: site.displayName,
                    avatarUrl = account?.avatarUrl.orEmpty(),
                ),
                size = 56.dp,
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account?.displayName?.ifBlank { account.username } ?: "未登录 ${site.displayName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (account != null) {
                        "@${account.username}"
                    } else {
                        "点击登录，同步收藏、通知与发帖回复"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant,
        )

        if (account != null && supportsMembers) {
            ListItem(
                leadingContent = { Icon(Icons.Outlined.Person, contentDescription = null) },
                headlineContent = { Text("查看个人主页") },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
                },
                modifier = Modifier.clickable { onOpenMember(site.id, account.username) },
            )
        }

        ListItem(
            leadingContent = { Icon(Icons.Outlined.Tune, contentDescription = null) },
            headlineContent = { Text("${site.displayName} 站点配置") },
            supportingContent = { Text("独立网络、专属适配、本站数据管理") },
            trailingContent = {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
            },
            modifier = Modifier.clickable { onOpenSiteSettings(site.id) },
        )

        ListItem(
            leadingContent = { Icon(Icons.Outlined.Settings, contentDescription = null) },
            headlineContent = { Text("通用设置") },
            supportingContent = { Text("外观、字体、底栏自定义与全局网络") },
            trailingContent = {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
            },
            modifier = Modifier.clickable(onClick = onOpenSettings),
        )

        if (account != null) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            ListItem(
                leadingContent = {
                    Icon(
                        Icons.AutoMirrored.Outlined.Logout,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                    )
                },
                headlineContent = {
                    Text(
                        text = "退出 ${site.displayName} 登录",
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier.clickable(onClick = onLogout),
            )
        }
    }
}
