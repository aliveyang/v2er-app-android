package me.ghui.v2er.v3.feature.topic

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.ghui.v2er.v3.core.model.TopicReply
import me.ghui.v2er.v3.core.ui.component.UserAvatar
import me.ghui.v2er.v3.core.ui.html.ReplyRichText

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MentionedReplyBottomSheet(
    username: String,
    replies: List<TopicReply>,
    isTopicAuthor: Boolean,
    hasMorePages: Boolean = false,
    onDismiss: () -> Unit,
    onMemberProfileClick: (String) -> Unit,
    onNestedMemberClick: (String) -> Unit,
    onLocateReply: (floor: Int) -> Unit = {},
    onLinkClick: (String) -> Unit,
    onImageClick: (List<String>, Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = buildString {
                            append("@$username")
                            if (isTopicAuthor) append(" (OP)")
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = buildString {
                            append("已加载楼层共 ${replies.size} 条回复")
                            if (hasMorePages) append("（更多页未加载）")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(
                    onClick = {
                        onDismiss()
                        onMemberProfileClick(username)
                    },
                ) {
                    Text(text = "查看主页")
                }
            }

            HorizontalDivider()

            if (replies.isEmpty()) {
                Text(
                    text = if (isTopicAuthor) {
                        "该用户是楼主，目前在已加载楼层中暂无回复"
                    } else {
                        "在已加载楼层中未找到 @$username 的回复"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 460.dp),
                    contentPadding = PaddingValues(vertical = 8.dp),
                ) {
                    items(
                        items = replies,
                        key = { reply -> reply.id.ifBlank { "sheet_${reply.floor}" } },
                    ) { reply ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onDismiss()
                                    onLocateReply(reply.floor)
                                }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                UserAvatar(
                                    avatarUrl = reply.authorAvatar,
                                    contentDescription = reply.authorName,
                                    size = 24.dp,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = reply.authorName,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Medium,
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "#${reply.floor}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.weight(1f))
                                if (reply.time.isNotBlank()) {
                                    Text(
                                        text = reply.time,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            ReplyRichText(
                                html = reply.contentHtml,
                                onMemberClick = onNestedMemberClick,
                                onLinkClick = onLinkClick,
                                onImageClick = onImageClick,
                            )
                        }
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                        )
                    }
                }
            }
        }
    }
}
