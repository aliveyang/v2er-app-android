package me.ghui.v2er.module.base;

import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

/**
 * Keeps loading overlay and pull-to-refresh state in sync. The delay behavior
 * is preserved for pages that do not want a flash for fast first loads.
 */
public final class LoadingController {

    public interface Host {
        ViewGroup root();

        @Nullable
        SwipeRefreshLayout ptrLayout();

        View createLoadingView();

        void onLoadingViewCreated(View view);
    }

    private final Host mHost;
    private View mLoadingView;
    private long mFirstLoadingDelay;
    private Runnable mDelayLoadingRunnable;

    public LoadingController(Host host) {
        mHost = host;
    }

    public void setFirstLoadingDelay(long delay) {
        mFirstLoadingDelay = delay;
    }

    public void show() {
        ViewGroup root = mHost.root();
        if (root == null) {
            return;
        }
        if (mDelayLoadingRunnable != null) {
            root.removeCallbacks(mDelayLoadingRunnable);
            mDelayLoadingRunnable = null;
        }
        if (mLoadingView != null && mLoadingView.getVisibility() == View.VISIBLE) {
            return;
        }
        SwipeRefreshLayout ptr = mHost.ptrLayout();
        if (ptr != null && ptr.isRefreshing()) {
            return;
        }
        if (mLoadingView == null) {
            mLoadingView = mHost.createLoadingView();
            mHost.onLoadingViewCreated(mLoadingView);
        }
        if (mFirstLoadingDelay > 0) {
            mDelayLoadingRunnable = () -> {
                if (mFirstLoadingDelay != 0) {
                    mFirstLoadingDelay = 0;
                    mLoadingView.setVisibility(View.VISIBLE);
                }
            };
            root.postDelayed(mDelayLoadingRunnable, mFirstLoadingDelay);
        } else {
            mLoadingView.setVisibility(View.VISIBLE);
        }
    }

    public void hide() {
        ViewGroup root = mHost.root();
        SwipeRefreshLayout ptr = mHost.ptrLayout();
        if (ptr != null) {
            ptr.setRefreshing(false);
        }
        if (mLoadingView != null) {
            if (mFirstLoadingDelay != 0 && mDelayLoadingRunnable != null) {
                if (root != null) {
                    root.removeCallbacks(mDelayLoadingRunnable);
                }
                mFirstLoadingDelay = 0;
                mDelayLoadingRunnable = null;
            }
            mLoadingView.setVisibility(View.INVISIBLE);
        }
    }

    public void clear() {
        ViewGroup root = mHost.root();
        if (mDelayLoadingRunnable != null) {
            if (root != null) {
                root.removeCallbacks(mDelayLoadingRunnable);
            }
            mDelayLoadingRunnable = null;
        }
        if (mLoadingView != null) {
            mLoadingView.setVisibility(View.INVISIBLE);
        }
        mLoadingView = null;
    }
}
