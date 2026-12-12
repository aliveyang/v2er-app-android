package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;

/**
 * Restores list page and scroll position after recreation without passing data objects.
 */
public class ListStateViewModel extends ScrollStateViewModel {

    private static final String KEY_PAGE = "list_page";

    private final SavedStateHandle mState;

    public ListStateViewModel(SavedStateHandle state) {
        super(state);
        mState = state;
    }

    public int getPage() {
        Integer value = mState.get(KEY_PAGE);
        return value == null ? -1 : value;
    }

    public void setPage(int page) {
        mState.set(KEY_PAGE, page);
    }
}
