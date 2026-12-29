package me.ghui.v2er.v3.core.ui.html

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade

@Composable
fun ReplyRichText(
    html: String,
    modifier: Modifier = Modifier,
    baseUrl: String = HtmlSanitizer.DEFAULT_BASE_URL,
    onMemberClick: (username: String) -> Unit = {},
    onLinkClick: (url: String) -> Unit = {},
    onImageClick: (imageUrls: List<String>, index: Int) -> Unit = { _, _ -> },
) {
    val parsed = remember(html, baseUrl) {
        ReplyRichTextParser.parse(html = html, baseUrl = baseUrl)
    }
    if (parsed.blocks.isEmpty()) return

    val colorScheme = MaterialTheme.colorScheme
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val context = LocalContext.current
    val currentOnMemberClick by rememberUpdatedState(onMemberClick)
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val currentOnImageClick by rememberUpdatedState(onImageClick)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        parsed.blocks.forEach { block ->
            when (block) {
                is ReplyBlock.TextBlock -> {
                    val annotated = remember(block, colorScheme) {
                        buildReplyAnnotatedString(
                            block = block,
                            colorScheme = colorScheme,
                            onMemberClick = { username -> currentOnMemberClick(username) },
                            onLinkClick = { url -> currentOnLinkClick(url) },
                        )
                    }
                    if (block.isQuote) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min)
                                .clip(RoundedCornerShape(6.dp))
                                .background(colorScheme.surfaceContainerLow),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(colorScheme.primary.copy(alpha = 0.6f)),
                            )
                            Text(
                                text = annotated,
                                style = bodyStyle,
                                color = colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    } else {
                        Text(
                            text = annotated,
                            style = bodyStyle,
                            color = colorScheme.onSurface,
                        )
                    }
                }
                is ReplyBlock.CodeBlock -> {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = colorScheme.surfaceContainerHighest,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = block.code,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = colorScheme.onSurface,
                            modifier = Modifier
                                .horizontalScroll(rememberScrollState())
                                .padding(10.dp),
                        )
                    }
                }
                is ReplyBlock.ImageBlock -> {
                    val imageRequest = remember(block.url, context) {
                        ImageRequest.Builder(context)
                            .data(block.url)
                            .crossfade(true)
                            .build()
                    }
                    AsyncImage(
                        model = imageRequest,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 120.dp, max = 320.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colorScheme.surfaceVariant)
                            .clickable {
                                currentOnImageClick(parsed.imageUrls, block.index)
                            },
                    )
                }
            }
        }
    }
}

private fun buildReplyAnnotatedString(
    block: ReplyBlock.TextBlock,
    colorScheme: ColorScheme,
    onMemberClick: (String) -> Unit,
    onLinkClick: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    append(block.text)
    for (span in block.spans) {
        if (span.start < 0 || span.end > block.text.length || span.start >= span.end) continue
        when (val style = span.style) {
            ReplySpanStyle.Bold -> addStyle(
                SpanStyle(fontWeight = FontWeight.SemiBold),
                span.start,
                span.end,
            )
            ReplySpanStyle.Italic -> addStyle(
                SpanStyle(fontStyle = FontStyle.Italic),
                span.start,
                span.end,
            )
            ReplySpanStyle.Strikethrough -> addStyle(
                SpanStyle(textDecoration = TextDecoration.LineThrough),
                span.start,
                span.end,
            )
            ReplySpanStyle.InlineCode -> addStyle(
                SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = colorScheme.surfaceContainerHighest,
                ),
                span.start,
                span.end,
            )
            is ReplySpanStyle.MemberMention -> addLink(
                clickable = LinkAnnotation.Clickable(
                    tag = "member:${style.username}",
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        ),
                    ),
                    linkInteractionListener = { onMemberClick(style.username) },
                ),
                start = span.start,
                end = span.end,
            )
            is ReplySpanStyle.Link -> addLink(
                clickable = LinkAnnotation.Clickable(
                    tag = "url:${style.url}",
                    styles = TextLinkStyles(
                        style = SpanStyle(
                            color = colorScheme.primary,
                            textDecoration = TextDecoration.Underline,
                        ),
                    ),
                    linkInteractionListener = { onLinkClick(style.url) },
                ),
                start = span.start,
                end = span.end,
            )
        }
    }
}
