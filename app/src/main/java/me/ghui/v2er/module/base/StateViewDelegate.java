package me.ghui.v2er.module.base;

import android.view.ViewGroup;
import android.widget.FrameLayout;

import me.ghui.v2er.widget.BaseStateView;

/**
 * Owns the empty/error/retry overlay so Activity and Fragment do not duplicate
 * its creation and lifecycle handling.
 */
public final class StateViewDelegate {

    private final ViewGroup mRoot;
    private BaseStateView mStateView;

    public StateViewDelegate(ViewGroup root) {
        mRoot = root;
    }

    public void showEmpty(String title, String message) {
        ensureView().showEmpty(title, message);
    }

    public void showError(String message, Runnable retryAction) {
        ensureView().showError(message, retryAction);
    }

    public void hide() {
        if (mStateView != null) {
            mStateView.hide();
        }
    }

    private BaseStateView ensureView() {
        if (mStateView == null) {
            mStateView = new BaseStateView(mRoot.getContext());
            mRoot.addView(mStateView, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mStateView.bringToFront();
        return mStateView;
    }
}
