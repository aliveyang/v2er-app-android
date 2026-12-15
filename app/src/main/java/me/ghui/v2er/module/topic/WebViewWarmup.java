package me.ghui.v2er.module.topic;

import android.os.Handler;
import android.os.Looper;
import android.webkit.WebView;

import androidx.webkit.WebViewCompat;
import androidx.webkit.WebViewOutcomeReceiver;
import androidx.webkit.WebViewStartUpConfig;
import androidx.webkit.WebViewStartUpResult;
import androidx.webkit.WebViewStartupException;

import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;

import io.reactivex.schedulers.Schedulers;
import me.ghui.v2er.general.App;
import me.ghui.v2er.util.L;

public final class WebViewWarmup {
    private static final AtomicBoolean sScheduled = new AtomicBoolean();

    private WebViewWarmup() {
    }

    public static void warmWhenIdle() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(WebViewWarmup::warmWhenIdle);
            return;
        }
        if (!sScheduled.compareAndSet(false, true)) {
            return;
        }
        Looper.myQueue().addIdleHandler(() -> {
            warm();
            return false;
        });
    }

    private static void warm() {
        if (startAsyncIfAvailable()) {
            return;
        }
        try {
            final WebView webView = new WebView(App.get());
            webView.loadUrl("about:blank");
            webView.destroy();
        } catch (Throwable error) {
            L.w("WebView warmup skipped: " + error.getClass().getSimpleName());
        }
    }

    @SuppressWarnings({"UnsafeOptInUsageError", "deprecation"})
    private static boolean startAsyncIfAvailable() {
        try {
            Executor background = command -> Schedulers.io().scheduleDirect(command);
            WebViewStartUpConfig config = new WebViewStartUpConfig.Builder(background)
                    .setShouldRunUiThreadStartUpTasks(false)
                    .build();
            WebViewCompat.startUpWebView(App.get(), config,
                    new WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException>() {
                        @Override
                        public void onResult(WebViewStartUpResult result) {
                        }

                        @Override
                        public void onError(WebViewStartupException error) {
                            L.w("WebView async warmup failed: "
                                    + error.getClass().getSimpleName());
                        }
                    });
            return true;
        } catch (Throwable error) {
            L.w("WebView async warmup skipped: " + error.getClass().getSimpleName());
            return false;
        }
    }

}
