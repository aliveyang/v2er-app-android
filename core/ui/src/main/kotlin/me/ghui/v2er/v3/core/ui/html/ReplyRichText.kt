package me.ghui.v2er.v3.core.ui.html

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Precision

private const val BLOCK_IMAGE_MAX_HEIGHT_DP = 320f
private const val BLOCK_IMAGE_PLACEHOLDER_WIDTH_DP = 120f
private const val BLOCK_IMAGE_PLACEHOLDER_HEIGHT_DP = 90f
private const val BLOCK_IMAGE_ROUNDED_THRESHOLD_DP = 80f
private const val BLOCK_IMAGE_MIN_DECODE_PX = 512
private const val INLINE_IMAGE_DEFAULT_DP = 22f
private const val INLINE_IMAGE_MIN_DP = 18f
private const val INLINE_IMAGE_MAX_DP = 32f
private const val INLINE_IMAGE_DECODE_MAX_PX = 160

internal object ReplyImageSizeCache {
    private const val MAX_SIZE = 512
    private val lock = Any()
    private val cache = object : LinkedHashMap<String, Pair<Int, Int>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Int, Int>>?): Boolean =
            size > MAX_SIZE
    }

    fun get(url: String): Pair<Int, Int>? = synchronized(lock) { cache[url] }

    fun put(url: String, size: Pair<Int, Int>) {
        if (size.first <= 0 || size.second <= 0) return
        synchronized(lock) {
            cache[url] = size
        }
    }
}

internal fun computeBlockImageSizeDp(
    srcWidthPx: Int,
    srcHeightPx: Int,
    maxWidthDp: Float,
    maxHeightDp: Float = BLOCK_IMAGE_MAX_HEIGHT_DP,
): Pair<Float, Float> {
    if (srcWidthPx <= 0 || srcHeightPx <= 0 || maxWidthDp <= 0f || maxHeightDp <= 0f) {
        return BLOCK_IMAGE_PLACEHOLDER_WIDTH_DP to BLOCK_IMAGE_PLACEHOLDER_HEIGHT_DP
    }
    val naturalW = srcWidthPx.toFloat()
    val naturalH = srcHeightPx.toFloat()
    val scale = minOf(1f, maxWidthDp / naturalW, maxHeightDp / naturalH)
    return (naturalW * scale).coerceAtLeast(1f) to (naturalH * scale).coerceAtLeast(1f)
}

internal fun computeInlineImageSizeDp(
    hintWidthPx: Int?,
    hintHeightPx: Int?,
    loadedWidthPx: Int?,
    loadedHeightPx: Int?,
): Pair<Float, Float> {
    val rawW = loadedWidthPx ?: hintWidthPx
    val rawH = loadedHeightPx ?: hintHeightPx
    if (rawW == null || rawH == null || rawW <= 0 || rawH <= 0) {
        val single = (rawW ?: rawH)?.toFloat()?.coerceIn(INLINE_IMAGE_MIN_DP, INLINE_IMAGE_MAX_DP)
            ?: INLINE_IMAGE_DEFAULT_DP
        return single to single
    }
    val w = rawW.toFloat()
    val h = rawH.toFloat()
    val maxSide = maxOf(w, h)
    val targetMax = maxSide.coerceIn(INLINE_IMAGE_MIN_DP, INLINE_IMAGE_MAX_DP)
    val scale = targetMax / maxSide
    val outW = (w * scale).coerceAtLeast(12f)
    val outH = (h * scale).coerceAtLeast(12f)
    return outW to outH
}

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

    val resolvedSizes = remember(parsed) {
        mutableStateMapOf<String, Pair<Int, Int>>().apply {
            for (url in parsed.imageUrls) {
                ReplyImageSizeCache.get(url)?.let { put(url, it) }
            }
        }
    }
    val displayBlocks = ReplyRichTextParser.mergeInlineSmallImages(
        blocks = parsed.blocks,
        resolvedSizes = resolvedSizes,
    )

    val colorScheme = MaterialTheme.colorScheme
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val context = LocalContext.current
    val currentOnMemberClick by rememberUpdatedState(onMemberClick)
    val currentOnLinkClick by rememberUpdatedState(onLinkClick)
    val currentOnImageClick by rememberUpdatedState(onImageClick)

    val onImageSizeResolved: (String, Int, Int) -> Unit = remember(resolvedSizes) {
        { url, width, height ->
            if (width > 0 && height > 0) {
                val size = width to height
                ReplyImageSizeCache.put(url, size)
                if (resolvedSizes[url] != size) {
                    resolvedSizes[url] = size
                }
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        displayBlocks.forEachIndexed { blockIdx, block ->
            val blockKey: Any = when (block) {
                is ReplyBlock.ImageBlock -> "img_${block.index}"
                is ReplyBlock.CodeBlock -> "code_${block.code.hashCode()}_$blockIdx"
                is ReplyBlock.TextBlock -> "text_${block.isQuote}_${block.inlineImages.firstOrNull()?.index ?: -1}_$blockIdx"
            }
            key(blockKey) {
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
                    val inlineContent = if (block.inlineImages.isEmpty()) {
                        emptyMap()
                    } else {
                        block.inlineImages.associate { inlineImg ->
                            val loaded = resolvedSizes[inlineImg.url]
                            val (wDp, hDp) = computeInlineImageSizeDp(
                                hintWidthPx = inlineImg.hintWidthPx,
                                hintHeightPx = inlineImg.hintHeightPx,
                                loadedWidthPx = loaded?.first,
                                loadedHeightPx = loaded?.second,
                            )
                            inlineImg.id to InlineTextContent(
                                placeholder = Placeholder(
                                    width = wDp.sp,
                                    height = hDp.sp,
                                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                                ),
                            ) {
                                val imageRequest = remember(inlineImg.url, context) {
                                    ImageRequest.Builder(context)
                                        .data(inlineImg.url)
                                        .size(INLINE_IMAGE_DECODE_MAX_PX, INLINE_IMAGE_DECODE_MAX_PX)
                                        .precision(Precision.INEXACT)
                                        .crossfade(true)
                                        .build()
                                }
                                AsyncImage(
                                    model = imageRequest,
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    onSuccess = { state ->
                                        val w = state.result.image.width
                                        val h = state.result.image.height
                                        // Only cache if not downscaled to the inline decode cap
                                        if (w < INLINE_IMAGE_DECODE_MAX_PX && h < INLINE_IMAGE_DECODE_MAX_PX) {
                                            onImageSizeResolved(inlineImg.url, w, h)
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clickable {
                                            currentOnImageClick(parsed.imageUrls, inlineImg.index)
                                        },
                                )
                            }
                        }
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
                                inlineContent = inlineContent,
                                style = bodyStyle,
                                color = colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    } else {
                        Text(
                            text = annotated,
                            inlineContent = inlineContent,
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
                    ReplyBlockImage(
                        block = block,
                        loadedSize = resolvedSizes[block.url],
                        onSizeResolved = { w, h -> onImageSizeResolved(block.url, w, h) },
                        onClick = { currentOnImageClick(parsed.imageUrls, block.index) },
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun ReplyBlockImage(
    block: ReplyBlock.ImageBlock,
    loadedSize: Pair<Int, Int>?,
    onSizeResolved: (Int, Int) -> Unit,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val colorScheme = MaterialTheme.colorScheme
    var loadFailed by remember(block.url) { mutableStateOf(false) }

    if (loadFailed) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = colorScheme.surfaceVariant,
            modifier = Modifier.clickable(onClick = onClick),
        ) {
            Text(
                text = "图片加载失败",
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val availableWidthDp = maxWidth.value.coerceAtLeast(1f)
        val decodeWidthPx = with(density) { maxWidth.roundToPx() }.coerceAtLeast(BLOCK_IMAGE_MIN_DECODE_PX)
        val decodeHeightPx = with(density) { BLOCK_IMAGE_MAX_HEIGHT_DP.dp.roundToPx() }.coerceAtLeast(BLOCK_IMAGE_MIN_DECODE_PX)

        val effectiveSize = loadedSize
            ?: if (block.hintWidthPx != null && block.hintHeightPx != null) {
                block.hintWidthPx to block.hintHeightPx
            } else {
                null
            }
        val (displayWidthDp, displayHeightDp) = if (effectiveSize != null) {
            computeBlockImageSizeDp(
                srcWidthPx = effectiveSize.first,
                srcHeightPx = effectiveSize.second,
                maxWidthDp = availableWidthDp,
                maxHeightDp = BLOCK_IMAGE_MAX_HEIGHT_DP,
            )
        } else {
            BLOCK_IMAGE_PLACEHOLDER_WIDTH_DP to BLOCK_IMAGE_PLACEHOLDER_HEIGHT_DP
        }

        val isLoaded = loadedSize != null
        val useRoundedCorner = !isLoaded || maxOf(displayWidthDp, displayHeightDp) >= BLOCK_IMAGE_ROUNDED_THRESHOLD_DP
        val shape = if (useRoundedCorner) RoundedCornerShape(8.dp) else RoundedCornerShape(0.dp)
        val bgColor = if (isLoaded) Color.Transparent else colorScheme.surfaceVariant

        val imageRequest = remember(block.url, decodeWidthPx, decodeHeightPx, context) {
            ImageRequest.Builder(context)
                .data(block.url)
                .size(decodeWidthPx, decodeHeightPx)
                .precision(Precision.INEXACT)
                .crossfade(true)
                .build()
        }

        AsyncImage(
            model = imageRequest,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            onSuccess = { state ->
                onSizeResolved(
                    state.result.image.width,
                    state.result.image.height,
                )
            },
            onError = {
                loadFailed = true
            },
            modifier = Modifier
                .size(width = displayWidthDp.dp, height = displayHeightDp.dp)
                .clip(shape)
                .background(bgColor)
                .clickable(onClick = onClick),
        )
    }
}

private fun buildReplyAnnotatedString(
    block: ReplyBlock.TextBlock,
    colorScheme: ColorScheme,
    onMemberClick: (String) -> Unit,
    onLinkClick: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    if (block.inlineImages.isEmpty()) {
        append(block.text)
    } else {
        val sortedInlines = block.inlineImages.sortedBy { it.position }
        var cursor = 0
        for (inlineImg in sortedInlines) {
            val pos = inlineImg.position
            if (pos < cursor || pos >= block.text.length) continue
            if (pos > cursor) {
                append(block.text.substring(cursor, pos))
            }
            appendInlineContent(
                id = inlineImg.id,
                alternateText = ReplyRichTextParser.INLINE_IMAGE_PLACEHOLDER.toString(),
            )
            cursor = pos + 1
        }
        if (cursor < block.text.length) {
            append(block.text.substring(cursor))
        }
    }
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
