package me.ghui.v2er.v3.core.ui.html

import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.safety.Safelist
import java.net.URI

data class SanitizedTopicHtml(
    val bodyHtml: String,
    val imageUrls: List<String>,
)

data class TopicHtmlCssTheme(
    val backgroundHex: String,
    val textHex: String,
    val secondaryTextHex: String,
    val linkHex: String,
    val codeBackgroundHex: String,
    val quoteBackgroundHex: String,
    val quoteBorderHex: String,
    val dividerHex: String,
    val baseFontSizePx: Float,
)

object HtmlSanitizer {

    const val DEFAULT_BASE_URL = "https://www.v2ex.com"

    private val ALLOWED_IFRAME_HOSTS = setOf(
        "youtube.com",
        "www.youtube.com",
        "youtube-nocookie.com",
        "www.youtube-nocookie.com",
        "youtu.be",
        "player.bilibili.com",
        "www.bilibili.com",
        "bilibili.com",
        "player.vimeo.com",
        "vimeo.com",
        "open.spotify.com",
    )

    private val TOPIC_SAFELIST: Safelist = Safelist.relaxed()
        .addTags("hr", "del", "s", "ins", "mark", "details", "summary", "iframe", "video", "audio", "source")
        .addAttributes("a", "target", "rel")
        .addAttributes("img", "data-src", "alt", "title", "width", "height")
        .addAttributes("code", "class")
        .addAttributes("pre", "class")
        .addAttributes("iframe", "src", "width", "height", "allow", "allowfullscreen", "frameborder", "title")
        .addAttributes("video", "src", "controls", "poster", "width", "height")
        .addAttributes("audio", "src", "controls")
        .addAttributes("source", "src", "type")
        .addProtocols("iframe", "src", "https", "http")
        .addProtocols("video", "src", "https", "http")
        .addProtocols("audio", "src", "https", "http")
        .addProtocols("source", "src", "https", "http")
        .addProtocols("img", "src", "https", "http")

    fun normalizeUrl(rawUrl: String, baseUrl: String = DEFAULT_BASE_URL): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "${baseUrl.trimEnd('/')}$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) ||
                trimmed.startsWith("mailto:", ignoreCase = true) -> trimmed
            else -> "${baseUrl.trimEnd('/')}/$trimmed"
        }
    }

    fun isAllowedIframeUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val normalized = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase() ?: return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase() ?: return false
        return host in ALLOWED_IFRAME_HOSTS
    }

    fun sanitizeTopicHtml(
        rawHtml: String,
        baseUrl: String = DEFAULT_BASE_URL,
    ): SanitizedTopicHtml {
        if (rawHtml.isBlank()) {
            return SanitizedTopicHtml(bodyHtml = "", imageUrls = emptyList())
        }

        val cleaned = Jsoup.clean(
            rawHtml,
            baseUrl,
            TOPIC_SAFELIST,
            Document.OutputSettings().prettyPrint(false),
        )
        val doc = Jsoup.parseBodyFragment(cleaned, baseUrl)
        doc.outputSettings().prettyPrint(false)

        // Filter iframes strictly against allowlist
        for (iframe in doc.select("iframe")) {
            val rawSrc = iframe.attr("src").trim()
            if (!isAllowedIframeUrl(rawSrc)) {
                iframe.remove()
            } else {
                val httpsSrc = normalizeUrl(rawSrc, baseUrl).replaceFirst("http://", "https://")
                iframe.attr("src", httpsSrc)
                iframe.attr("sandbox", "allow-scripts allow-same-origin allow-presentation")
                iframe.attr("allowfullscreen", "true")
                iframe.attr("loading", "lazy")
                iframe.wrap("<div class=\"v2er-embed\"></div>")
            }
        }

        // Normalize and index images for gallery click bridge
        val imageUrls = mutableListOf<String>()
        for (img in doc.select("img")) {
            val rawSrc = img.attr("src").ifBlank { img.attr("data-src") }
            val resolved = normalizeUrl(rawSrc, baseUrl)
            if (resolved.isBlank()) {
                img.remove()
                continue
            }
            val index = imageUrls.size
            imageUrls.add(resolved)
            img.attr("src", resolved)
            img.attr("data-v2er-img-index", index.toString())
            img.attr("loading", "lazy")
        }

        return SanitizedTopicHtml(
            bodyHtml = doc.body().html(),
            imageUrls = imageUrls,
        )
    }

    fun buildThemedDocument(
        sanitizedBodyHtml: String,
        theme: TopicHtmlCssTheme,
    ): String = """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
          <style>
            * { box-sizing: border-box; }
            html, body {
              margin: 0;
              padding: 0;
              background: ${theme.backgroundHex};
              color: ${theme.textHex};
              font-family: -apple-system, BlinkMacSystemFont, "Roboto", "Noto Sans CJK SC", sans-serif;
              font-size: ${theme.baseFontSizePx}px;
              line-height: 1.65;
              word-wrap: break-word;
              overflow-wrap: anywhere;
              -webkit-text-size-adjust: 100%;
            }
            #v2er-content > :first-child { margin-top: 0; }
            #v2er-content > :last-child { margin-bottom: 0; }
            p { margin: 0 0 0.85em 0; }
            a {
              color: ${theme.linkHex};
              text-decoration: none;
              word-break: break-word;
            }
            img {
              display: block;
              max-width: 100%;
              height: auto;
              border-radius: 8px;
              margin: 8px 0;
            }
            pre {
              background: ${theme.codeBackgroundHex};
              padding: 12px;
              border-radius: 8px;
              overflow-x: auto;
              font-size: 0.88em;
              line-height: 1.5;
            }
            code {
              background: ${theme.codeBackgroundHex};
              padding: 2px 5px;
              border-radius: 4px;
              font-family: ui-monospace, "Roboto Mono", monospace;
              font-size: 0.88em;
            }
            pre code {
              background: transparent;
              padding: 0;
            }
            blockquote {
              margin: 0.8em 0;
              padding: 8px 12px;
              border-left: 3px solid ${theme.quoteBorderHex};
              background: ${theme.quoteBackgroundHex};
              color: ${theme.secondaryTextHex};
              border-radius: 0 6px 6px 0;
            }
            hr {
              border: 0;
              border-top: 1px solid ${theme.dividerHex};
              margin: 16px 0;
            }
            ul, ol {
              padding-left: 1.4em;
              margin: 0.5em 0 0.85em 0;
            }
            table {
              width: 100%;
              border-collapse: collapse;
              margin: 0.85em 0;
              display: block;
              overflow-x: auto;
            }
            th, td {
              border: 1px solid ${theme.dividerHex};
              padding: 6px 10px;
              text-align: left;
            }
            .v2er-embed {
              position: relative;
              width: 100%;
              padding-bottom: 56.25%;
              height: 0;
              overflow: hidden;
              border-radius: 8px;
              margin: 10px 0;
            }
            .v2er-embed iframe {
              position: absolute;
              top: 0;
              left: 0;
              width: 100%;
              height: 100%;
              border: 0;
            }
            video, audio {
              max-width: 100%;
              border-radius: 8px;
              margin: 8px 0;
            }
          </style>
        </head>
        <body>
          <div id="v2er-content">$sanitizedBodyHtml</div>
          <script>
            (function() {
              function notifyReady() {
                if (window.V2erBridge && window.V2erBridge.onContentReady) {
                  var h = document.documentElement.scrollHeight || document.body.scrollHeight || 0;
                  window.V2erBridge.onContentReady(h);
                }
              }
              document.addEventListener('click', function(e) {
                var target = e.target;
                if (target && target.tagName === 'IMG' && target.hasAttribute('data-v2er-img-index')) {
                  var idx = parseInt(target.getAttribute('data-v2er-img-index'), 10);
                  if (!isNaN(idx) && window.V2erBridge && window.V2erBridge.onImageClick) {
                    e.preventDefault();
                    e.stopPropagation();
                    window.V2erBridge.onImageClick(idx);
                  }
                }
              }, true);
              document.addEventListener('DOMContentLoaded', notifyReady);
              window.addEventListener('load', notifyReady);
              if (window.ResizeObserver) {
                var ro = new ResizeObserver(notifyReady);
                ro.observe(document.body);
              }
              setTimeout(notifyReady, 80);
            })();
          </script>
        </body>
        </html>
    """.trimIndent()
}
