package me.ghui.v2er.module.base;

import androidx.lifecycle.SavedStateHandle;
import androidx.lifecycle.ViewModel;

public class PageHostViewModel extends ViewModel {

    private static final String KEY_PAGE_ID = "host_page_id";

    private final SavedStateHandle mState;

    public PageHostViewModel(SavedStateHandle state) {
        mState = state;
    }

    public String getPageId() {
        return mState.get(KEY_PAGE_ID);
    }

    public void setPageId(String pageId) {
        mState.set(KEY_PAGE_ID, pageId);
    }
}
