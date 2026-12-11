package me.ghui.v2er.module.topic;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import androidx.annotation.Nullable;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;

import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.jsoup.select.Elements;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import io.reactivex.Observable;
import okhttp3.HttpUrl;
import me.ghui.v2er.util.Assets;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.BuildConfig;
import me.ghui.v2er.R;
import me.ghui.v2er.general.App;
import me.ghui.v2er.general.GlideApp;
import me.ghui.v2er.module.gallery.GalleryActivity;
import me.ghui.v2er.module.imgviewer.ImagesInfo;
import me.ghui.v2er.network.BaseConsumer;
import me.ghui.v2er.network.ImageNetworkGuard;
import me.ghui.v2er.util.DarkModelUtils;
import me.ghui.v2er.util.FontSizeUtil;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.RxUtils;
import me.ghui.v2er.util.UriUtils;
import me.ghui.v2er.util.Utils;
import me.ghui.v2er.util.Voast;
import okio.Okio;

public class HtmlView extends WebView {
    private static final String BASE_URL = "https://www.v2ex.com";
    private static final String[] ALLOWED_IFRAME_HOSTS = {
            "youtube.com", "youtube-nocookie.com", "youtu.be", "vimeo.com",
            "bilibili.com", "v.qq.com", "youku.com", "acfun.cn", "douyin.com",
            "tiktok.com", "spotify.com", "music.163.com", "soundcloud.com"
    };
    private static final Safelist CONTENT_SAFELIST = buildContentSafelist();

    private List<String> mImgs = new ArrayList<>();
    private OnHtmlRenderListener onHtmlRenderListener;

    public HtmlView(Context context) {
        super(context);
        init();
    }

    public HtmlView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public void setOnHtmlRenderListener(OnHtmlRenderListener onHtmlRenderListener) {
        this.onHtmlRenderListener = onHtmlRenderListener;
    }

    private void init() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        WebSettings settings = getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setBlockNetworkImage(false); // 解决图片不显示
        settings.setDatabaseEnabled(true);
        settings.setLayoutAlgorithm(WebSettings.LayoutAlgorithm.SINGLE_COLUMN);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        // 离线图片机制依赖 file 访问：占位图指向 file:///android_asset/...，
        // 下载完成后经 reloadImg 回填 file:///data/... 本地路径
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(false);
        settings.setAllowFileAccessFromFileURLs(false);
        settings.setAllowUniversalAccessFromFileURLs(false);
        settings.setTextZoom(100);
        // 兼容模式保留历史 HTTP 图片，但拦截脚本/iframe 等主动混合内容
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        setWebViewClient(new V2exWebViewClient());
        setVerticalScrollBarEnabled(false);
        addJavascriptInterface(new ImgClickJSInterface(), "imagelistener");
        setBackgroundColor(DarkModelUtils.isDarkMode() ?
                getContext().getResources().getColor(R.color.night_default_page_bg) :
                getContext().getResources().getColor(R.color.default_page_bg));
    }

    public void loadContentView(String contentStr) {
        // add css style to contentView
        String formattedHtml = replaceImageSrc(contentStr);
        String container = Assets.getString("html/v2er.html", getContext());
        container = injectParams(container);
        formattedHtml = container.replace("{injecttedContent}", formattedHtml);
        loadDataWithBaseURL("https://www.v2ex.com", formattedHtml, "text/html", "UTF-8", null);
    }

    private String injectParams(String html) {
        boolean isDark = DarkModelUtils.isDarkMode();
        float fontSize = FontSizeUtil.getHtmlFontSize();
        return html.replace("{INJECT_DARK}", String.valueOf(isDark))
                .replace("{INJECT_FONT_SIZE}", fontSize + "px");
    }

    /**
     * JS 调用参数必须经 JSON 转义：url/localPath 来自帖子内容（不可信），
     * 直接字符串拼接会逃逸出 reloadImg 调用执行任意 JS
     */
    private static String jsArg(String raw) {
        return JSONObject.quote(raw == null ? "" : raw);
    }

    /**
     * 处理IMG标签
     * 将src属性值保存到original_src中，将默认的loading图路径赋值给src
     *
     * @param html
     * @return
     */
    private String replaceImageSrc(String html) {
        mImgs.clear();
        String sanitized = Jsoup.clean(html, BASE_URL, CONTENT_SAFELIST);
        Document doc = Jsoup.parseBodyFragment(sanitized, BASE_URL);
        doc.outputSettings().prettyPrint(false);
        filterIframes(doc);
        sanitizeMediaUrls(doc);
        Elements es = doc.getElementsByTag("img");
        for (Element e : es) {
            String imgUrl = UriUtils.checkSchema(e.absUrl("src"));
            if (Check.isEmpty(imgUrl) || !ImageNetworkGuard.isSafeUrl(imgUrl)) {
                e.attr("src", "file:///android_asset/html/image_holder_failed.png");
                e.removeAttr("original_src");
                continue;
            }
            mImgs.add(imgUrl);
            e.attr("original_src", imgUrl);
            e.attr("src", "file:///android_asset/html/image_holder_loading.gif");
        }
        return doc.body().html();
    }

    private static void sanitizeMediaUrls(Document doc) {
        for (Element video : doc.getElementsByTag("video")) {
            sanitizeMediaAttr(video, "src");
            sanitizeMediaAttr(video, "poster");
            for (Element source : video.getElementsByTag("source")) {
                sanitizeMediaAttr(source, "src");
            }
        }
    }

    private static void sanitizeMediaAttr(Element element, String attr) {
        String value = element.attr(attr);
        if (Check.isEmpty(value)) return;
        String absolute = element.absUrl(attr);
        if (Check.isEmpty(absolute) || !ImageNetworkGuard.isSafeUrl(absolute)) {
            element.removeAttr(attr);
        } else {
            element.attr(attr, absolute);
        }
    }

    private static Safelist buildContentSafelist() {
        return Safelist.relaxed()
                .addTags("video", "source", "figure", "figcaption", "del", "ins",
                        "mark", "table", "thead", "tbody", "tfoot", "tr", "th", "td",
                        "hr", "iframe")
                .addAttributes(":all", "class")
                .addAttributes("span", "data-cfemail")
                .addAttributes("a", "href", "title", "data-cfemail")
                .addAttributes("img", "src", "alt", "title", "width", "height")
                .addAttributes("video", "src", "controls", "poster", "width", "height")
                .addAttributes("source", "src", "type")
                .addAttributes("td", "colspan", "rowspan")
                .addAttributes("th", "colspan", "rowspan")
                .addAttributes("iframe", "src", "width", "height", "allowfullscreen",
                        "frameborder")
                .addProtocols("a", "href", "http", "https", "mailto")
                .addProtocols("img", "src", "http", "https")
                .addProtocols("video", "src", "http", "https")
                .addProtocols("video", "poster", "http", "https")
                .addProtocols("source", "src", "http", "https")
                .addProtocols("iframe", "src", "https")
                .preserveRelativeLinks(true);
    }

    private static void filterIframes(Document doc) {
        for (Element iframe : doc.getElementsByTag("iframe")) {
            String src = iframe.attr("src");
            if (src.indexOf('\\') >= 0) {
                iframe.remove();
                continue;
            }
            HttpUrl url = HttpUrl.parse(src);
            if (url == null || !"https".equals(url.scheme())
                    || !isAllowedIframeHost(url.host())
                    || !ImageNetworkGuard.isSafeUrl(url)) {
                iframe.remove();
                continue;
            }
            iframe.attr("src", url.toString());
            iframe.attr("sandbox", "allow-scripts allow-same-origin allow-presentation");
        }
    }

    private static boolean isAllowedIframeHost(String host) {
        if (Check.isEmpty(host)) return false;
        for (String allowed : ALLOWED_IFRAME_HOSTS) {
            if (host.equals(allowed) || host.endsWith("." + allowed)) {
                return true;
            }
        }
        return false;
    }

    public interface OnHtmlRenderListener {
        void onRenderCompleted();
    }

    private class V2exWebViewClient extends WebViewClient {

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, String url) {
            return super.shouldInterceptRequest(view, url);
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            return super.shouldInterceptRequest(view, request);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return super.shouldOverrideUrlLoading(view, url);
        }

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            Utils.openWap(request.getUrl().toString(), getContext());
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            // download the imgs in mImgs list
            downloadImgs();
            if (onHtmlRenderListener != null) {
                HtmlView.this.postDelayed(() -> {
                    ViewGroup parent = (ViewGroup) getParent();
                    parent.setMinimumHeight(0);
                }, 100);
                onHtmlRenderListener.onRenderCompleted();
            }
            addIMGClickListener();
        }

        private void downloadImgs() {
            for (String url : mImgs) {
                L.d("start download image: " + url);
                GlideApp.with(App.get())
                        .downloadOnly()
                        .load(url)
                        .listener(new RequestListener<File>() {
                            @Override
                            public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<File> target, boolean isFirstResource) {
                                // TODO: 2018/12/23 click load again
                                String localPath = "file:///android_asset/html/image_holder_failed.png";
                                HtmlView.this.evaluateJavascript("reloadImg(" + jsArg(url) + "," + jsArg(localPath) + ");", null);
                                Voast.debug("load image failed");
                                return false;
                            }

                            @SuppressLint("CheckResult")
                            @Override
                            public boolean onResourceReady(File file, Object model, Target<File> target, DataSource dataSource, boolean isFirstResource) {
                                L.d("image download finished: " + url);
                                Observable.just(file)
                                        .compose(RxUtils.io_main())
                                        .map(rawFile -> {
                                            String directory = rawFile.getParentFile().getPath();
                                            String name = rawFile.getName().split("\\.")[0] + "." + Utils.getTypeFromImgUrl(url);
                                            // check file is exist
                                            File imgFile = new File(directory, name);
                                            if (!imgFile.exists()) {
                                                try {
                                                    Okio.buffer(Okio.source(rawFile))
                                                            .readAll(Okio.sink(imgFile));
                                                } catch (Exception e) {
                                                    e.printStackTrace();
                                                }
                                            }
                                            return "file://" + directory + File.separator + name;
                                        })
                                        .subscribe(new BaseConsumer<String>() {
                                            @Override
                                            public void onConsume(String localPath) {
                                                L.d("reload image: " + localPath);
                                                HtmlView.this.evaluateJavascript("reloadImg(" + jsArg(url) + "," + jsArg(localPath) + ");", null);
                                            }
                                        });
                                return false;
                            }
                        }).submit();
            }
        }

        private void addIMGClickListener() {
            HtmlView.this.post(() -> HtmlView.this.evaluateJavascript("addClickToImg()", null));
        }

    }

    private class ImgClickJSInterface {
        @JavascriptInterface
        public void openImage(int index, String[] imgs) {
            if (imgs == null || imgs.length == 0 || imgs.length > 100
                    || index < 0 || index >= imgs.length) {
                return;
            }
            for (String img : imgs) {
                if (img == null || img.length() > 2048
                        || !ImageNetworkGuard.isSafeUrl(img)) {
                    return;
                }
            }
            ImagesInfo imagesInfo = new ImagesInfo(index, imgs);
            GalleryActivity.open(imagesInfo, getContext());
        }

    }

}
