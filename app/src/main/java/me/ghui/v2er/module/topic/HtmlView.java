package me.ghui.v2er.module.topic;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import androidx.annotation.Nullable;
import android.util.AttributeSet;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.webkit.WebMessageCompat;
import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewFeature;

import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.FutureTarget;
import com.bumptech.glide.request.target.Target;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.safety.Safelist;
import org.jsoup.select.Elements;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import io.reactivex.Observable;
import io.reactivex.android.schedulers.AndroidSchedulers;
import io.reactivex.disposables.CompositeDisposable;
import io.reactivex.schedulers.Schedulers;
import okhttp3.HttpUrl;
import me.ghui.v2er.util.Assets;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.BuildConfig;
import me.ghui.v2er.R;
import me.ghui.v2er.general.App;
import me.ghui.v2er.image.ImageLoaders;
import me.ghui.v2er.module.gallery.GalleryActivity;
import me.ghui.v2er.module.imgviewer.ImagesInfo;
import me.ghui.v2er.network.ImageNetworkGuard;
import me.ghui.v2er.network.UrlInterceptor;
import me.ghui.v2er.util.DarkModelUtils;
import me.ghui.v2er.util.FontSizeUtil;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.UriUtils;
import me.ghui.v2er.util.WebUtils;
import me.ghui.v2er.util.Voast;

public class HtmlView extends WebView {
    private static final String BASE_URL = "https://www.v2ex.com";
    private static final String[] ALLOWED_IFRAME_HOSTS = {
            "youtube.com", "youtube-nocookie.com", "youtu.be", "vimeo.com",
            "bilibili.com", "v.qq.com", "youku.com", "acfun.cn", "douyin.com",
            "tiktok.com", "spotify.com", "music.163.com", "soundcloud.com"
    };
    private static final Safelist CONTENT_SAFELIST = buildContentSafelist();

    private List<String> mImgs = new ArrayList<>();
    private final List<FutureTarget<File>> mImageTargets = new ArrayList<>();
    private final CompositeDisposable mDisposables = new CompositeDisposable();
    private OnHtmlRenderListener onHtmlRenderListener;
    private volatile boolean mDestroyed;
    private final Runnable mClearMinHeightRunnable = () -> {
        if (getParent() instanceof ViewGroup) {
            ((ViewGroup) getParent()).setMinimumHeight(0);
        }
    };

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

    public void destroyView() {
        if (mDestroyed) return;
        mDestroyed = true;
        mDisposables.dispose();
        mImgs.clear();
        removeCallbacks(mClearMinHeightRunnable);
        for (FutureTarget<File> target : mImageTargets) {
            ImageLoaders.clear(App.get(), target);
        }
        mImageTargets.clear();
        stopLoading();
        loadUrl("about:blank");
        removeAllViews();
        destroy();
    }

    @SuppressLint("SetJavaScriptEnabled")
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
        setupImageBridge();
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
        loadDataWithBaseURL(BASE_URL, formattedHtml, "text/html", "UTF-8", BASE_URL);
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
        if (!isAllowedVideoUrl(absolute)) {
            element.removeAttr(attr);
        } else {
            element.attr(attr, absolute);
        }
    }

    private static boolean isAllowedVideoUrl(String value) {
        HttpUrl url = HttpUrl.parse(value);
        if (url == null || !"https".equals(url.scheme())
                || !ImageNetworkGuard.isSafeUrl(url)) {
            return false;
        }
        String host = url.host().toLowerCase(Locale.ROOT);
        return UrlInterceptor.isV2exHost(host) || isAllowedIframeHost(host);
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
            String rawSrc = iframe.attr("src");
            if (rawSrc.indexOf('\\') >= 0) {
                iframe.remove();
                continue;
            }
            String src = iframe.absUrl("src");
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
        host = host.toLowerCase(Locale.ROOT);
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
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            L.e("WebView render process gone, didCrash=" + detail.didCrash());
            return true;
        }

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
            Uri uri = request.getUrl();
            if (!request.isForMainFrame()) {
                return !isAllowedIframeNavigation(uri);
            }
            WebUtils.openWap(uri.toString(), getContext());
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            if (mDestroyed) {
                return;
            }
            // download the imgs in mImgs list
            downloadImgs();
            if (onHtmlRenderListener != null) {
                HtmlView.this.postDelayed(mClearMinHeightRunnable, 100);
                onHtmlRenderListener.onRenderCompleted();
            }
            addIMGClickListener();
        }

        private void downloadImgs() {
            if (mDestroyed) {
                return;
            }
            for (String url : mImgs) {
                L.d("start download image: " + url);
                FutureTarget<File> target = ImageLoaders.with(App.get())
                        .downloadOnly()
                        .load(url)
                        .listener(new RequestListener<File>() {
                            @Override
                            public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<File> target, boolean isFirstResource) {
                                // TODO: 2018/12/23 click load again
                                HtmlView.this.post(() -> {
                                    if (mDestroyed) return;
                                    String localPath = "file:///android_asset/html/image_holder_failed.png";
                                    HtmlView.this.evaluateJavascript("reloadImg(" + jsArg(url) + "," + jsArg(localPath) + ");", null);
                                    Voast.debug("load image failed");
                                });
                                return false;
                            }

                            @SuppressLint("CheckResult")
                            @Override
                            public boolean onResourceReady(File file, Object model, Target<File> target, DataSource dataSource, boolean isFirstResource) {
                                if (mDestroyed) return false;
                                L.d("image download finished: " + url);
                                Observable.fromCallable(() -> HtmlImageCache.copy(getContext(), file, url))
                                        .subscribeOn(Schedulers.io())
                                        .observeOn(AndroidSchedulers.mainThread())
                                        .subscribe(localFile -> {
                                            if (mDestroyed) return;
                                            String localPath = "file://" + localFile.getAbsolutePath();
                                            L.d("reload image: " + localPath);
                                            HtmlView.this.evaluateJavascript("reloadImg(" + jsArg(url) + "," + jsArg(localPath) + ");", null);
                                        }, error -> {
                                            if (mDestroyed) return;
                                            L.w("copy image failed: " + error.getMessage());
                                            String localPath = "file:///android_asset/html/image_holder_failed.png";
                                            HtmlView.this.evaluateJavascript("reloadImg(" + jsArg(url) + "," + jsArg(localPath) + ");", null);
                                        }, () -> {
                                        }, disposable -> mDisposables.add(disposable));
                                return false;
                            }
                        }).submit();
                mImageTargets.add(target);
            }
        }

        private void addIMGClickListener() {
            HtmlView.this.post(() -> {
                if (mDestroyed) return;
                HtmlView.this.evaluateJavascript("addClickToImg()", null);
            });
        }

    }

    private static boolean isAllowedIframeNavigation(Uri uri) {
        if (uri == null) return false;
        String scheme = uri.getScheme();
        if ("about".equalsIgnoreCase(scheme)) return true;
        return "https".equalsIgnoreCase(scheme)
                && isAllowedIframeHost(uri.getHost())
                && ImageNetworkGuard.isSafeUrl(uri.toString());
    }

    private void setupImageBridge() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(this, "imagelistener",
                    Collections.singleton(BASE_URL),
                    (view, message, sourceOrigin, isMainFrame, replyProxy) ->
                            handleImageMessage(message, sourceOrigin, isMainFrame));
            return;
        }
        L.w("WebMessageListener unavailable, image click bridge disabled");
    }

    private void handleImageMessage(WebMessageCompat message, Uri sourceOrigin,
                                    boolean isMainFrame) {
        if (!isMainFrame || message == null
                || message.getType() != WebMessageCompat.TYPE_STRING
                || !isBaseOrigin(sourceOrigin)) {
            return;
        }
        String data = message.getData();
        if (data == null || data.length() > 220_000) return;
        try {
            JSONObject payload = new JSONObject(data);
            if (!"openImage".equals(payload.optString("action"))) return;
            Object indexValue = payload.opt("index");
            if (!(indexValue instanceof Integer)) return;
            JSONArray imgsJson = payload.optJSONArray("imgs");
            if (imgsJson == null || imgsJson.length() == 0 || imgsJson.length() > 100) {
                return;
            }
            String[] imgs = new String[imgsJson.length()];
            for (int i = 0; i < imgsJson.length(); i++) {
                Object value = imgsJson.opt(i);
                if (!(value instanceof String)) return;
                imgs[i] = (String) value;
            }
            openImages((Integer) indexValue, imgs);
        } catch (Exception e) {
            L.w("Ignored invalid image bridge message");
        }
    }

    private static boolean isBaseOrigin(Uri origin) {
        if (origin == null || !"https".equalsIgnoreCase(origin.getScheme())
                || !"www.v2ex.com".equalsIgnoreCase(origin.getHost())
                || origin.getUserInfo() != null) {
            return false;
        }
        int port = origin.getPort();
        if (port != -1 && port != 443) return false;
        String path = origin.getPath();
        return path == null || path.isEmpty() || "/".equals(path);
    }

    private void openImages(int index, String[] imgs) {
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
