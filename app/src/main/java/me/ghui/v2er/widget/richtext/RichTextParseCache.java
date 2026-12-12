package me.ghui.v2er.widget.richtext;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

import me.ghui.v2er.module.imgviewer.ImagesInfo;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.util.StringUtils;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Caches the expensive parts of reply rendering: cfemail decoding and image
 * URL extraction. Spannable objects are intentionally not cached because they
 * hold View-bound drawables.
 */
public final class RichTextParseCache {
    private static final int MAX_ENTRIES = 100;
    private static final Map<String, ParsedRichText> CACHE =
            new LinkedHashMap<String, ParsedRichText>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, ParsedRichText> eldest) {
                    return size() > MAX_ENTRIES;
                }
            };

    private RichTextParseCache() {
    }

    public static synchronized ParsedRichText get(String source) {
        return CACHE.get(key(source));
    }

    public static ParsedRichText parse(String source) {
        String safeSource = source == null ? "" : source;
        ParsedRichText cached = get(safeSource);
        if (cached != null) {
            return cached;
        }
        String html = safeSource;
        if (safeSource.contains("data-cfemail")) {
            html = decodeCloudflareEmails(safeSource);
        }
        ImagesInfo.Images images = new ImagesInfo.Images();
        if (safeSource.contains("<img")) {
            ImagesInfo.Images parsed = APIService.fruit().fromHtml(safeSource, ImagesInfo.Images.class);
            if (parsed != null) {
                images = parsed;
            }
        }
        ParsedRichText result = new ParsedRichText(html, images);
        synchronized (RichTextParseCache.class) {
            CACHE.put(key(safeSource), result);
        }
        return result;
    }

    public static synchronized void clear() {
        CACHE.clear();
    }

    public static void prewarm(String source) {
        if (source != null && !source.isEmpty()) {
            parse(source);
        }
    }

    private static String key(String source) {
        return source == null ? "" : source;
    }

    private static String decodeCloudflareEmails(String source) {
        Document document = Jsoup.parseBodyFragment(source);
        Elements links = document.select("a");
        for (Element link : links) {
            String cfEmail = link.attr("data-cfemail");
            if (cfEmail.isEmpty()) {
                continue;
            }
            String email = StringUtils.cfDecodeEmail(cfEmail.replaceAll("\"", ""));
            link.text(email);
            link.removeAttr("data-cfemail");
            link.attr("href", "mailto:" + email);
        }
        return document.toString();
    }

    public static final class ParsedRichText {
        private final String html;
        private final ImagesInfo.Images images;

        ParsedRichText(String html, ImagesInfo.Images images) {
            this.html = html;
            this.images = images;
        }

        public String getHtml() {
            return html;
        }

        public ImagesInfo.Images getImages() {
            return images;
        }
    }
}
