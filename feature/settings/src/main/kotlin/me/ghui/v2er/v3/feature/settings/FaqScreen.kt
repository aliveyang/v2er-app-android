package me.ghui.v2er.v3.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v3.core.ui.component.V2erTopBar

private data class FaqItem(
    val question: String,
    val answer: String,
    val linkLabel: String? = null,
    val linkUrl: String? = null,
)

private val FAQ_ITEMS = listOf(
    FaqItem(
        question = "无法直接访问站点或图片加载缓慢怎么办？",
        answer = "可以在「设置 -> 通用网络出口」中配置全局 HTTP / SOCKS5 代理（支持 IPv6）或 HTTPS DoH，也可以在对应站点的「站点配置」中启用独立网络覆盖。V2EX 还可在 V2EX 站点配置中单独设置 HTTPS 镜像源。保存后会自动刷新对应站点的连接池与缓存。",
    ),
    FaqItem(
        question = "如何登录多站点账号或完成 Cloudflare 安全验证？",
        answer = "V2er v4 通过按站点隔离的网页登录页同步会话凭据；Linux.do 等 Discourse 站点还支持右上角「浏览器授权」完成一键登录。遇到 Cloudflare 安全验证时会自动弹出安全验证页，验证通过后自动重试原请求。",
    ),
    FaqItem(
        question = "保存图片需要存储权限吗？",
        answer = "V2er v4 基于 Android 14+ Scoped MediaStore 保存图片到 Pictures/V2er，无需申请任何存储权限。",
    ),
    FaqItem(
        question = "多个站点的账号、网络与已读记录会互相影响吗？",
        answer = "不会。每个站点的登录 Cookie、已读历史、缓存与分站网络配置都按站点完全隔离，互不串扰。",
    ),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FaqScreen(
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            V2erTopBar(
                title = "常见问题（FAQ）",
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
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(FAQ_ITEMS) { item ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = item.question,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = item.answer,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!item.linkLabel.isNullOrBlank() && !item.linkUrl.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            TextButton(onClick = { onOpenUrl(item.linkUrl) }) {
                                Text(item.linkLabel)
                            }
                        }
                    }
                }
            }
        }
    }
}
