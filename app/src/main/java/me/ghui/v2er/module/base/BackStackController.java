package me.ghui.v2er.module.base;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.OnBackPressedDispatcher;
import androidx.lifecycle.LifecycleOwner;

import java.util.Stack;

import me.ghui.v2er.util.Check;

/**
 * Owns the {@link IBackable} stack and predictive-back callback semantics.
 */
public final class BackStackController {

    public interface Host {
        boolean hasCustomBackHandling();

        boolean handleBackPressed();
    }

    private final Host mHost;
    private final Stack<IBackable> mBackables = new Stack<>();
    private final OnBackPressedCallback mCallback = new OnBackPressedCallback(false) {
        @Override
        public void handleOnBackPressed() {
            if (mHost.handleBackPressed()) {
                refresh();
                return;
            }
            setEnabled(false);
            mDispatcher.onBackPressed();
        }
    };
    private OnBackPressedDispatcher mDispatcher;

    public BackStackController(Host host) {
        mHost = host;
    }

    public void attach(LifecycleOwner owner, OnBackPressedDispatcher dispatcher) {
        mDispatcher = dispatcher;
        dispatcher.addCallback(owner, mCallback);
        refresh();
    }

    public void handleBackable(IBackable backable) {
        if (backable == null) {
            return;
        }
        if (!mBackables.contains(backable)) {
            mBackables.push(backable);
        }
        refresh();
    }

    public IBackable popBackable(IBackable backable) {
        mBackables.remove(backable);
        refresh();
        return backable;
    }

    public boolean pop() {
        if (mBackables.isEmpty()) {
            return false;
        }
        mBackables.pop().onBackPressed();
        refresh();
        return true;
    }

    public boolean isEmpty() {
        return mBackables.isEmpty();
    }

    public void clear() {
        mBackables.clear();
    }

    public void refresh() {
        mCallback.setEnabled(mHost.hasCustomBackHandling() || !Check.isEmpty(mBackables));
    }
}
