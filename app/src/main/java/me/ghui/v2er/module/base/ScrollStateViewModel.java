package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

/**
 * Shared saved-scroll-state behavior for ViewModels that own list screens.
 */
public abstract class ScrollStateViewModel extends ViewModel {

    private static final String KEY_POSITION = "scroll_position";
    private static final String KEY_OFFSET = "scroll_offset";

    private final SavedStateHandle mState;
    private boolean mScrollRestored;

    protected ScrollStateViewModel(SavedStateHandle state) {
        mState = state;
    }

    public void saveScroll(int position, int offset) {
        mState.set(KEY_POSITION, position);
        mState.set(KEY_OFFSET, offset);
    }

    public void prepareRestore() {
        mScrollRestored = false;
    }

    public int[] takeScrollRestore() {
        if (mScrollRestored) {
            return null;
        }
        mScrollRestored = true;
        Integer position = mState.get(KEY_POSITION);
        Integer offset = mState.get(KEY_OFFSET);
        if (position == null || position < 0) {
            return null;
        }
        return new int[]{position, offset == null ? 0 : offset};
    }

    public void clearScrollState() {
        mState.set(KEY_POSITION, -1);
        mState.set(KEY_OFFSET, 0);
        mScrollRestored = true;
    }
}
