package me.ghui.v2er.v3.core.ui.html

import kotlin.math.roundToInt
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

sealed interface ReplySpanStyle {
    data object Bold : ReplySpanStyle
    data object Italic : ReplySpanStyle
    data object Strikethrough : ReplySpanStyle
    data object InlineCode : ReplySpanStyle
    data class Link(val url: String) : ReplySpanStyle
    data class MemberMention(val username: String) : ReplySpanStyle
}

data class ReplySpan(
    val start: Int,
    val end: Int,
    val style: ReplySpanStyle,
)

data class ReplyInlineImage(
    val id: String,
    val url: String,
    val index: Int,
    val position: Int,
    val hintWidthPx: Int? = null,
    val hintHeightPx: Int? = null,
)

sealed interface ReplyBlock {
    data class TextBlock(
        val text: String,
        val spans: List<ReplySpan>,
        val isQuote: Boolean = false,
        val inlineImages: List<ReplyInlineImage> = emptyList(),
    ) : ReplyBlock

    data class CodeBlock(
        val code: String,
    ) : ReplyBlock

    data class ImageBlock(
        val url: String,
        val index: Int,
        val hintWidthPx: Int? = null,
        val hintHeightPx: Int? = null,
        val isEmojiHint: Boolean = false,
        val inlineWithPrev: Boolean = false,
        val inlineWithNext: Boolean = false,
        val hasSpaceBefore: Boolean = false,
        val hasSpaceAfter: Boolean = false,
    ) : ReplyBlock
}

data class ParsedReplyContent(
    val blocks: List<ReplyBlock>,
    val imageUrls: List<String>,
)

object ReplyRichTextParser {

    const val INLINE_IMAGE_PLACEHOLDER = '\uFFFC'
    const val INLINE_EMOJI_MAX_PX = 80

    private const val PARSE_CACHE_MAX_SIZE = 512

    private val MEMBER_PATH_REGEX = Regex("^(?:https?://[^/]+)?/member/([A-Za-z0-9_\\-]+)(?:[/?#].*)?$", RegexOption.IGNORE_CASE)
    private val PLAIN_MENTION_REGEX = Regex("(?<![A-Za-z0-9_@])@([A-Za-z0-9_\\-]{1,32})")
    private val COMPLEX_HTML_TAG_REGEX = Regex("<(?:table|iframe|video|audio|svg)\\b", RegexOption.IGNORE_CASE)
    private val STYLE_WIDTH_REGEX = Regex("(?:^|;)\\s*width\\s*:\\s*(\\d+(?:\\.\\d+)?)px", RegexOption.IGNORE_CASE)
    private val STYLE_HEIGHT_REGEX = Regex("(?:^|;)\\s*height\\s*:\\s*(\\d+(?:\\.\\d+)?)px", RegexOption.IGNORE_CASE)
    private val EMOJI_CLASS_REGEX = Regex("\\b(?:emoji|twemoji|smiley|smilie|emoticon|face)\\b", RegexOption.IGNORE_CASE)

    private val cacheLock = Any()
    private val parseCache = object : LinkedHashMap<String, ParsedReplyContent>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ParsedReplyContent>?): Boolean =
            size > PARSE_CACHE_MAX_SIZE
    }

    fun isInlineEmojiSize(widthPx: Int, heightPx: Int): Boolean =
        widthPx in 1..INLINE_EMOJI_MAX_PX && heightPx in 1..INLINE_EMOJI_MAX_PX

    fun requiresWebView(html: String): Boolean =
        html.isNotBlank() && COMPLEX_HTML_TAG_REGEX.containsMatchIn(html)

    fun prewarm(htmlList: List<String>, baseUrl: String = HtmlSanitizer.DEFAULT_BASE_URL) {
        for (html in htmlList) {
            if (html.isNotBlank()) {
                parse(html, baseUrl)
            }
        }
    }

    fun mergeInlineSmallImages(
        blocks: List<ReplyBlock>,
        resolvedSizes: Map<String, Pair<Int, Int>>,
    ): List<ReplyBlock> {
        if (blocks.isEmpty()) return blocks

        val promotedIndices = HashSet<Int>()
        for (i in blocks.indices) {
            val block = blocks[i] as? ReplyBlock.ImageBlock ?: continue
            if (!block.inlineWithPrev && !block.inlineWithNext) continue
            val size = resolvedSizes[block.url]
                ?: if (block.hintWidthPx != null && block.hintHeightPx != null) {
                    block.hintWidthPx to block.hintHeightPx
                } else {
                    null
                }
            if (size != null && isInlineEmojiSize(size.first, size.second)) {
                promotedIndices.add(i)
            }
        }
        if (promotedIndices.isEmpty()) return blocks

        val result = mutableListOf<ReplyBlock>()

        fun appendToLastTextBlock(
            prefixSpace: Boolean,
            appendText: String,
            appendSpans: List<ReplySpan>,
            appendInlineImages: List<ReplyInlineImage>,
        ) {
            val last = result.last() as ReplyBlock.TextBlock
            val sb = StringBuilder(last.text)
            if (prefixSpace && sb.isNotEmpty() && !sb.last().isWhitespace()) {
                sb.append(' ')
            }
            val offset = sb.length
            sb.append(appendText)
            val mergedSpans = ArrayList<ReplySpan>(last.spans.size + appendSpans.size)
            mergedSpans.addAll(last.spans)
            for (span in appendSpans) {
                mergedSpans.add(span.copy(start = span.start + offset, end = span.end + offset))
            }
            val mergedInlines = ArrayList<ReplyInlineImage>(last.inlineImages.size + appendInlineImages.size)
            mergedInlines.addAll(last.inlineImages)
            for (img in appendInlineImages) {
                mergedInlines.add(img.copy(position = img.position + offset))
            }
            result[result.lastIndex] = last.copy(
                text = sb.toString(),
                spans = mergedSpans,
                inlineImages = mergedInlines,
            )
        }

        for (i in blocks.indices) {
            val block = blocks[i]
            val prevPromotedImg = if (i > 0 && (i - 1) in promotedIndices) {
                blocks[i - 1] as? ReplyBlock.ImageBlock
            } else {
                null
            }

            when {
                i in promotedIndices -> {
                    val img = block as ReplyBlock.ImageBlock
                    val size = resolvedSizes[img.url]
                    val inlineImg = ReplyInlineImage(
                        id = "img_${img.index}",
                        url = img.url,
                        index = img.index,
                        position = 0,
                        hintWidthPx = size?.first ?: img.hintWidthPx,
                        hintHeightPx = size?.second ?: img.hintHeightPx,
                    )
                    val last = result.lastOrNull() as? ReplyBlock.TextBlock
                    if (img.inlineWithPrev && last != null && !last.isQuote) {
                        appendToLastTextBlock(
                            prefixSpace = img.hasSpaceBefore,
                            appendText = INLINE_IMAGE_PLACEHOLDER.toString(),
                            appendSpans = emptyList(),
                            appendInlineImages = listOf(inlineImg),
                        )
                    } else {
                        result.add(
                            ReplyBlock.TextBlock(
                                text = INLINE_IMAGE_PLACEHOLDER.toString(),
                                spans = emptyList(),
                                isQuote = false,
                                inlineImages = listOf(inlineImg),
                            ),
                        )
                    }
                }
                block is ReplyBlock.TextBlock && !block.isQuote && prevPromotedImg != null && prevPromotedImg.inlineWithNext -> {
                    val last = result.lastOrNull() as? ReplyBlock.TextBlock
                    if (last != null && !last.isQuote) {
                        appendToLastTextBlock(
                            prefixSpace = prevPromotedImg.hasSpaceAfter,
                            appendText = block.text,
                            appendSpans = block.spans,
                            appendInlineImages = block.inlineImages,
                        )
                    } else {
                        result.add(block)
                    }
                }
                else -> result.add(block)
            }
        }
        return result
    }

    fun parse(
        html: String,
        baseUrl: String = HtmlSanitizer.DEFAULT_BASE_URL,
    ): ParsedReplyContent {
        if (html.isBlank()) {
            return ParsedReplyContent(blocks = emptyList(), imageUrls = emptyList())
        }

        val cacheKey = "$baseUrl\u0000$html"
        synchronized(cacheLock) {
            parseCache[cacheKey]?.let { return it }
        }

        val doc = Jsoup.parseBodyFragment(html, baseUrl)
        val blocks = mutableListOf<ReplyBlock>()
        val imageUrls = mutableListOf<String>()

        val currentText = StringBuilder()
        val currentSpans = mutableListOf<ReplySpan>()
        val currentInlineImages = mutableListOf<ReplyInlineImage>()
        var flushCount = 0
        var pendingImageBlockIndex: Int? = null
        var pendingSpaceAfterImage = false

        fun clearPendingImage() {
            pendingImageBlockIndex = null
            pendingSpaceAfterImage = false
        }

        fun markPendingImageInlineNext(hasSpaceAfter: Boolean) {
            val idx = pendingImageBlockIndex ?: return
            val prev = blocks.getOrNull(idx) as? ReplyBlock.ImageBlock
            if (prev != null) {
                blocks[idx] = prev.copy(
                    inlineWithNext = true,
                    hasSpaceAfter = prev.hasSpaceAfter || hasSpaceAfter,
                )
            }
            clearPendingImage()
        }

        fun endsWithNewLine(sb: StringBuilder): Boolean {
            for (i in sb.length - 1 downTo 0) {
                val ch = sb[i]
                if (ch == '\n' || ch == '\r') return true
                if (ch != ' ' && ch != '\t') return false
            }
            return false
        }

        fun flushTextBlock(isQuote: Boolean = false) {
            val raw = currentText.toString()
            if (raw.isBlank() && currentInlineImages.isEmpty()) {
                currentText.clear()
                currentSpans.clear()
                currentInlineImages.clear()
                return
            }
            val leadingTrim = raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
            val trailingTrim = raw.indexOfLast { !it.isWhitespace() } + 1
            val trimmed = raw.substring(leadingTrim, trailingTrim)

            val adjustedSpans = currentSpans.mapNotNull { span ->
                val s = (span.start - leadingTrim).coerceIn(0, trimmed.length)
                val e = (span.end - leadingTrim).coerceIn(0, trimmed.length)
                if (e > s) span.copy(start = s, end = e) else null
            }.toMutableList()

            val adjustedInlineImages = currentInlineImages.mapNotNull { img ->
                val p = img.position - leadingTrim
                if (p in trimmed.indices) img.copy(position = p) else null
            }

            appendPlainMentions(trimmed, adjustedSpans)

            blocks.add(
                ReplyBlock.TextBlock(
                    text = trimmed,
                    spans = adjustedSpans,
                    isQuote = isQuote,
                    inlineImages = adjustedInlineImages,
                ),
            )
            flushCount++
            currentText.clear()
            currentSpans.clear()
            currentInlineImages.clear()
        }

        fun ensureNewLine() {
            clearPendingImage()
            if (currentText.isNotEmpty() && !currentText.endsWith("\n")) {
                currentText.append('\n')
            }
        }

        fun walkInline(node: Node) {
            when (node) {
                is TextNode -> {
                    val text = node.wholeText
                    if (text.isNotEmpty()) {
                        if (pendingImageBlockIndex != null) {
                            val firstNonHorizIdx = text.indexOfFirst { it != ' ' && it != '\t' }
                            when {
                                firstNonHorizIdx == -1 -> {
                                    // Pure horizontal spaces/tabs between image and next inline node
                                    pendingSpaceAfterImage = true
                                }
                                text[firstNonHorizIdx] == '\n' || text[firstNonHorizIdx] == '\r' -> {
                                    clearPendingImage()
                                }
                                else -> {
                                    markPendingImageInlineNext(
                                        hasSpaceAfter = pendingSpaceAfterImage || firstNonHorizIdx > 0,
                                    )
                                }
                            }
                        }
                        currentText.append(text)
                    }
                }
                is Element -> {
                    when (val tag = node.tagName().lowercase()) {
                        "br" -> {
                            clearPendingImage()
                            currentText.append('\n')
                        }
                        "img" -> {
                            val rawSrc = node.attr("src").ifBlank { node.attr("data-src") }
                            val resolved = HtmlSanitizer.normalizeUrl(rawSrc, baseUrl)
                            if (resolved.isNotBlank()) {
                                val meta = extractImgMeta(node)
                                val index = imageUrls.size
                                imageUrls.add(resolved)
                                if (meta.isEmojiHint) {
                                    if (pendingImageBlockIndex != null) {
                                        markPendingImageInlineNext(hasSpaceAfter = pendingSpaceAfterImage)
                                    }
                                    val pos = currentText.length
                                    currentText.append(INLINE_IMAGE_PLACEHOLDER)
                                    currentInlineImages.add(
                                        ReplyInlineImage(
                                            id = "img_$index",
                                            url = resolved,
                                            index = index,
                                            position = pos,
                                            hintWidthPx = meta.widthPx,
                                            hintHeightPx = meta.heightPx,
                                        ),
                                    )
                                } else {
                                    val hadPendingImg = pendingImageBlockIndex != null
                                    val spaceFromPendingImg = pendingSpaceAfterImage
                                    if (hadPendingImg) {
                                        markPendingImageInlineNext(hasSpaceAfter = spaceFromPendingImg)
                                    }
                                    val hasInlineTextBefore = currentText.isNotEmpty() &&
                                        currentText.any { !it.isWhitespace() } &&
                                        !endsWithNewLine(currentText)
                                    val hasSpaceBefore = when {
                                        hasInlineTextBefore -> currentText.last().let { it == ' ' || it == '\t' }
                                        hadPendingImg -> spaceFromPendingImg
                                        else -> false
                                    }
                                    val inlineWithPrev = hasInlineTextBefore || hadPendingImg
                                    flushTextBlock()
                                    blocks.add(
                                        ReplyBlock.ImageBlock(
                                            url = resolved,
                                            index = index,
                                            hintWidthPx = meta.widthPx,
                                            hintHeightPx = meta.heightPx,
                                            isEmojiHint = false,
                                            inlineWithPrev = inlineWithPrev,
                                            hasSpaceBefore = hasSpaceBefore,
                                        ),
                                    )
                                    pendingImageBlockIndex = blocks.lastIndex
                                    pendingSpaceAfterImage = false
                                }
                            }
                        }
                        "pre" -> {
                            clearPendingImage()
                            flushTextBlock()
                            val codeText = node.wholeText().trim('\n', '\r')
                            if (codeText.isNotBlank()) {
                                blocks.add(ReplyBlock.CodeBlock(code = codeText))
                            }
                        }
                        "blockquote" -> {
                            clearPendingImage()
                            flushTextBlock()
                            val quoteText = StringBuilder()
                            val quoteSpans = mutableListOf<ReplySpan>()
                            extractSimpleText(node, baseUrl, quoteText, quoteSpans)
                            val rawQuote = quoteText.toString()
                            if (rawQuote.isNotBlank()) {
                                val lead = rawQuote.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
                                val trail = rawQuote.indexOfLast { !it.isWhitespace() } + 1
                                val trimmed = rawQuote.substring(lead, trail)
                                val adjusted = quoteSpans.mapNotNull { span ->
                                    val s = (span.start - lead).coerceIn(0, trimmed.length)
                                    val e = (span.end - lead).coerceIn(0, trimmed.length)
                                    if (e > s) span.copy(start = s, end = e) else null
                                }.toMutableList()
                                appendPlainMentions(trimmed, adjusted)
                                blocks.add(
                                    ReplyBlock.TextBlock(
                                        text = trimmed,
                                        spans = adjusted,
                                        isQuote = true,
                                    ),
                                )
                            }
                        }
                        "a" -> {
                            // If <a> wraps only <img>(s) with no visible text, walk children without link span
                            val childImgs = node.select("img")
                            if (childImgs.isNotEmpty() && node.text().isBlank()) {
                                for (childImg in childImgs) {
                                    walkInline(childImg)
                                }
                                return
                            }
                            val href = node.attr("href").trim()
                            val memberMatch = MEMBER_PATH_REGEX.matchEntire(href)
                            val startFlushCount = flushCount
                            var start = currentText.length
                            if (memberMatch != null && currentText.endsWith("@")) {
                                // Include preceding '@' in the clickable mention span
                                start -= 1
                            }
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (flushCount == startFlushCount && end > start && href.isNotBlank()) {
                                val style = if (memberMatch != null) {
                                    ReplySpanStyle.MemberMention(memberMatch.groupValues[1])
                                } else {
                                    ReplySpanStyle.Link(HtmlSanitizer.normalizeUrl(href, baseUrl))
                                }
                                currentSpans.add(ReplySpan(start = start, end = end, style = style))
                            }
                        }
                        "code" -> {
                            val startFlushCount = flushCount
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (flushCount == startFlushCount && end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.InlineCode))
                            }
                        }
                        "b", "strong" -> {
                            val startFlushCount = flushCount
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (flushCount == startFlushCount && end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.Bold))
                            }
                        }
                        "i", "em" -> {
                            val startFlushCount = flushCount
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (flushCount == startFlushCount && end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.Italic))
                            }
                        }
                        "del", "s", "strike" -> {
                            val startFlushCount = flushCount
                            val start = currentText.length
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            val end = currentText.length
                            if (flushCount == startFlushCount && end > start) {
                                currentSpans.add(ReplySpan(start, end, ReplySpanStyle.Strikethrough))
                            }
                        }
                        "p", "div", "li", "h1", "h2", "h3", "h4", "h5", "h6" -> {
                            ensureNewLine()
                            if (tag == "li") {
                                currentText.append("• ")
                            }
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                            ensureNewLine()
                        }
                        "script", "style" -> Unit
                        else -> {
                            for (child in node.childNodes()) {
                                walkInline(child)
                            }
                        }
                    }
                }
            }
        }

        for (child in doc.body().childNodes()) {
            walkInline(child)
        }
        flushTextBlock()

        val parsed = ParsedReplyContent(
            blocks = blocks,
            imageUrls = imageUrls,
        )
        synchronized(cacheLock) {
            parseCache[cacheKey] = parsed
        }
        return parsed
    }

    private data class ImgMeta(
        val widthPx: Int?,
        val heightPx: Int?,
        val isEmojiHint: Boolean,
    )

    private fun extractImgMeta(node: Element): ImgMeta {
        val style = node.attr("style")
        val widthPx = parsePxAttr(node.attr("width"))
            ?: STYLE_WIDTH_REGEX.find(style)?.groupValues?.get(1)?.toFloatOrNull()?.roundToInt()?.takeIf { it > 0 }
        val heightPx = parsePxAttr(node.attr("height"))
            ?: STYLE_HEIGHT_REGEX.find(style)?.groupValues?.get(1)?.toFloatOrNull()?.roundToInt()?.takeIf { it > 0 }
        val isEmojiClass = EMOJI_CLASS_REGEX.containsMatchIn(node.attr("class"))
        val isExplicitSmall = when {
            widthPx != null && heightPx != null -> isInlineEmojiSize(widthPx, heightPx)
            widthPx != null -> widthPx in 1..INLINE_EMOJI_MAX_PX
            heightPx != null -> heightPx in 1..INLINE_EMOJI_MAX_PX
            else -> false
        }
        return ImgMeta(
            widthPx = widthPx,
            heightPx = heightPx,
            isEmojiHint = isEmojiClass || isExplicitSmall,
        )
    }

    private fun parsePxAttr(raw: String): Int? {
        val cleaned = raw.trim().removeSuffix("px").removeSuffix("PX").trim()
        if (cleaned.isEmpty()) return null
        return cleaned.toFloatOrNull()?.roundToInt()?.takeIf { it > 0 }
    }

    private fun extractSimpleText(
        element: Element,
        baseUrl: String,
        out: StringBuilder,
        spans: MutableList<ReplySpan>,
    ) {
        for (child in element.childNodes()) {
            when (child) {
                is TextNode -> out.append(child.wholeText)
                is Element -> when (child.tagName().lowercase()) {
                    "br" -> out.append('\n')
                    "a" -> {
                        val href = child.attr("href").trim()
                        val memberMatch = MEMBER_PATH_REGEX.matchEntire(href)
                        var start = out.length
                        if (memberMatch != null && out.endsWith("@")) {
                            start -= 1
                        }
                        extractSimpleText(child, baseUrl, out, spans)
                        val end = out.length
                        if (end > start && href.isNotBlank()) {
                            val style = if (memberMatch != null) {
                                ReplySpanStyle.MemberMention(memberMatch.groupValues[1])
                            } else {
                                ReplySpanStyle.Link(HtmlSanitizer.normalizeUrl(href, baseUrl))
                            }
                            spans.add(ReplySpan(start, end, style))
                        }
                    }
                    "code" -> {
                        val start = out.length
                        extractSimpleText(child, baseUrl, out, spans)
                        val end = out.length
                        if (end > start) spans.add(ReplySpan(start, end, ReplySpanStyle.InlineCode))
                    }
                    "p", "div" -> {
                        if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        extractSimpleText(child, baseUrl, out, spans)
                        if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    }
                    "script", "style" -> Unit
                    else -> extractSimpleText(child, baseUrl, out, spans)
                }
            }
        }
    }

    private fun appendPlainMentions(
        text: String,
        spans: MutableList<ReplySpan>,
    ) {
        for (match in PLAIN_MENTION_REGEX.findAll(text)) {
            val start = match.range.first
            val end = match.range.last + 1
            val overlapsExisting = spans.any { existing ->
                (existing.style is ReplySpanStyle.Link ||
                    existing.style is ReplySpanStyle.MemberMention ||
                    existing.style is ReplySpanStyle.InlineCode) &&
                    start < existing.end && end > existing.start
            }
            if (!overlapsExisting) {
                spans.add(
                    ReplySpan(
                        start = start,
                        end = end,
                        style = ReplySpanStyle.MemberMention(match.groupValues[1]),
                    ),
                )
            }
        }
    }
}
