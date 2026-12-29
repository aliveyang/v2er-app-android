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
        question = "无法直接访问 V2EX 或图片加载缓慢怎么办？",
        answer = "可以在「设置 -> 网络出口配置」中配置 HTTP / SOCKS5 代理（支持 IPv6）、HTTPS 镜像源或 HTTPS DoH。保存后会自动刷新连接池与缓存。",
    ),
    FaqItem(
        question = "两步验证（2FA）如何快速输入？",
        answer = "在两步验证页面输入框为空时，点击底部按钮可直接拉起 Google Authenticator。复制 6 位验证码返回 V2er 时会自动检测剪贴板并填充。",
    ),
    FaqItem(
        question = "发帖或回复上传图片失败怎么办？",
        answer = "图片通过 Imgur 匿名接口上传，单张图片大小需不超过 10MB。若默认通道触发限流，可在「设置 -> 自定义 Imgur Client-ID」中填入自己的 Imgur 应用 Client-ID。",
        linkLabel = "注册 Imgur 应用",
        linkUrl = "https://api.imgur.com/oauth2/addclient",
    ),
    FaqItem(
        question = "V2EX API v2 Token 是干什么用的？",
        answer = "填写 Personal Access Token 后，部分只读接口会优先通过官方 API v2 JSON 通道拉取；如果 Token 失效或遇到限流，会自动回退至 HTML 解析通道，不影响正常使用。",
        linkLabel = "前往 V2EX Token 设置页",
        linkUrl = "https://www.v2ex.com/settings/tokens",
    ),
    FaqItem(
        question = "保存图片需要存储权限吗？",
        answer = "V2er v3 基于 Android 14+ Scoped MediaStore 保存图片到 Pictures/V2er，无需申请任何存储权限。",
    ),
    FaqItem(
        question = "如何反馈问题或查看帮助文档？",
        answer = "欢迎访问 V2er 帮助文档或在 Telegram 群组与社区交流反馈。",
        linkLabel = "打开 V2er 帮助文档",
        linkUrl = "https://v2er.app/help",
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
