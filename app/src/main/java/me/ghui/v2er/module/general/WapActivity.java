package me.ghui.v2er.module.general;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.http.SslError;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import android.view.ViewGroup;
import android.webkit.JsResult;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebBackForwardList;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import java.util.Map;

import me.ghui.v2er.R;
import me.ghui.v2er.databinding.WapLayoutBinding;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.general.ShareManager;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.WebPageViewModel;
import me.ghui.v2er.network.UrlInterceptor;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.ClipboardUtils;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.widget.BaseToolBar;

import androidx.lifecycle.ViewModelProvider;

/**
 * Created by ghui on 30/06/2017.
 */

public class WapActivity extends BaseActivity {

    public static String URL_KEY = KEY("wap_url_value");
    public static String FORCH_OPENED_WEBVIEW = KEY("forch_opened_webview");

    public WebView mWebView;
    private WapLayoutBinding mBinding;
    protected String mStartUrl;
    protected String mCurrentUrl;
    private boolean mForchOpenedInWebView;
    private WebPageViewModel mViewModel;
    private boolean mScrollRestored;

    public static void open(String url, Context context, boolean forchOpenedInWebView) {
        Navigator.from(context)
                .putExtra(URL_KEY, url)
                .putExtra(FORCH_OPENED_WEBVIEW, forchOpenedInWebView)
                .to(WapActivity.class)
                .start();
    }

    @Override
    protected void parseExtras(Intent intent) {
        mViewModel = new ViewModelProvider(this).get(WebPageViewModel.class);
        mStartUrl = intent.getStringExtra(URL_KEY);
        mForchOpenedInWebView = intent.getBooleanExtra(FORCH_OPENED_WEBVIEW, false);
        mViewModel.setStartUrl(mStartUrl);
        mViewModel.setForceWebView(mForchOpenedInWebView);
        mCurrentUrl = mViewModel.getCurrentUrl();
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.wap_layout;
    }

    @Override
    protected void bindViews() {
        mBinding = WapLayoutBinding.bind(mContentRoot);
        mWebView = mBinding.webview;
    }

    @Override
    protected void init() {
        mWebView.setWebChromeClient(new BaseWebChromeClient());
        mWebView.setWebViewClient(new BaseWebViewClient());
        configWebView(mWebView.getSettings());
        if (mCurrentUrl != null) {
            loadUrl(mCurrentUrl);
        } else {
            firstLoad(null);
        }
    }

    protected void firstLoad(Map<String, String> headers) {
        loadUrl(mStartUrl, headers);
    }

    protected void configWebView(WebSettings settings) {
//        settings.setJavaScriptEnabled(true);
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
        mToolbar.inflateMenu(R.menu.wapview_menu);
        mToolbar.setOnMenuItemClickListener(menuItem -> {
            switch (menuItem.getItemId()) {
                case R.id.action_refresh:
                    showLoading();
                    refresh();
                    break;
                case R.id.action_share:
                    ShareManager.ShareData shareData = new ShareManager.ShareData.Builder(toolBar.getTitle().toString())
                            .link(mCurrentUrl)
                            .content("链接分享")
                            .build();
                    ShareManager shareManager = new ShareManager(shareData, this);
                    shareManager.showShareDialog();
                    break;
                case R.id.action_copy_url:
                    ClipboardUtils.copy(this, mCurrentUrl);
                    toast("链接已拷贝成功");
                    break;
                case R.id.action_open_in_browser:
                    IntentUtils.openInBrowser(mCurrentUrl, this);
                    break;
            }
            return false;
        });
    }

    @Override
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return () -> refresh();
    }

    protected void refresh() {
        loadUrl(mCurrentUrl);
    }

    protected void loadUrl(String url) {
        loadUrl(url, null);
    }

    protected void loadUrl(String url, Map<String, String> headers) {
        if (url != null) {
            mCurrentUrl = url;
            if (headers != null) {
                mWebView.loadUrl(url, headers);
            } else {
                mWebView.loadUrl(url);
            }
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (mViewModel != null && mWebView != null) {
            mViewModel.setCurrentUrl(mCurrentUrl);
            mViewModel.setScrollY(mWebView.getScrollY());
        }
        mWebView.onPause();
        mWebView.pauseTimers();
    }

    @Override
    public void onResume() {
        super.onResume();
        mWebView.resumeTimers();
        mWebView.onResume();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        ViewGroup viewParent = (ViewGroup) mWebView.getParent();
        if (viewParent != null) {
            viewParent.removeView(mWebView);
        }
        mWebView.removeAllViews();
        mWebView.destroy();
    }

    @Override
    protected boolean handleBackPressed() {
        if (mWebView.canGoBack() && mWebView.isShown()) {
            goBack();
            return true;
        } else {
            return super.handleBackPressed();
        }
    }

    @Override
    protected boolean hasCustomBackHandling() {
        return mWebView != null && mWebView.canGoBack() && mWebView.isShown();
    }

    private void goBack() {
        mWebView.goBack();
        WebBackForwardList backForwardList = mWebView.copyBackForwardList();
        setTitle(backForwardList.getCurrentItem().getTitle());
        refreshBackCallback();
    }

    protected void onWapPageStarted(WebView webview, String url) {
        showLoading();
    }

    protected void onWapProgressChanged(int progress) {

    }

    protected void onWapPageFinished(WebView webview, String url) {
        hideLoading();
        refreshBackCallback();
        if (!mScrollRestored) {
            mScrollRestored = true;
            int scrollY = mViewModel.getScrollY();
            if (scrollY > 0) {
                webview.post(() -> webview.scrollTo(0, scrollY));
            }
        }
    }

    protected void onWapReceivedError(int errorCode, String description) {

    }

    protected void onWapReceivedSslError(SslErrorHandler sslErrorHandler, SslError error) {
        // 证书错误必须显式拒绝，避免 WebView 证书校验进入未定义状态
        sslErrorHandler.cancel();
        hideLoading();
    }

    protected boolean checkIntercept(String currentUrl) {
        return UrlInterceptor.intercept(currentUrl, this, true, mForchOpenedInWebView);
    }

    protected void onWapReceivedTitle(String title) {
        if (title != null && title.startsWith("V2EX › ")) {
            title = title.replace("V2EX › ", "");
        }
        setTitle(title);
    }

    protected boolean onWapJsAlert(String url, String message, JsResult jsResult) {

        return false;
    }

    private class BaseWebViewClient extends WebViewClient {

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            L.e("WebView render process gone, didCrash=" + detail.didCrash());
            return true;
        }

        @SuppressWarnings("deprecation")
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return super.shouldOverrideUrlLoading(view, url) || checkIntercept(url);
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            super.onPageStarted(view, url, favicon);
            mCurrentUrl = url;
            onWapPageStarted(view, url);
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            onWapPageFinished(view, url);
        }

        @Override
        public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
            super.onReceivedError(view, errorCode, description, failingUrl);
            onWapReceivedError(errorCode, description);
        }

        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            onWapReceivedSslError(handler, error);
        }

    }

    private class BaseWebChromeClient extends WebChromeClient {

        @Override
        public void onReceivedTitle(WebView view, String title) {
            super.onReceivedTitle(view, title);
            onWapReceivedTitle(title);
        }

        @Override
        public boolean onJsAlert(WebView view, String url, String message, JsResult result) {
            return onWapJsAlert(url, message, result);
        }

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            super.onProgressChanged(view, newProgress);
            onWapProgressChanged(newProgress);
        }
    }
}
