package me.ghui.v2er.v4.core.content

import android.content.ClipData
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.InlineSpan
import java.net.URI

private val ContentCopyVector: ImageVector by lazy {
    ImageVector.Builder(
        name = "ContentCopy",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).path(
        fill = SolidColor(Color.Black),
        stroke = null,
        strokeLineCap = StrokeCap.Butt,
        strokeLineJoin = StrokeJoin.Bevel,
        pathFillType = PathFillType.NonZero,
    ) {
        moveTo(16f, 1f)
        horizontalLineTo(4f)
        curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
        verticalLineToRelative(14f)
        horizontalLineToRelative(2f)
        verticalLineTo(3f)
        horizontalLineToRelative(12f)
        verticalLineTo(1f)
        close()
        moveTo(19f, 5f)
        horizontalLineTo(8f)
        curveToRelative(-1.1f, 0f, -2f, 0.9f, -2f, 2f)
        verticalLineToRelative(14f)
        curveToRelative(0f, 1.1f, 0.9f, 2f, 2f, 2f)
        horizontalLineToRelative(11f)
        curveToRelative(1.1f, 0f, 2f, -0.9f, 2f, -2f)
        verticalLineTo(7f)
        curveToRelative(0f, -1.1f, -0.9f, -2f, -2f, -2f)
        close()
        moveTo(19f, 21f)
        horizontalLineTo(8f)
        verticalLineTo(7f)
        horizontalLineToRelative(11f)
        verticalLineToRelative(14f)
        close()
    }.build()
}

private const val SMALL_IMAGE_MAX_SIDE_DP = 160
private const val IMAGE_HEIGHT_CAP_DP = 360
private const val MIN_IMAGE_ASPECT_RATIO = 0.5f
private const val MAX_IMAGE_ASPECT_RATIO = 4f
private const val MAX_RENDER_NESTING_DEPTH = 6
private const val MAX_CODE_DISPLAY_CHARS = 32_000
private const val MAX_CODE_CLIPBOARD_CHARS = 256_000
private const val MAX_INLINE_EMOJIS_PER_PARAGRAPH = 64

internal fun isSafeRenderHttpUrl(raw: String?): Boolean {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    return (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
}

internal fun isSafeClickableUrl(raw: String?): Boolean {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.any { it.isISOControl() }) return false
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    return when (scheme) {
        "https", "http" -> !uri.host.isNullOrBlank()
        "mailto" -> !uri.schemeSpecificPart.isNullOrBlank()
        else -> false
    }
}
private val CONTENT_BLOCK_RADIUS = 8.dp

/**
 * 纯 Jetpack Compose 的原生内容块渲染器：统一渲染 V2EX 与 Discourse 正文，
 * 自动适配 Material 3 深浅色主题与系统字体缩放。
 */
@Composable
fun ContentBlockList(
    blocks: List<ContentBlock>,
    modifier: Modifier = Modifier,
    bodyTextStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    blockSpacing: Dp = 10.dp,
    linkColor: Color = MaterialTheme.colorScheme.primary,
    selectable: Boolean = true,
    onLinkClick: (String) -> Unit = {},
    onMentionClick: (String) -> Unit = {},
    onImageClick: (clickedUrl: String, allImages: List<String>) -> Unit = { _, _ -> },
) {
    val allImages = remember(blocks) { HtmlContentParser.extractImageUrls(blocks) }
    if (selectable) {
        SelectionContainer(modifier = modifier) {
            BlockColumn(
                blocks = blocks,
                allImages = allImages,
                bodyTextStyle = bodyTextStyle,
                linkColor = linkColor,
                onLinkClick = onLinkClick,
                onMentionClick = onMentionClick,
                onImageClick = onImageClick,
                spacing = blockSpacing,
            )
        }
    } else {
        BlockColumn(
            blocks = blocks,
            allImages = allImages,
            bodyTextStyle = bodyTextStyle,
            linkColor = linkColor,
            onLinkClick = onLinkClick,
            onMentionClick = onMentionClick,
            onImageClick = onImageClick,
            modifier = modifier,
            spacing = blockSpacing,
        )
    }
}

@Composable
private fun BlockColumn(
    blocks: List<ContentBlock>,
    allImages: List<String>,
    bodyTextStyle: TextStyle,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
    onMentionClick: (String) -> Unit,
    onImageClick: (String, List<String>) -> Unit,
    modifier: Modifier = Modifier,
    spacing: Dp = 10.dp,
    nestingDepth: Int = 0,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        blocks.forEach { block ->
            BlockItem(
                block = block,
                allImages = allImages,
                bodyTextStyle = bodyTextStyle,
                linkColor = linkColor,
                onLinkClick = onLinkClick,
                onMentionClick = onMentionClick,
                onImageClick = onImageClick,
                nestingDepth = nestingDepth,
            )
        }
    }
}

@Composable
private fun BlockItem(
    block: ContentBlock,
    allImages: List<String>,
    bodyTextStyle: TextStyle,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
    onMentionClick: (String) -> Unit,
    onImageClick: (String, List<String>) -> Unit,
    nestingDepth: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography

    when (block) {
        is ContentBlock.Paragraph -> {
            if (block.spans.isEmpty()) return
            val rendered = buildSpansString(
                spans = block.spans,
                linkColor = linkColor,
                codeBackground = colors.surfaceContainerHigh,
                codeColor = colors.onSurface,
                onLinkClick = onLinkClick,
                onMentionClick = onMentionClick,
            )
            Text(
                text = rendered.text,
                inlineContent = rendered.inlineContent,
                style = bodyTextStyle,
                color = colors.onSurface,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        is ContentBlock.Heading -> {
            if (block.spans.isEmpty()) return
            val rendered = buildSpansString(
                spans = block.spans,
                linkColor = linkColor,
                codeBackground = colors.surfaceContainerHigh,
                codeColor = colors.onSurface,
                onLinkClick = onLinkClick,
                onMentionClick = onMentionClick,
            )
            val style = when (block.level) {
                1 -> typography.headlineMedium
                2 -> typography.headlineSmall
                3 -> typography.titleLarge
                4 -> typography.titleMedium
                5 -> typography.titleSmall
                else -> typography.labelLarge
            }
            Text(
                text = rendered.text,
                inlineContent = rendered.inlineContent,
                style = style,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
        }

        is ContentBlock.Quote -> QuoteBlock(
            quote = block,
            allImages = allImages,
            bodyTextStyle = bodyTextStyle,
            linkColor = linkColor,
            onLinkClick = onLinkClick,
            onMentionClick = onMentionClick,
            onImageClick = onImageClick,
            nestingDepth = nestingDepth,
        )

        is ContentBlock.CodeBlock -> CodeBlockView(block)

        is ContentBlock.Image -> ImageBlock(
            block = block,
            allImages = allImages,
            onImageClick = onImageClick,
        )

        is ContentBlock.BulletList -> ListBlock(
            items = block.items,
            ordered = false,
            start = 1,
            allImages = allImages,
            bodyTextStyle = bodyTextStyle,
            linkColor = linkColor,
            onLinkClick = onLinkClick,
            onMentionClick = onMentionClick,
            onImageClick = onImageClick,
            nestingDepth = nestingDepth,
        )

        is ContentBlock.OrderedList -> ListBlock(
            items = block.items,
            ordered = true,
            start = block.start,
            allImages = allImages,
            bodyTextStyle = bodyTextStyle,
            linkColor = linkColor,
            onLinkClick = onLinkClick,
            onMentionClick = onMentionClick,
            onImageClick = onImageClick,
            nestingDepth = nestingDepth,
        )

        is ContentBlock.Collapsible -> CollapsibleBlock(
            block = block,
            allImages = allImages,
            bodyTextStyle = bodyTextStyle,
            linkColor = linkColor,
            onLinkClick = onLinkClick,
            onMentionClick = onMentionClick,
            onImageClick = onImageClick,
            nestingDepth = nestingDepth,
        )

        is ContentBlock.Table -> TableBlock(block)

        is ContentBlock.LinkCard -> LinkCardBlock(
            card = block,
            linkColor = linkColor,
            onLinkClick = onLinkClick,
        )

        ContentBlock.Divider -> HorizontalDivider(
            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            thickness = 0.5.dp,
            color = colors.outlineVariant.copy(alpha = 0.65f),
        )

        is ContentBlock.HtmlFallback -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(CONTENT_BLOCK_RADIUS))
                .background(colors.surfaceContainerLow)
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (block.plainText.isNotBlank()) {
                Text(
                    text = block.plainText,
                    style = typography.bodyMedium,
                    color = colors.onSurface,
                )
            }
            val sourceUrl = block.sourceUrl?.takeIf(::isSafeClickableUrl)
            if (!sourceUrl.isNullOrBlank()) {
                Text(
                    text = sourceUrl,
                    style = typography.labelMedium,
                    color = linkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable { onLinkClick(sourceUrl) },
                )
            }
        }
    }
}

@Composable
private fun ImageBlock(
    block: ContentBlock.Image,
    allImages: List<String>,
    onImageClick: (String, List<String>) -> Unit,
) {
    if (!isSafeRenderHttpUrl(block.url)) return
    val colors = MaterialTheme.colorScheme
    val width = block.width ?: 0
    val height = block.height ?: 0
    val sizeModifier = remember(width, height) {
        when {
            width <= 0 || height <= 0 -> Modifier
                .fillMaxWidth()
                .heightIn(max = IMAGE_HEIGHT_CAP_DP.dp)
            width <= SMALL_IMAGE_MAX_SIDE_DP && height <= SMALL_IMAGE_MAX_SIDE_DP -> {
                val ratio = (width.toFloat() / height.toFloat())
                    .coerceIn(MIN_IMAGE_ASPECT_RATIO, MAX_IMAGE_ASPECT_RATIO)
                Modifier
                    .widthIn(max = width.dp)
                    .aspectRatio(ratio)
            }
            else -> {
                val ratio = (width.toFloat() / height.toFloat())
                    .coerceIn(MIN_IMAGE_ASPECT_RATIO, MAX_IMAGE_ASPECT_RATIO)
                Modifier
                    .heightIn(max = IMAGE_HEIGHT_CAP_DP.dp)
                    .aspectRatio(ratio)
            }
        }
    }
    AsyncImage(
        model = block.url,
        contentDescription = block.alt.ifBlank { null },
        contentScale = ContentScale.Fit,
        modifier = sizeModifier
            .clip(RoundedCornerShape(CONTENT_BLOCK_RADIUS))
            .background(colors.surfaceContainerLow)
            .clickable { onImageClick(block.url, allImages) },
    )
}

@Composable
private fun QuoteBlock(
    quote: ContentBlock.Quote,
    allImages: List<String>,
    bodyTextStyle: TextStyle,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
    onMentionClick: (String) -> Unit,
    onImageClick: (String, List<String>) -> Unit,
    nestingDepth: Int = 0,
) {
    if (nestingDepth >= MAX_RENDER_NESTING_DEPTH) {
        if (quote.blocks.isNotEmpty()) {
            BlockColumn(
                blocks = quote.blocks,
                allImages = allImages,
                bodyTextStyle = bodyTextStyle,
                linkColor = linkColor,
                onLinkClick = onLinkClick,
                onMentionClick = onMentionClick,
                onImageClick = onImageClick,
                spacing = 4.dp,
                nestingDepth = nestingDepth,
            )
        }
        return
    }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val shape = RoundedCornerShape(CONTENT_BLOCK_RADIUS)

    val barColor = colors.outline.copy(alpha = 0.7f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainerLow)
            .drawBehind {
                drawRect(
                    color = barColor,
                    topLeft = Offset.Zero,
                    size = Size(width = 2.dp.toPx(), height = size.height),
                )
            }
            .padding(start = 12.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val author = quote.author
        val floor = quote.floor
        if (!author.isNullOrBlank() || floor != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!author.isNullOrBlank()) {
                    Text(
                        text = author,
                        style = typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (floor != null) {
                    Text(
                        text = "#$floor",
                        style = typography.labelSmall,
                        color = colors.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                }
            }
        }
        if (quote.blocks.isNotEmpty()) {
            BlockColumn(
                blocks = quote.blocks,
                allImages = allImages,
                bodyTextStyle = typography.bodyMedium,
                linkColor = linkColor,
                onLinkClick = onLinkClick,
                onMentionClick = onMentionClick,
                onImageClick = onImageClick,
                spacing = 6.dp,
                nestingDepth = nestingDepth + 1,
            )
        }
    }
}

@Composable
private fun CodeBlockView(block: ContentBlock.CodeBlock) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val language = block.language?.takeIf { it.isNotBlank() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(block.code) { mutableStateOf(false) }
    val displayedCode = remember(block.code) {
        if (block.code.length > MAX_CODE_DISPLAY_CHARS) {
            val copyHint = if (block.code.length > MAX_CODE_CLIPBOARD_CHARS) {
                "代码过长已截断显示，复制将截取前 $MAX_CODE_CLIPBOARD_CHARS 字符"
            } else {
                "代码过长已截断显示，点击右上角可复制完整代码"
            }
            block.code.take(MAX_CODE_DISPLAY_CHARS) + "\n…（$copyHint）"
        } else {
            block.code
        }
    }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500L)
            copied = false
        }
    }

    val codeStyle = remember(typography.bodySmall) {
        val baseLineHeight = typography.bodySmall.lineHeight
        typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            lineHeight = if (baseLineHeight.isSp) {
                (baseLineHeight.value * 1.06f).sp
            } else {
                baseLineHeight
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(CONTENT_BLOCK_RADIUS))
            .background(colors.surfaceContainerLow)
            .border(
                width = 0.5.dp,
                color = colors.outlineVariant.copy(alpha = 0.65f),
                shape = RoundedCornerShape(CONTENT_BLOCK_RADIUS),
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceContainer.copy(alpha = 0.65f))
                .padding(start = 12.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = language ?: "代码",
                style = typography.labelSmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable {
                        scope.launch {
                            val copiedOk = try {
                                val textToCopy = if (block.code.length > MAX_CODE_CLIPBOARD_CHARS) {
                                    block.code.take(MAX_CODE_CLIPBOARD_CHARS)
                                } else {
                                    block.code
                                }
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("code", textToCopy)))
                                true
                            } catch (cancel: kotlinx.coroutines.CancellationException) {
                                throw cancel
                            } catch (_: Throwable) {
                                false
                            }
                            if (copiedOk) {
                                copied = true
                            }
                        }
                    }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Icon(
                    imageVector = if (copied) Icons.Rounded.Check else ContentCopyVector,
                    contentDescription = if (copied) "已复制" else "复制代码",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (copied) "已复制" else "复制",
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            Text(
                text = displayedCode,
                style = codeStyle,
                color = colors.onSurface,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun ListBlock(
    items: List<List<ContentBlock>>,
    ordered: Boolean,
    start: Int,
    allImages: List<String>,
    bodyTextStyle: TextStyle,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
    onMentionClick: (String) -> Unit,
    onImageClick: (String, List<String>) -> Unit,
    nestingDepth: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val nextDepth = (nestingDepth + 1).coerceAtMost(MAX_RENDER_NESTING_DEPTH)

    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items.forEachIndexed { index, itemBlocks ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    text = if (ordered) "${start.toLong() + index}." else "•",
                    style = bodyTextStyle,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = 20.dp),
                )
                BlockColumn(
                    blocks = itemBlocks,
                    allImages = allImages,
                    bodyTextStyle = bodyTextStyle,
                    linkColor = linkColor,
                    onLinkClick = onLinkClick,
                    onMentionClick = onMentionClick,
                    onImageClick = onImageClick,
                    modifier = Modifier.weight(1f),
                    spacing = 5.dp,
                    nestingDepth = nextDepth,
                )
            }
        }
    }
}

@Composable
private fun CollapsibleBlock(
    block: ContentBlock.Collapsible,
    allImages: List<String>,
    bodyTextStyle: TextStyle,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
    onMentionClick: (String) -> Unit,
    onImageClick: (String, List<String>) -> Unit,
    nestingDepth: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val shape = RoundedCornerShape(CONTENT_BLOCK_RADIUS)
    var expanded by rememberSaveable(block.summary, block.initiallyExpanded) {
        mutableStateOf(block.initiallyExpanded)
    }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "collapsible_arrow",
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.7f), shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = if (expanded) "收起" else "展开",
                tint = colors.onSurfaceVariant,
                modifier = Modifier.size(18.dp).rotate(arrowRotation),
            )
            Text(
                text = block.summary,
                style = typography.titleSmall,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Box(
                modifier = Modifier.padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
            ) {
                if (block.blocks.isNotEmpty()) {
                    BlockColumn(
                        blocks = block.blocks,
                        allImages = allImages,
                        bodyTextStyle = bodyTextStyle,
                        linkColor = linkColor,
                        onLinkClick = onLinkClick,
                        onMentionClick = onMentionClick,
                        onImageClick = onImageClick,
                        spacing = 6.dp,
                        nestingDepth = (nestingDepth + 1).coerceAtMost(MAX_RENDER_NESTING_DEPTH),
                    )
                }
            }
        }
    }
}

@Composable
private fun TableBlock(block: ContentBlock.Table) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val rawColumnCount = maxOf(
        block.headers.size,
        block.rows.maxOfOrNull { it.size } ?: 0,
    )
    if (rawColumnCount == 0) return
    val columnCount = rawColumnCount.coerceAtMost(MAX_TABLE_COLUMNS)
    val visibleRows = remember(block.rows) { block.rows.take(MAX_TABLE_ROWS) }
    val truncatedRowCount = (block.rows.size - visibleRows.size).coerceAtLeast(0)
    val truncatedColumnCount = (rawColumnCount - columnCount).coerceAtLeast(0)

    val columnWidths = remember(block, columnCount, visibleRows) {
        (0 until columnCount).map { column ->
            val maxLength = maxOf(
                block.headers.getOrNull(column)?.length ?: 0,
                visibleRows.maxOfOrNull { it.getOrNull(column)?.length ?: 0 } ?: 0,
            )
            (maxLength.coerceIn(4, 24) * 10 + 24).dp
        }
    }
    val shape = RoundedCornerShape(CONTENT_BLOCK_RADIUS)
    val totalWidth = remember(columnWidths) {
        columnWidths.fold(0.dp) { acc, columnWidth -> acc + columnWidth }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    ) {
        Column(
            modifier = Modifier
                .width(totalWidth)
                .clip(shape)
                .border(0.5.dp, colors.outlineVariant.copy(alpha = 0.7f), shape),
        ) {
            if (block.headers.isNotEmpty()) {
                Row(modifier = Modifier.background(colors.surfaceContainerLow)) {
                    for (column in 0 until columnCount) {
                        Text(
                            text = block.headers.getOrNull(column).orEmpty(),
                            style = typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            modifier = Modifier
                                .width(columnWidths[column])
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            visibleRows.forEachIndexed { rowIndex, row ->
                if (block.headers.isNotEmpty() || rowIndex > 0) {
                    HorizontalDivider(
                        modifier = Modifier.width(totalWidth),
                        thickness = 0.5.dp,
                        color = colors.outlineVariant.copy(alpha = 0.6f),
                    )
                }
                Row {
                    for (column in 0 until columnCount) {
                        Text(
                            text = row.getOrNull(column).orEmpty(),
                            style = typography.bodySmall,
                            color = colors.onSurface,
                            modifier = Modifier
                                .width(columnWidths[column])
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            if (truncatedRowCount > 0 || truncatedColumnCount > 0) {
                HorizontalDivider(
                    modifier = Modifier.width(totalWidth),
                    thickness = 0.5.dp,
                    color = colors.outlineVariant.copy(alpha = 0.6f),
                )
                val note = buildString {
                    append("表格过大，已省略")
                    if (truncatedRowCount > 0) append(" $truncatedRowCount 行")
                    if (truncatedColumnCount > 0) append(" $truncatedColumnCount 列")
                }
                Text(
                    text = note,
                    style = typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        }
    }
}

private const val MAX_TABLE_ROWS = 100
private const val MAX_TABLE_COLUMNS = 20

@Composable
private fun LinkCardBlock(
    card: ContentBlock.LinkCard,
    linkColor: Color,
    onLinkClick: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val shape = RoundedCornerShape(CONTENT_BLOCK_RADIUS)
    val safeUrl = card.url.takeIf(::isSafeClickableUrl)
    val clickModifier = if (!safeUrl.isNullOrBlank()) {
        Modifier.clickable { onLinkClick(safeUrl) }
    } else {
        Modifier
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .border(BorderStroke(0.5.dp, colors.outlineVariant.copy(alpha = 0.7f)), shape)
            .then(clickModifier)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val thumbnailUrl = card.thumbnailUrl?.takeIf(::isSafeRenderHttpUrl)
        if (!thumbnailUrl.isNullOrBlank()) {
            AsyncImage(
                model = thumbnailUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.surfaceContainerLow),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            if (card.title.isNotBlank()) {
                Text(
                    text = card.title,
                    style = typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (card.description.isNotBlank()) {
                Text(
                    text = card.description,
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (card.url.isNotBlank()) {
                Text(
                    text = card.url.substringAfter("://", card.url).substringBefore('/'),
                    style = typography.labelSmall,
                    color = linkColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// -------------------------------------------------------------------------
// AnnotatedString 构建
// -------------------------------------------------------------------------

private data class RenderedSpans(
    val text: AnnotatedString,
    val inlineContent: Map<String, InlineTextContent>,
)

private data class EmojiInline(
    val id: String,
    val imageUrl: String,
    val alt: String?,
)

private data class BuiltSpans(
    val text: AnnotatedString,
    val emojis: List<EmojiInline>,
)

@Composable
private fun buildSpansString(
    spans: List<InlineSpan>,
    linkColor: Color,
    codeBackground: Color,
    codeColor: Color,
    onLinkClick: (String) -> Unit,
    onMentionClick: (String) -> Unit,
): RenderedSpans {
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val currentOnMentionClick by rememberUpdatedState(onMentionClick)
    val built = remember(spans, linkColor, codeBackground, codeColor) {
        buildAnnotatedSpans(
            spans = spans,
            linkColor = linkColor,
            codeBackground = codeBackground,
            codeColor = codeColor,
            onLinkClick = { url -> currentOnLinkClick(url) },
            onMentionClick = { username -> currentOnMentionClick(username) },
        )
    }

    val inlineContent = remember(built.emojis) {
        if (built.emojis.isEmpty()) {
            emptyMap()
        } else {
            val map = LinkedHashMap<String, InlineTextContent>(built.emojis.size)
            for (emoji in built.emojis) {
                map[emoji.id] = InlineTextContent(
                    Placeholder(
                        width = 1.35.em,
                        height = 1.35.em,
                        placeholderVerticalAlign = PlaceholderVerticalAlign.TextBottom,
                    ),
                ) {
                    AsyncImage(
                        model = emoji.imageUrl,
                        contentDescription = emoji.alt,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            map
        }
    }
    return RenderedSpans(text = built.text, inlineContent = inlineContent)
}

private fun buildAnnotatedSpans(
    spans: List<InlineSpan>,
    linkColor: Color,
    codeBackground: Color,
    codeColor: Color,
    onLinkClick: (String) -> Unit,
    onMentionClick: (String) -> Unit,
): BuiltSpans {
    val emojis = mutableListOf<EmojiInline>()
    var emojiCounter = 0

    val text = buildAnnotatedString {
        for (span in spans) {
            when (span) {
                is InlineSpan.Text -> {
                    if (!span.bold && !span.italic && !span.strikethrough) {
                        append(span.text)
                    } else {
                        withStyle(
                            SpanStyle(
                                fontWeight = if (span.bold) FontWeight.Bold else null,
                                fontStyle = if (span.italic) FontStyle.Italic else null,
                                textDecoration = if (span.strikethrough) TextDecoration.LineThrough else null,
                            ),
                        ) {
                            append(span.text)
                        }
                    }
                }

                is InlineSpan.Code -> withStyle(
                    SpanStyle(
                        fontFamily = FontFamily.Monospace,
                        color = codeColor,
                        background = codeBackground,
                    ),
                ) {
                    append(span.code)
                }

                is InlineSpan.Link -> if (isSafeClickableUrl(span.url)) {
                    addClickableSpan(
                        text = span.text,
                        color = linkColor,
                        tag = "link:${span.url}",
                        fontWeight = null,
                        onClick = { onLinkClick(span.url) },
                    )
                } else {
                    append(span.text)
                }

                is InlineSpan.Mention -> addClickableSpan(
                    text = span.displayText,
                    color = linkColor,
                    tag = "mention:${span.username}",
                    fontWeight = FontWeight.SemiBold,
                    onClick = { onMentionClick(span.username) },
                )

                is InlineSpan.Emoji -> {
                    val unicode = span.unicode
                    val imageUrl = span.imageUrl
                    val alternativeText = if (span.shortcode.isNotBlank()) {
                        ":${span.shortcode}:"
                    } else {
                        unicode ?: ""
                    }
                    when {
                        // 有合法图片地址且未超单段上限时渲染图片，避免海量并发图片请求或非 http(s) URI 注入
                        isSafeRenderHttpUrl(imageUrl) && emojiCounter < MAX_INLINE_EMOJIS_PER_PARAGRAPH -> {
                            val id = "emoji_${emojiCounter++}"
                            emojis += EmojiInline(
                                id = id,
                                imageUrl = imageUrl!!,
                                alt = span.shortcode.ifBlank { null },
                            )
                            appendInlineContent(id, alternativeText)
                        }
                        !unicode.isNullOrEmpty() -> append(unicode)
                        else -> append(alternativeText)
                    }
                }
            }
        }
    }
    return BuiltSpans(text = text, emojis = emojis)
}

private fun AnnotatedString.Builder.addClickableSpan(
    text: String,
    color: Color,
    tag: String,
    fontWeight: FontWeight?,
    onClick: () -> Unit,
) {
    val spanStyle = SpanStyle(
        color = color,
        fontWeight = fontWeight,
    )
    val annotation = LinkAnnotation.Clickable(
        tag = tag,
        styles = TextLinkStyles(
            style = spanStyle,
            pressedStyle = spanStyle.copy(textDecoration = TextDecoration.Underline),
        ),
        linkInteractionListener = { onClick() },
    )
    val start = length
    append(text)
    val end = length
    addLink(annotation, start, end)
}
