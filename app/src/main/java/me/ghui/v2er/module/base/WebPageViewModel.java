package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

/**
 * Small state holder for web-backed pages. URLs and scroll offsets only; no
 * page payloads are stored in SavedStateHandle.
 */
public class WebPageViewModel extends ViewModel {

    private static final String KEY_START_URL = "web_start_url";
    private static final String KEY_CURRENT_URL = "web_current_url";
    private static final String KEY_FORCE_WEBVIEW = "web_force_webview";
    private static final String KEY_SCROLL_Y = "web_scroll_y";

    private final SavedStateHandle mState;

    public WebPageViewModel(SavedStateHandle state) {
        mState = state;
    }

    public String getStartUrl() {
        return mState.get(KEY_START_URL);
    }

    public void setStartUrl(String url) {
        mState.set(KEY_START_URL, url);
    }

    public String getCurrentUrl() {
        return mState.get(KEY_CURRENT_URL);
    }

    public void setCurrentUrl(String url) {
        mState.set(KEY_CURRENT_URL, url);
    }

    public boolean isForceWebView() {
        Boolean value = mState.get(KEY_FORCE_WEBVIEW);
        return value != null && value;
    }

    public void setForceWebView(boolean force) {
        mState.set(KEY_FORCE_WEBVIEW, force);
    }

    public int getScrollY() {
        Integer value = mState.get(KEY_SCROLL_Y);
        return value == null ? 0 : value;
    }

    public void setScrollY(int scrollY) {
        mState.set(KEY_SCROLL_Y, scrollY);
    }
}
