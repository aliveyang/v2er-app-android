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
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v3.core.ui.component.V2erDivider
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
    isLoggingOut: Boolean = false,
    topContentPadding: Dp = 0.dp,
    bottomContentPadding: Dp = 12.dp,
) {
    if (site == null) {
        ForumLoading(modifier = modifier)
        return
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = topContentPadding, bottom = bottomContentPadding),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = account == null || supportsMembers) {
                    if (account != null && supportsMembers) {
                        onOpenMember(site.id, account.username)
                    } else if (account == null) {
                        onLoginClick(site.id)
                    }
                }
                .padding(horizontal = 16.dp, vertical = 16.dp),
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
                size = 50.dp,
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = account?.displayName?.ifBlank { account.username } ?: "登录 ${site.displayName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = if (account != null) {
                        "@${account.username}"
                    } else {
                        "同步收藏、通知与回复"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (account == null || supportsMembers) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        V2erDivider()

        ListItem(
            leadingContent = { Icon(Icons.Outlined.Tune, contentDescription = null) },
            headlineContent = { Text("${site.displayName} 站点配置") },
            trailingContent = {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
            },
            modifier = Modifier.clickable { onOpenSiteSettings(site.id) },
        )

        ListItem(
            leadingContent = { Icon(Icons.Outlined.Settings, contentDescription = null) },
            headlineContent = { Text("通用设置") },
            trailingContent = {
                Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null)
            },
            modifier = Modifier.clickable(onClick = onOpenSettings),
        )

        if (account != null) {
            V2erDivider()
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
                        text = if (isLoggingOut) "正在退出登录…" else "退出 ${site.displayName} 登录",
                        color = MaterialTheme.colorScheme.error,
                    )
                },
                modifier = Modifier.clickable(enabled = !isLoggingOut, onClick = onLogout),
            )
        }
    }
}
