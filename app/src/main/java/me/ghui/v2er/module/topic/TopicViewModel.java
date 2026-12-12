package me.ghui.v2er.module.topic;

import androidx.lifecycle.SavedStateHandle;

import me.ghui.v2er.module.base.ScrollStateViewModel;

/**
 * Restores the last loaded page and scroll position without serializing TopicInfo.
 */
public class TopicViewModel extends ScrollStateViewModel {

    private static final String KEY_PAGE = "topic_page";

    private final SavedStateHandle mState;

    public TopicViewModel(SavedStateHandle state) {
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
