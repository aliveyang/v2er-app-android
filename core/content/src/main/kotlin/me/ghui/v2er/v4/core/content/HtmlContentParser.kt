package me.ghui.v2er.v4.core.content

import me.ghui.v2er.v4.core.forum.ContentBlock
import me.ghui.v2er.v4.core.forum.InlineSpan
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import java.net.URI

/**
 * 将 V2EX HTML 与 Discourse Cooked HTML 统一解析为 [ContentBlock] 列表。
 *
 * 纯 Jsoup 实现，不依赖 Android 框架，可在 JVM 单元测试中直接运行。
 * - 纯文本且无 HTML 实体时跳过 Jsoup，直走 O(N) 轻量 `@mention` 扫描快路径。
 * - DOM 解析采用单遍自顶向下遍历，传递排除祖先与有效链接上下文，避免 O(D×N) 重复子树扫描。
 */
object HtmlContentParser {

    private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

    private val SKIP_TAGS = setOf(
        "script", "style", "noscript", "template", "head", "title", "meta", "link",
    )

    private val INLINE_TAGS = setOf(
        "span", "font", "u", "sub", "sup", "small", "mark", "abbr", "kbd", "samp",
        "var", "time", "q", "cite", "big", "tt", "ins", "wbr", "label",
    )

    private val INLINE_FORMAT_TAGS = setOf(
        "strong", "b", "em", "i", "del", "s", "strike", "code",
    )

    private val CONTAINER_TAGS = setOf(
        "div", "section", "article", "main", "header", "footer", "figure", "figcaption",
        "center", "body", "html",
    )

    private val EMBEDDED_MEDIA_TAGS = setOf("iframe", "video", "audio", "embed", "object")

    private val MENTION_REGEX = Regex("(?<![A-Za-z0-9._%+-])@([A-Za-z0-9_][A-Za-z0-9_-]*)")
    private val MEMBER_PATH_REGEX = Regex("^/(?:member|u)/([^/]+)(?:/.*)?$")
    private val WHITESPACE_REGEX = Regex("[\\s\\u00A0]+")
    private val LANGUAGE_CLASS_REGEX = Regex("^(?:lang|language)-([A-Za-z0-9_+#.-]+)$", RegexOption.IGNORE_CASE)
    private val SCHEME_REGEX = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
    private val DIGITS_REGEX = Regex("\\d+")
    private val POST_FLOOR_REGEX = Regex("/post_(\\d+)")

    private const val MAX_DEPTH = 64
    private const val MAX_INLINE_IMAGE_DIMENSION = 48
    private const val MAX_TOP_LEVEL_BLOCKS = 400
    private const val MAX_PARSED_TABLE_ROWS = 120
    private const val MAX_PARSED_TABLE_COLS = 24
    private const val MAX_EXTRACTED_TABLE_IMAGES = 32

    private val LINK_ALLOWED_SCHEMES = setOf("http", "https", "mailto")
    private val RESOURCE_ALLOWED_SCHEMES = setOf("http", "https")

    private data class TextStyle(
        val bold: Boolean = false,
        val italic: Boolean = false,
        val strikethrough: Boolean = false,
    )

    private class ParsedBaseUrl(raw: String) {
        val trimmed: String = raw.trim()
        val uri: URI? = if (trimmed.isEmpty()) null else runCatching { URI(trimmed) }.getOrNull()
        val hostLower: String? = uri?.host?.lowercase()
        val rootHostLower: String? = hostLower?.removePrefix("www.")
        val protocolRelativeScheme: String = trimmed
            .substringBefore("://", missingDelimiterValue = "")
            .lowercase()
            .takeIf { trimmed.contains("://") && it in RESOURCE_ALLOWED_SCHEMES }
            ?: "https"
    }

    /**
     * 累加相邻同类 [InlineSpan.Text] / [InlineSpan.Link] 文本到 [StringBuilder]，消除 O(K²) 字符串拼接拷贝。
     */
    private class SpanAccumulator {
        private val committed = ArrayList<InlineSpan>()
        private var bufKind: Int = KIND_NONE
        private var bufStyle: TextStyle = PLAIN_STYLE
        private var bufLinkUrl: String? = null
        private val buf = StringBuilder()

        val isEmpty: Boolean
            get() = committed.isEmpty() && bufKind == KIND_NONE

        fun mark(): Int = committed.size + if (bufKind == KIND_NONE) 0 else 1

        fun hasGrownSince(mark: Int, prevBufLen: Int): Boolean =
            mark() > mark || buf.length > prevBufLen

        fun currentBufLen(): Int = buf.length

        fun append(span: InlineSpan) {
            when (span) {
                is InlineSpan.Text -> {
                    if (span.text.isEmpty()) return
                    val style = TextStyle(span.bold, span.italic, span.strikethrough)
                    if (bufKind == KIND_TEXT && bufStyle == style) {
                        buf.append(span.text)
                    } else {
                        flushBuffer()
                        bufKind = KIND_TEXT
                        bufStyle = style
                        buf.append(span.text)
                    }
                }
                is InlineSpan.Link -> {
                    if (bufKind == KIND_LINK && bufLinkUrl == span.url) {
                        buf.append(span.text)
                    } else {
                        flushBuffer()
                        bufKind = KIND_LINK
                        bufLinkUrl = span.url
                        buf.append(span.text)
                    }
                }
                else -> {
                    flushBuffer()
                    committed.add(span)
                }
            }
        }

        fun drain(): List<InlineSpan> {
            flushBuffer()
            if (committed.isEmpty()) return emptyList()
            val result = committed.toList()
            committed.clear()
            return result
        }

        private fun flushBuffer() {
            when (bufKind) {
                KIND_TEXT -> {
                    if (buf.isNotEmpty()) {
                        committed.add(
                            InlineSpan.Text(
                                text = buf.toString(),
                                bold = bufStyle.bold,
                                italic = bufStyle.italic,
                                strikethrough = bufStyle.strikethrough,
                            ),
                        )
                    }
                    buf.setLength(0)
                    bufKind = KIND_NONE
                }
                KIND_LINK -> {
                    val url = bufLinkUrl
                    if (url != null) {
                        committed.add(InlineSpan.Link(text = buf.toString(), url = url))
                    }
                    buf.setLength(0)
                    bufLinkUrl = null
                    bufKind = KIND_NONE
                }
            }
        }

        companion object {
            private const val KIND_NONE = 0
            private const val KIND_TEXT = 1
            private const val KIND_LINK = 2
            private val PLAIN_STYLE = TextStyle()
        }
    }

    // ---------------------------------------------------------------------
    // 公共 API
    // ---------------------------------------------------------------------

    fun parse(html: String, baseUrl: String = ""): List<ContentBlock> {
        if (html.isBlank()) return emptyList()
        // 纯文本且不含 HTML 实体时跳过 Jsoup DOM 分配，提速 50x–100x。
        if (!html.contains('<') && !html.contains('&')) {
            return parsePlainTextFast(html)
        }
        val body = Jsoup.parseBodyFragment(html).body()
        return parseElement(body, baseUrl)
    }

    /**
     * 直接解析已有的 Jsoup [Element] 子树，避免调用方先 `.html()` 序列化再二次 `Jsoup.parseBodyFragment`。
     */
    fun parseElement(element: Element, baseUrl: String = ""): List<ContentBlock> {
        val ctx = ParsedBaseUrl(baseUrl)
        val parsed = parseNodes(
            nodes = element.childNodes(),
            ctx = ctx,
            depth = 0,
            inExcludedAncestor = isExcludedContainerClass(element),
            inValidAnchor = false,
        )
        return if (parsed.size > MAX_TOP_LEVEL_BLOCKS) {
            parsed.take(MAX_TOP_LEVEL_BLOCKS) + ContentBlock.HtmlFallback(
                plainText = "内容过长，已省略剩余 ${parsed.size - MAX_TOP_LEVEL_BLOCKS} 个内容块",
                sourceUrl = baseUrl.takeIf { it.isNotBlank() },
            )
        } else {
            parsed
        }
    }

    /**
     * 递归提取所有图片 URL（含 Quote / Collapsible / List 内部），去重并保持出现顺序。
     */
    fun extractImageUrls(blocks: List<ContentBlock>): List<String> {
        val seen = LinkedHashSet<String>()

        fun walk(list: List<ContentBlock>) {
            for (block in list) {
                when (block) {
                    is ContentBlock.Image -> seen += block.url
                    is ContentBlock.Quote -> walk(block.blocks)
                    is ContentBlock.Collapsible -> walk(block.blocks)
                    is ContentBlock.BulletList -> block.items.forEach(::walk)
                    is ContentBlock.OrderedList -> block.items.forEach(::walk)
                    else -> Unit
                }
            }
        }

        walk(blocks)
        return seen.toList()
    }

    // ---------------------------------------------------------------------
    // 纯文本快路径
    // ---------------------------------------------------------------------

    private fun parsePlainTextFast(raw: String): List<ContentBlock> {
        val acc = SpanAccumulator()
        appendRawText(raw, acc)
        val spans = trimSpans(acc.drain())
        return if (spans.any(::spanHasContent)) {
            listOf(ContentBlock.Paragraph(spans))
        } else {
            emptyList()
        }
    }

    // ---------------------------------------------------------------------
    // 块级解析
    // ---------------------------------------------------------------------

    private fun parseNodes(
        nodes: List<Node>,
        ctx: ParsedBaseUrl,
        depth: Int,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val out = ArrayList<ContentBlock>()
        val pending = SpanAccumulator()

        fun flush() = flushPendingSpans(pending, out)

        for (node in nodes) {
            when (node) {
                is TextNode -> appendRawText(node.wholeText, pending)
                is Element -> {
                    if (shouldSkipElement(node)) continue
                    val tag = node.normalName()
                    val nextExcluded = inExcludedAncestor || isExcludedContainerClass(node)
                    when {
                        tag in SKIP_TAGS -> Unit
                        tag in HEADING_TAGS -> {
                            flush()
                            val level = tag[1] - '0'
                            val headingPending = SpanAccumulator()
                            val headingImages = ArrayList<ContentBlock>()
                            collectInlinePreservingImages(
                                nodes = node.childNodes(),
                                ctx = ctx,
                                style = TextStyle(),
                                pending = headingPending,
                                extractedImages = headingImages,
                                linkUrl = null,
                                depth = depth + 1,
                                inExcludedAncestor = nextExcluded,
                                inValidAnchor = inValidAnchor,
                            )
                            val spans = trimSpans(headingPending.drain())
                            if (spans.any(::spanHasContent)) {
                                out += ContentBlock.Heading(level, spans)
                            }
                            if (headingImages.isNotEmpty()) {
                                out += headingImages
                            }
                        }
                        tag == "p" -> {
                            flush()
                            out += parseParagraph(node, ctx, depth + 1, nextExcluded, inValidAnchor)
                        }
                        tag == "blockquote" -> {
                            flush()
                            parseQuote(node, ctx, depth + 1, nextExcluded)?.let { out += it }
                        }
                        tag == "aside" -> {
                            flush()
                            out += parseAside(node, ctx, depth + 1, nextExcluded, inValidAnchor)
                        }
                        tag == "pre" -> {
                            flush()
                            out += parseCodeBlock(node, depth + 1)
                        }
                        tag == "ul" || tag == "ol" -> {
                            flush()
                            out += parseList(node, ctx, depth + 1, nextExcluded)
                        }
                        tag == "details" -> {
                            flush()
                            out += parseDetails(node, ctx, depth + 1, nextExcluded)
                        }
                        tag == "table" -> {
                            flush()
                            out += parseTable(node, ctx, nextExcluded)
                        }
                        tag == "hr" -> {
                            flush()
                            out += ContentBlock.Divider
                        }
                        tag == "br" -> pending.append(InlineSpan.Text("\n"))
                        tag == "img" -> {
                            handleImgNode(node, ctx, pending, out, nextExcluded, inValidAnchor)
                        }
                        tag == "a" || tag in INLINE_TAGS || tag in INLINE_FORMAT_TAGS -> {
                            collectMixedInline(
                                nodes = listOf(node),
                                ctx = ctx,
                                style = TextStyle(),
                                pending = pending,
                                blocks = out,
                                linkUrl = null,
                                depth = depth + 1,
                                inExcludedAncestor = inExcludedAncestor,
                                inValidAnchor = inValidAnchor,
                            )
                        }
                        tag in EMBEDDED_MEDIA_TAGS -> {
                            val source = node.attr("src").trim().ifEmpty { node.attr("data").trim() }
                            val resolved = if (source.isNotEmpty()) {
                                resolveUrlInternal(source, ctx, RESOURCE_ALLOWED_SCHEMES)
                            } else {
                                null
                            }
                            val text = node.text().trim()
                            if (source.isNotEmpty() && resolved == null) {
                                // 非白名单 scheme 的嵌入资源直接丢弃，不生成 HtmlFallback
                            } else if (text.isNotEmpty() || resolved != null) {
                                flush()
                                out += ContentBlock.HtmlFallback(
                                    plainText = text.ifEmpty { resolved.orEmpty() },
                                    sourceUrl = resolved,
                                )
                            }
                        }
                        tag in CONTAINER_TAGS -> {
                            flush()
                            out += parseNodes(node.childNodes(), ctx, depth + 1, nextExcluded, inValidAnchor)
                        }
                        else -> {
                            flush()
                            out += parseNodes(node.childNodes(), ctx, depth + 1, nextExcluded, inValidAnchor)
                        }
                    }
                }
                else -> Unit
            }
        }
        flush()
        return out
    }

    private fun flushPendingSpans(pending: SpanAccumulator, out: MutableList<ContentBlock>) {
        if (pending.isEmpty) return
        val spans = trimSpans(pending.drain())
        if (spans.any(::spanHasContent)) {
            out += ContentBlock.Paragraph(spans)
        }
    }

    private fun parseParagraph(
        p: Element,
        ctx: ParsedBaseUrl,
        depth: Int,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val out = ArrayList<ContentBlock>()
        val pending = SpanAccumulator()
        collectMixedInline(
            nodes = p.childNodes(),
            ctx = ctx,
            style = TextStyle(),
            pending = pending,
            blocks = out,
            linkUrl = null,
            depth = depth,
            inExcludedAncestor = inExcludedAncestor,
            inValidAnchor = inValidAnchor,
        )
        flushPendingSpans(pending, out)
        return out
    }

    private fun parseAside(
        element: Element,
        ctx: ParsedBaseUrl,
        depth: Int,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ): List<ContentBlock> {
        return when {
            element.hasClass("meta") -> emptyList()
            element.hasClass("quote") -> listOfNotNull(parseQuote(element, ctx, depth, inExcludedAncestor))
            element.hasClass("onebox") -> parseOnebox(element, ctx, inExcludedAncestor)?.let(::listOf)
                ?: parseNodes(element.childNodes(), ctx, depth + 1, inExcludedAncestor, inValidAnchor)
            else -> parseNodes(element.childNodes(), ctx, depth + 1, inExcludedAncestor, inValidAnchor)
        }
    }

    private fun parseQuote(
        element: Element,
        ctx: ParsedBaseUrl,
        depth: Int,
        inExcludedAncestor: Boolean,
    ): ContentBlock.Quote? {
        if (depth >= MAX_DEPTH) return null
        val author = element.attr("data-username").trim()
            .ifEmpty { null }
            ?: extractAuthorFromTitle(element)
        val floor = parseFloor(element.attr("data-post"))
            ?: extractFloorFromTitle(element)

        // 仅在 <aside class="quote"> 等外部包装容器上解包直接子 <blockquote>/.quote-body；
        // 普通嵌套 <blockquote> 必须保留全部子节点，否则会吞掉外层正文。
        val innerBlockquote = if (element.normalName() != "blockquote") {
            element.children().firstOrNull {
                it.normalName() == "blockquote" || it.hasClass("quote-body")
            }
        } else {
            null
        }

        val contentNodes: List<Node> = if (innerBlockquote != null) {
            innerBlockquote.childNodes()
        } else {
            element.childNodes().filterNot { node ->
                node is Element && (node.hasClass("title") || node.hasClass("meta") || node.hasClass("quote-controls"))
            }
        }

        val blocks = parseNodes(contentNodes, ctx, depth + 1, inExcludedAncestor, inValidAnchor = false)
        if (blocks.isEmpty()) return null
        return ContentBlock.Quote(
            author = author,
            floor = floor,
            blocks = blocks,
        )
    }

    private fun extractAuthorFromTitle(element: Element): String? {
        val title = element.children().firstOrNull { it.hasClass("title") } ?: return null
        val anchorText = title.selectFirst("a")?.text()?.trim()
        val candidate = anchorText?.takeIf { it.isNotEmpty() }
            ?: title.text().trim().substringBefore(':').trim()
        val name = candidate.removePrefix("@").trim()
        return name.ifEmpty { null }
    }

    private fun extractFloorFromTitle(element: Element): Int? {
        val title = element.children().firstOrNull { it.hasClass("title") } ?: return null
        // 形如 <a href="/t/xxx/12#/post_2"> 的楼层锚点
        title.select("a[href]").forEach { anchor ->
            val href = anchor.attr("href")
            POST_FLOOR_REGEX.find(href)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun parseFloor(raw: String): Int? {
        if (raw.isBlank()) return null
        return DIGITS_REGEX.find(raw)?.value?.toIntOrNull()
    }

    private fun parseOnebox(
        element: Element,
        ctx: ParsedBaseUrl,
        inExcludedAncestor: Boolean,
    ): ContentBlock.LinkCard? {
        val sourceAnchor = element.selectFirst("header.source a[href]")
            ?: element.selectFirst("h3 a[href]")
            ?: element.selectFirst("a[href]")
        val rawUrl = sourceAnchor?.attr("href")?.trim().orEmpty()
            .ifEmpty { element.attr("data-onebox-src").trim() }
        val url = resolveUrlInternal(rawUrl, ctx, LINK_ALLOWED_SCHEMES) ?: return null

        val title = (
            element.selectFirst("h3 a")?.text()
                ?: element.selectFirst("header.source a")?.text()
                ?: sourceAnchor?.text()
                ?: element.selectFirst("h3")?.text()
            )?.trim().orEmpty()

        val description = element.select("article.onebox-body p")
            .map { it.text().trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
            .ifEmpty { element.selectFirst(".description")?.text()?.trim().orEmpty() }

        val thumbnail = (
            element.selectFirst("article.onebox-body img, img.thumbnail, .aspect-image img")
                ?: element.select("img").firstOrNull { img ->
                    val excluded = inExcludedAncestor || hasExcludedAncestorFallback(img, stopAt = element)
                    !excluded && !hasDecorativeNonEmojiClass(img) && !img.hasClass("emoji") &&
                        !isEmojiImage(img, excluded, inValidAnchor = false)
                }
            )?.let { img ->
                val src = img.attr("src").trim().ifEmpty { img.attr("data-src").trim() }
                resolveUrlInternal(src, ctx, RESOURCE_ALLOWED_SCHEMES)
            }

        return ContentBlock.LinkCard(
            title = title.ifEmpty { url },
            url = url,
            description = description,
            thumbnailUrl = thumbnail,
        )
    }

    private fun parseCodeBlock(pre: Element, depth: Int): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val codeElement = pre.children().firstOrNull { it.normalName() == "code" } ?: pre
        val raw = extractPreformattedText(codeElement, depth + 1)
        val code = raw.trimStart('\n', '\r').trimEnd('\n', '\r')
        if (code.isBlank()) return emptyList()
        val language = extractLanguage(codeElement) ?: extractLanguage(pre)
        return listOf(ContentBlock.CodeBlock(code = code, language = language))
    }

    private fun extractPreformattedText(element: Element, depth: Int): String {
        if (depth >= MAX_DEPTH) return ""
        val builder = StringBuilder()
        for (node in element.childNodes()) {
            when (node) {
                is TextNode -> builder.append(node.wholeText)
                is Element -> {
                    val tag = node.normalName()
                    when {
                        tag in SKIP_TAGS -> Unit
                        tag == "br" -> builder.append('\n')
                        else -> builder.append(extractPreformattedText(node, depth + 1))
                    }
                }
                else -> Unit
            }
        }
        return builder.toString()
    }

    private fun extractLanguage(element: Element): String? {
        for (className in element.classNames()) {
            val match = LANGUAGE_CLASS_REGEX.matchEntire(className.trim()) ?: continue
            val language = match.groupValues[1]
            if (language.isNotEmpty() && !language.equals("auto", ignoreCase = true)) {
                return language
            }
        }
        return null
    }

    private fun parseList(
        element: Element,
        ctx: ParsedBaseUrl,
        depth: Int,
        inExcludedAncestor: Boolean,
    ): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val ordered = element.normalName() == "ol"
        val start = if (ordered) element.attr("start").trim().toIntOrNull() ?: 1 else 1
        val items = element.children()
            .filter { it.normalName() == "li" }
            .map { li ->
                parseNodes(
                    li.childNodes(),
                    ctx,
                    depth + 1,
                    inExcludedAncestor || isExcludedContainerClass(li),
                    inValidAnchor = false,
                )
            }
        if (items.isEmpty()) return emptyList()
        return if (ordered) {
            listOf(ContentBlock.OrderedList(start = start, items = items))
        } else {
            listOf(ContentBlock.BulletList(items = items))
        }
    }

    private fun parseDetails(
        details: Element,
        ctx: ParsedBaseUrl,
        depth: Int,
        inExcludedAncestor: Boolean,
    ): List<ContentBlock> {
        if (depth >= MAX_DEPTH) return emptyList()
        val summaryElement = details.children().firstOrNull { it.normalName() == "summary" }
        val summary = summaryElement?.text()?.trim()?.ifEmpty { null } ?: "详情"
        val contentNodes = details.childNodes().filterNot { it === summaryElement }
        val blocks = parseNodes(contentNodes, ctx, depth + 1, inExcludedAncestor, inValidAnchor = false)
        return listOf(
            ContentBlock.Collapsible(
                summary = summary,
                blocks = blocks,
                initiallyExpanded = details.hasAttr("open"),
            ),
        )
    }

    private fun parseTable(
        table: Element,
        ctx: ParsedBaseUrl,
        inExcludedAncestor: Boolean,
    ): List<ContentBlock> {
        val headers = ArrayList<String>()
        val rowElements = ArrayList<Element>()
        val extractedImages = ArrayList<ContentBlock.Image>()

        fun extractCellImages(cell: Element) {
            if (extractedImages.size >= MAX_EXTRACTED_TABLE_IMAGES) return
            if (inExcludedAncestor || isExcludedContainerClass(cell)) return
            for (img in cell.select("img")) {
                if (extractedImages.size >= MAX_EXTRACTED_TABLE_IMAGES) break
                val excluded = hasExcludedAncestorFallback(img, stopAt = cell)
                if (excluded) continue
                val inAnchor = hasValidAnchorAncestor(img, ctx, stopAt = cell)
                if (!isEmojiImage(img, inExcludedAncestor = false, inValidAnchor = inAnchor)) {
                    imageOf(img, ctx, inExcludedAncestor = false)?.let { extractedImages += it }
                }
            }
        }

        for (child in table.children()) {
            when (child.normalName()) {
                "thead" -> {
                    val headerRow = child.selectFirst("tr")
                    if (headerRow != null && headers.isEmpty()) {
                        headerRow.children()
                            .filter { it.normalName() == "th" || it.normalName() == "td" }
                            .take(MAX_PARSED_TABLE_COLS)
                            .forEach { cell ->
                                headers += cellText(cell)
                                extractCellImages(cell)
                            }
                    }
                }
                "tbody", "tfoot" -> {
                    child.children()
                        .filter { it.normalName() == "tr" }
                        .take((MAX_PARSED_TABLE_ROWS - rowElements.size).coerceAtLeast(0))
                        .forEach { rowElements.add(it) }
                }
                "tr" -> if (rowElements.size < MAX_PARSED_TABLE_ROWS) rowElements.add(child)
            }
        }

        if (headers.isEmpty() && rowElements.isNotEmpty()) {
            val firstRow = rowElements.first()
            val firstCells = firstRow.children()
                .filter { it.normalName() == "th" || it.normalName() == "td" }
                .take(MAX_PARSED_TABLE_COLS)
            if (firstCells.isNotEmpty() && firstCells.all { it.normalName() == "th" }) {
                firstCells.forEach { cell ->
                    headers += cellText(cell)
                    extractCellImages(cell)
                }
                rowElements.removeAt(0)
            }
        }

        val rows = rowElements.take(MAX_PARSED_TABLE_ROWS).map { row ->
            row.children()
                .filter { it.normalName() == "td" || it.normalName() == "th" }
                .take(MAX_PARSED_TABLE_COLS)
                .map { cell ->
                    extractCellImages(cell)
                    cellText(cell)
                }
        }.filter { it.isNotEmpty() }

        val out = ArrayList<ContentBlock>(1 + extractedImages.size)
        if (headers.isNotEmpty() || rows.isNotEmpty()) {
            out += ContentBlock.Table(headers = headers, rows = rows)
        }
        out += extractedImages
        return out
    }

    private fun cellText(cell: Element): String {
        return cell.text().replace(WHITESPACE_REGEX, " ").trim()
    }

    // ---------------------------------------------------------------------
    // 行内解析（单遍混合）
    // ---------------------------------------------------------------------

    private fun handleImgNode(
        node: Element,
        ctx: ParsedBaseUrl,
        pending: SpanAccumulator,
        blocks: MutableList<ContentBlock>,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ) {
        if (inExcludedAncestor) return
        if (isEmojiImage(node, inExcludedAncestor = false, inValidAnchor = inValidAnchor)) {
            emojiOf(node, ctx)?.let { pending.append(it) }
        } else {
            imageOf(node, ctx, inExcludedAncestor = false)?.let { image ->
                flushPendingSpans(pending, blocks)
                blocks += image
            }
        }
    }

    /**
     * 单遍处理行内元素与非 emoji 图片：文本/行内内容进入 [pending]，
     * 遇到非 emoji 图片时刷出当前段落并追加 [ContentBlock.Image]，无需提前扫描 `containsImage`。
     */
    private fun collectMixedInline(
        nodes: List<Node>,
        ctx: ParsedBaseUrl,
        style: TextStyle,
        pending: SpanAccumulator,
        blocks: MutableList<ContentBlock>,
        linkUrl: String?,
        depth: Int,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ) {
        if (depth >= MAX_DEPTH) return
        for (node in nodes) {
            when (node) {
                is TextNode -> appendRawText(node.wholeText, pending, style, linkUrl)
                is Element -> {
                    if (shouldSkipElement(node)) continue
                    val nextExcluded = inExcludedAncestor || isExcludedContainerClass(node)
                    when (val tag = node.normalName()) {
                        in SKIP_TAGS -> Unit
                        "br" -> pending.append(
                            InlineSpan.Text("\n", style.bold, style.italic, style.strikethrough),
                        )
                        "img" -> {
                            handleImgNode(node, ctx, pending, blocks, nextExcluded, inValidAnchor)
                        }
                        "a" -> {
                            val mention = parseMentionAnchor(node, ctx)
                            if (mention != null) {
                                pending.append(mention)
                                collectImagesOnly(
                                    node.childNodes(),
                                    ctx,
                                    pending,
                                    blocks,
                                    depth + 1,
                                    nextExcluded,
                                    inValidAnchor = true,
                                )
                            } else {
                                val href = node.attr("href").trim()
                                val resolved = if (href.isNotEmpty()) {
                                    resolveUrlInternal(href, ctx, LINK_ALLOWED_SCHEMES)
                                } else {
                                    null
                                }
                                val childLinkUrl = resolved ?: linkUrl
                                val childInValidAnchor = inValidAnchor || (resolved != null)
                                val mark = pending.mark()
                                val prevBufLen = pending.currentBufLen()
                                val blocksBefore = blocks.size
                                collectMixedInline(
                                    nodes = node.childNodes(),
                                    ctx = ctx,
                                    style = style,
                                    pending = pending,
                                    blocks = blocks,
                                    linkUrl = childLinkUrl,
                                    depth = depth + 1,
                                    inExcludedAncestor = nextExcluded,
                                    inValidAnchor = childInValidAnchor,
                                )
                                // 无子内容（如 <a href="https://..."></a>）时回退展示 URL 文本。
                                if (resolved != null &&
                                    blocks.size == blocksBefore &&
                                    !pending.hasGrownSince(mark, prevBufLen)
                                ) {
                                    pending.append(InlineSpan.Link(resolved, resolved))
                                }
                            }
                        }
                        "strong", "b" -> collectMixedInline(
                            node.childNodes(), ctx, style.copy(bold = true),
                            pending, blocks, linkUrl, depth + 1, nextExcluded, inValidAnchor,
                        )
                        "em", "i" -> collectMixedInline(
                            node.childNodes(), ctx, style.copy(italic = true),
                            pending, blocks, linkUrl, depth + 1, nextExcluded, inValidAnchor,
                        )
                        "del", "s", "strike" -> collectMixedInline(
                            node.childNodes(), ctx, style.copy(strikethrough = true),
                            pending, blocks, linkUrl, depth + 1, nextExcluded, inValidAnchor,
                        )
                        "code" -> {
                            val code = node.wholeText().trim()
                            if (code.isNotEmpty()) pending.append(InlineSpan.Code(code))
                        }
                        in EMBEDDED_MEDIA_TAGS -> {
                            val source = node.attr("src").trim().ifEmpty { node.attr("data").trim() }
                            val resolved = if (source.isNotEmpty()) {
                                resolveUrlInternal(source, ctx, RESOURCE_ALLOWED_SCHEMES)
                            } else {
                                null
                            }
                            val text = node.text().trim()
                            if (!(source.isNotEmpty() && resolved == null) && (text.isNotEmpty() || resolved != null)) {
                                flushPendingSpans(pending, blocks)
                                blocks += ContentBlock.HtmlFallback(
                                    plainText = text.ifEmpty { resolved.orEmpty() },
                                    sourceUrl = resolved,
                                )
                            }
                        }
                        else -> collectMixedInline(
                            node.childNodes(), ctx, style, pending, blocks, linkUrl, depth + 1, nextExcluded, inValidAnchor,
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    /**
     * 供标题等单行块使用：收集行内片段同时提取非 emoji 图片至 [extractedImages]，不把标题拆散成段落。
     */
    private fun collectInlinePreservingImages(
        nodes: List<Node>,
        ctx: ParsedBaseUrl,
        style: TextStyle,
        pending: SpanAccumulator,
        extractedImages: MutableList<ContentBlock>,
        linkUrl: String?,
        depth: Int,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ) {
        if (depth >= MAX_DEPTH) return
        for (node in nodes) {
            when (node) {
                is TextNode -> appendRawText(node.wholeText, pending, style, linkUrl)
                is Element -> {
                    if (shouldSkipElement(node)) continue
                    val nextExcluded = inExcludedAncestor || isExcludedContainerClass(node)
                    when (node.normalName()) {
                        in SKIP_TAGS -> Unit
                        "br" -> pending.append(
                            InlineSpan.Text("\n", style.bold, style.italic, style.strikethrough),
                        )
                        "img" -> {
                            if (!nextExcluded) {
                                if (isEmojiImage(node, inExcludedAncestor = false, inValidAnchor = inValidAnchor)) {
                                    emojiOf(node, ctx)?.let { pending.append(it) }
                                } else {
                                    imageOf(node, ctx, inExcludedAncestor = false)?.let { extractedImages += it }
                                }
                            }
                        }
                        "a" -> {
                            val mention = parseMentionAnchor(node, ctx)
                            if (mention != null) {
                                pending.append(mention)
                            } else {
                                val href = node.attr("href").trim()
                                val resolved = if (href.isNotEmpty()) {
                                    resolveUrlInternal(href, ctx, LINK_ALLOWED_SCHEMES)
                                } else {
                                    null
                                }
                                val mark = pending.mark()
                                val prevBufLen = pending.currentBufLen()
                                val imgsBefore = extractedImages.size
                                collectInlinePreservingImages(
                                    node.childNodes(),
                                    ctx,
                                    style,
                                    pending,
                                    extractedImages,
                                    resolved ?: linkUrl,
                                    depth + 1,
                                    nextExcluded,
                                    inValidAnchor || (resolved != null),
                                )
                                if (resolved != null &&
                                    extractedImages.size == imgsBefore &&
                                    !pending.hasGrownSince(mark, prevBufLen)
                                ) {
                                    pending.append(InlineSpan.Link(resolved, resolved))
                                }
                            }
                        }
                        "strong", "b" -> collectInlinePreservingImages(
                            node.childNodes(), ctx, style.copy(bold = true),
                            pending, extractedImages, linkUrl, depth + 1, nextExcluded, inValidAnchor,
                        )
                        "em", "i" -> collectInlinePreservingImages(
                            node.childNodes(), ctx, style.copy(italic = true),
                            pending, extractedImages, linkUrl, depth + 1, nextExcluded, inValidAnchor,
                        )
                        "del", "s", "strike" -> collectInlinePreservingImages(
                            node.childNodes(), ctx, style.copy(strikethrough = true),
                            pending, extractedImages, linkUrl, depth + 1, nextExcluded, inValidAnchor,
                        )
                        "code" -> {
                            val code = node.wholeText().trim()
                            if (code.isNotEmpty()) pending.append(InlineSpan.Code(code))
                        }
                        else -> collectInlinePreservingImages(
                            node.childNodes(), ctx, style, pending, extractedImages, linkUrl,
                            depth + 1, nextExcluded, inValidAnchor,
                        )
                    }
                }
                else -> Unit
            }
        }
    }

    private fun collectImagesOnly(
        nodes: List<Node>,
        ctx: ParsedBaseUrl,
        pending: SpanAccumulator,
        blocks: MutableList<ContentBlock>,
        depth: Int,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ) {
        if (depth >= MAX_DEPTH) return
        for (node in nodes) {
            if (node !is Element) continue
            if (shouldSkipElement(node)) continue
            val nextExcluded = inExcludedAncestor || isExcludedContainerClass(node)
            when (node.normalName()) {
                "img" -> handleImgNode(node, ctx, pending, blocks, nextExcluded, inValidAnchor)
                else -> collectImagesOnly(
                    node.childNodes(), ctx, pending, blocks, depth + 1, nextExcluded, inValidAnchor,
                )
            }
        }
    }

    private fun parseMentionAnchor(anchor: Element, ctx: ParsedBaseUrl): InlineSpan.Mention? {
        val href = anchor.attr("href").trim()
        val text = anchor.text().trim()

        val mentionFromHref = if (href.isNotEmpty()) mentionUsernameFromHref(href, ctx) else null
        if (!anchor.hasClass("mention") && mentionFromHref == null) return null
        val fallbackName = text.removePrefix("@").trim()
            .takeIf { it.isNotEmpty() && !it.contains(':') }
        val username = mentionFromHref ?: fallbackName ?: return null
        return InlineSpan.Mention(
            username = username,
            displayText = text.ifEmpty { "@$username" },
        )
    }

    private fun mentionUsernameFromHref(href: String, ctx: ParsedBaseUrl): String? {
        val cleaned = trimInvisibleAndWhitespace(href)
        if (cleaned.isEmpty() || cleaned.any { it.isISOControl() || isInvisibleFormatChar(it) }) return null
        val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != null && scheme !in RESOURCE_ALLOWED_SCHEMES) {
            return null
        }
        val hrefHost = uri.host?.lowercase()
        if (!hrefHost.isNullOrBlank()) {
            val baseHost = ctx.hostLower
            if (baseHost.isNullOrBlank()) return null
            val sameSite = hrefHost == baseHost ||
                hrefHost.removePrefix("www.") == ctx.rootHostLower
            if (!sameSite) return null
        }
        val path = uri.path ?: return null
        val match = MEMBER_PATH_REGEX.matchEntire(path) ?: return null
        val username = match.groupValues[1].trim()
        if (username.isEmpty() || username == "." || username == "..") return null
        return username
    }

    private fun appendRawText(
        raw: String,
        target: SpanAccumulator,
        style: TextStyle = TextStyle(),
        linkUrl: String? = null,
    ) {
        val normalized = normalizeText(raw)
        if (normalized.isEmpty()) return
        if (linkUrl != null) {
            if (normalized.isBlank()) {
                if (!target.isEmpty) {
                    target.append(InlineSpan.Link(" ", linkUrl))
                }
                return
            }
            target.append(InlineSpan.Link(normalized, linkUrl))
            return
        }
        if (normalized.isBlank()) {
            if (!target.isEmpty) {
                target.append(InlineSpan.Text(" ", style.bold, style.italic, style.strikethrough))
            }
            return
        }
        // 不含 '@' 时跳过正则扫描，直接追加文本。
        if (!normalized.contains('@')) {
            target.append(
                InlineSpan.Text(
                    text = normalized,
                    bold = style.bold,
                    italic = style.italic,
                    strikethrough = style.strikethrough,
                ),
            )
            return
        }
        var lastIndex = 0
        for (match in MENTION_REGEX.findAll(normalized)) {
            if (match.range.first > lastIndex) {
                target.append(
                    InlineSpan.Text(
                        text = normalized.substring(lastIndex, match.range.first),
                        bold = style.bold,
                        italic = style.italic,
                        strikethrough = style.strikethrough,
                    ),
                )
            }
            val username = match.groupValues[1]
            target.append(InlineSpan.Mention(username = username, displayText = "@$username"))
            lastIndex = match.range.last + 1
        }
        if (lastIndex < normalized.length) {
            target.append(
                InlineSpan.Text(
                    text = normalized.substring(lastIndex),
                    bold = style.bold,
                    italic = style.italic,
                    strikethrough = style.strikethrough,
                ),
            )
        }
    }

    private fun normalizeText(raw: String): String = raw.replace(WHITESPACE_REGEX, " ")

    private fun trimSpans(spans: List<InlineSpan>): List<InlineSpan> {
        if (spans.isEmpty()) return emptyList()
        val list = spans.toMutableList()
        while (list.isNotEmpty()) {
            val first = list.first()
            when (first) {
                is InlineSpan.Text -> {
                    if (first.text.isBlank()) {
                        list.removeAt(0)
                        continue
                    }
                    val trimmed = first.text.trimStart()
                    if (trimmed != first.text) {
                        if (trimmed.isEmpty()) {
                            list.removeAt(0)
                        } else {
                            list[0] = first.copy(text = trimmed)
                        }
                    }
                }
                is InlineSpan.Link -> {
                    val trimmed = first.text.trimStart()
                    if (trimmed.isEmpty()) {
                        list.removeAt(0)
                        continue
                    }
                    if (trimmed != first.text) {
                        list[0] = first.copy(text = trimmed)
                    }
                }
                else -> Unit
            }
            break
        }
        while (list.isNotEmpty()) {
            val last = list.last()
            when (last) {
                is InlineSpan.Text -> {
                    if (last.text.isBlank()) {
                        list.removeAt(list.lastIndex)
                        continue
                    }
                    val trimmed = last.text.trimEnd()
                    if (trimmed != last.text) {
                        if (trimmed.isEmpty()) {
                            list.removeAt(list.lastIndex)
                        } else {
                            list[list.lastIndex] = last.copy(text = trimmed)
                        }
                    }
                }
                is InlineSpan.Link -> {
                    val trimmed = last.text.trimEnd()
                    if (trimmed.isEmpty()) {
                        list.removeAt(list.lastIndex)
                        continue
                    }
                    if (trimmed != last.text) {
                        list[list.lastIndex] = last.copy(text = trimmed)
                    }
                }
                else -> Unit
            }
            break
        }
        return list.mapNotNull { span ->
            if (span is InlineSpan.Link) {
                val trimmed = span.text.trim()
                when {
                    trimmed.isEmpty() -> null
                    trimmed != span.text -> span.copy(text = trimmed)
                    else -> span
                }
            } else {
                span
            }
        }
    }

    private fun spanHasContent(span: InlineSpan): Boolean = when (span) {
        is InlineSpan.Text -> span.text.isNotBlank()
        is InlineSpan.Link -> span.text.isNotBlank() || span.url.isNotBlank()
        is InlineSpan.Code -> span.code.isNotBlank()
        is InlineSpan.Mention -> span.username.isNotBlank()
        is InlineSpan.Emoji -> span.shortcode.isNotBlank() || span.unicode != null || span.imageUrl != null
    }

    // ---------------------------------------------------------------------
    // 图片与噪音过滤
    // ---------------------------------------------------------------------

    private fun shouldSkipElement(element: Element): Boolean {
        val tag = element.normalName()
        if (tag in SKIP_TAGS) return true
        if (element.hasClass("meta")) return true
        return false
    }

    private fun isExcludedContainerClass(element: Element): Boolean =
        element.hasClass("avatar") || element.hasClass("site-icon") || element.hasClass("meta")

    private fun hasDecorativeNonEmojiClass(image: Element): Boolean =
        image.hasClass("avatar") ||
            image.hasClass("avatar-image") ||
            image.hasClass("user-avatar") ||
            image.hasClass("site-icon") ||
            image.hasClass("favicon")

    private fun hasExcludedAncestorFallback(element: Element, stopAt: Element): Boolean {
        var parent = element.parent()
        while (parent != null && parent !== stopAt) {
            if (isExcludedContainerClass(parent)) return true
            parent = parent.parent()
        }
        return false
    }

    private fun hasValidAnchorAncestor(element: Element, ctx: ParsedBaseUrl, stopAt: Element): Boolean {
        var parent = element.parent()
        while (parent != null && parent !== stopAt) {
            if (parent.normalName() == "a") {
                val href = parent.attr("href").trim()
                if (href.isNotEmpty() && resolveUrlInternal(href, ctx, LINK_ALLOWED_SCHEMES) != null) {
                    return true
                }
            }
            parent = parent.parent()
        }
        return false
    }

    private fun isEmojiImage(
        image: Element,
        inExcludedAncestor: Boolean,
        inValidAnchor: Boolean,
    ): Boolean {
        if (inExcludedAncestor) return false
        if (hasDecorativeNonEmojiClass(image)) return false
        if (image.hasClass("emoji")) return true
        val width = image.attr("width").trim().toIntOrNull() ?: return false
        val height = image.attr("height").trim().toIntOrNull() ?: return false
        if (width <= 0 || height <= 0) return false
        if (width > MAX_INLINE_IMAGE_DIMENSION || height > MAX_INLINE_IMAGE_DIMENSION) return false
        return !inValidAnchor
    }

    private fun imageOf(
        element: Element,
        ctx: ParsedBaseUrl,
        inExcludedAncestor: Boolean,
    ): ContentBlock.Image? {
        if (inExcludedAncestor) return null
        if (element.hasClass("emoji") || hasDecorativeNonEmojiClass(element)) return null
        val src = element.attr("src").trim()
            .ifEmpty { element.attr("data-src").trim() }
            .ifEmpty { element.attr("data-canonical-src").trim() }
        if (src.isEmpty()) return null
        val url = resolveUrlInternal(src, ctx, RESOURCE_ALLOWED_SCHEMES) ?: return null
        return ContentBlock.Image(
            url = url,
            alt = element.attr("alt").trim(),
            width = element.attr("width").trim().toIntOrNull(),
            height = element.attr("height").trim().toIntOrNull(),
        )
    }

    private fun emojiOf(element: Element, ctx: ParsedBaseUrl): InlineSpan.Emoji? {
        val alt = element.attr("alt").trim()
        val title = element.attr("title").trim()
        val shortcode = alt.trim(':').ifEmpty { title.trim(':') }
        val src = element.attr("src").trim().ifEmpty { element.attr("data-src").trim() }
        val imageUrl = resolveUrlInternal(src, ctx, RESOURCE_ALLOWED_SCHEMES)
        val rawUnicode = alt.takeIf {
            it.isNotEmpty() && !it.startsWith(":") && it != "emoji" &&
                (isUnicodeEmoji(it) || imageUrl == null)
        }
        if (shortcode.isEmpty() && rawUnicode == null && imageUrl == null) return null
        return InlineSpan.Emoji(
            shortcode = shortcode,
            imageUrl = imageUrl,
            unicode = rawUnicode,
        )
    }

    private fun isUnicodeEmoji(text: String): Boolean {
        if (text.isEmpty()) return false
        var hasEmoji = false
        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            index += Character.charCount(codePoint)
            when {
                Character.isWhitespace(codePoint) -> Unit
                codePoint == 0xFE0E || codePoint == 0xFE0F ||
                    codePoint == 0x200D || codePoint == 0x20E3 -> Unit
                isEmojiCodePoint(codePoint) -> hasEmoji = true
                else -> return false
            }
        }
        return hasEmoji
    }

    private fun isEmojiCodePoint(codePoint: Int): Boolean {
        return codePoint in 0x1F000..0x1FAFF ||
            codePoint in 0x2600..0x27BF ||
            codePoint in 0x2B00..0x2BFF ||
            codePoint in 0x2300..0x23FF ||
            codePoint == 0x3030 || codePoint == 0x303D ||
            codePoint == 0x3297 || codePoint == 0x3299 ||
            codePoint == 0x203C || codePoint == 0x2049 ||
            codePoint == 0x2122 || codePoint == 0x2139 ||
            codePoint == 0x24C2 || codePoint == 0x25AA ||
            codePoint == 0x25AB || codePoint == 0x25B6 ||
            codePoint == 0x25C0 || codePoint == 0x25FB ||
            codePoint == 0x25FC || codePoint == 0x25FD ||
            codePoint == 0x25FE
    }

    // ---------------------------------------------------------------------
    // URL 处理
    // ---------------------------------------------------------------------

    internal fun resolveUrl(
        raw: String,
        baseUrl: String,
        allowedSchemes: Set<String> = LINK_ALLOWED_SCHEMES,
    ): String? = resolveUrlInternal(raw, ParsedBaseUrl(baseUrl), allowedSchemes)

    private fun resolveUrlInternal(
        raw: String,
        ctx: ParsedBaseUrl,
        allowedSchemes: Set<String>,
    ): String? {
        val value = trimInvisibleAndWhitespace(raw)
        if (value.isEmpty()) return null
        // 拒绝含控制字符或零宽格式字符的地址，封堵通过不可见字符绕过 scheme 校验。
        if (value.any { it.isISOControl() || isInvisibleFormatChar(it) }) return null

        // 若在路径/查询/锚点之前出现冒号，剥离所有空白后检测是否构成 scheme，防止 "javascript :" 等绕过。
        val colonIdx = value.indexOf(':')
        if (colonIdx >= 0) {
            val beforeColon = value.substring(0, colonIdx)
            val hasPathDelimiter = beforeColon.any { it == '/' || it == '?' || it == '#' }
            if (!hasPathDelimiter) {
                val compacted = buildString(beforeColon.length) {
                    for (ch in beforeColon) {
                        if (!isWhitespaceOrSpace(ch)) append(ch)
                    }
                }
                if (compacted.isNotEmpty() && SCHEME_REGEX.matches("$compacted:")) {
                    if (compacted.length != beforeColon.length) {
                        // scheme 中夹杂空白一律拒绝
                        return null
                    }
                    val schemeLower = compacted.lowercase()
                    return if (schemeLower in allowedSchemes) value else null
                }
            }
        }

        // 协议相对 URL：//host/path
        if (value.startsWith("//")) {
            val url = "${ctx.protocolRelativeScheme}:$value"
            return url.takeIf { isSchemeAllowed(it, allowedSchemes) }
        }

        val base = ctx.trimmed
        if (base.isEmpty()) {
            // 无 baseUrl 时只允许相对路径或已通过白名单校验的 URL。
            return value.takeIf { isSchemeAllowed(it, allowedSchemes) }
        }

        val resolved = try {
            ctx.uri?.resolve(value)?.toString() ?: fallbackResolve(base, value)
        } catch (_: Exception) {
            fallbackResolve(base, value)
        }
        return resolved.takeIf { isSchemeAllowed(it, allowedSchemes) }
    }

    private fun fallbackResolve(base: String, value: String): String {
        return if (value.startsWith("/")) {
            val schemeEnd = base.indexOf("://")
            if (schemeEnd >= 0) {
                val pathStart = base.indexOf('/', schemeEnd + 3)
                if (pathStart > 0) {
                    base.substring(0, pathStart) + value
                } else {
                    base.trimEnd('/') + value
                }
            } else {
                base.trimEnd('/') + value
            }
        } else {
            base.trimEnd('/') + "/" + value
        }
    }

    private fun isSchemeAllowed(url: String, allowedSchemes: Set<String>): Boolean {
        val scheme = SCHEME_REGEX.find(url)?.value?.removeSuffix(":")?.lowercase() ?: return true
        return scheme in allowedSchemes
    }

    private fun isWhitespaceOrSpace(ch: Char): Boolean =
        ch.isWhitespace() || Character.isSpaceChar(ch)

    private fun isInvisibleFormatChar(ch: Char): Boolean =
        Character.getType(ch) == Character.FORMAT.toInt() || ch == '\uFEFF' || ch == '\u200B'

    private fun trimInvisibleAndWhitespace(raw: String): String {
        var start = 0
        var end = raw.length
        while (start < end && (isWhitespaceOrSpace(raw[start]) || isInvisibleFormatChar(raw[start]))) {
            start++
        }
        while (end > start && (isWhitespaceOrSpace(raw[end - 1]) || isInvisibleFormatChar(raw[end - 1]))) {
            end--
        }
        return if (start == 0 && end == raw.length) raw else raw.substring(start, end)
    }
}
