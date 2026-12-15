package me.ghui.v2er.module.topic;

import androidx.lifecycle.SavedStateHandle;

import java.util.ArrayList;
import java.util.List;

import me.ghui.v2er.module.base.ScrollStateViewModel;
import me.ghui.v2er.network.bean.TopicInfo;

/**
 * Restores the last loaded page and scroll position without serializing TopicInfo.
 */
public class TopicViewModel extends ScrollStateViewModel {

    private static final String KEY_PAGE = "topic_page";
    private static final String KEY_REPLY_SORT = "topic_reply_sort";

    private final SavedStateHandle mState;
    private List<TopicInfo.Item> mCachedItems;
    private TopicInfo mCachedInfo;
    private int mCachedPage = -1;
    private boolean mCachedHasMore;
    private boolean mCachedFresh;
    private long mCachedGeneration = -1;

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

    public void saveState(List<TopicInfo.Item> items, TopicInfo info, int page,
                          boolean hasMore, boolean fresh, long generation) {
        mCachedItems = items == null ? null : new ArrayList<>(items);
        mCachedInfo = info;
        mCachedPage = page;
        mCachedHasMore = hasMore;
        mCachedFresh = fresh;
        mCachedGeneration = generation;
    }

    public boolean hasCachedState() {
        return mCachedItems != null && mCachedInfo != null;
    }

    public List<TopicInfo.Item> getCachedItems() {
        return mCachedItems == null ? null : new ArrayList<>(mCachedItems);
    }

    public TopicInfo getCachedInfo() {
        return mCachedInfo;
    }

    public int getCachedPage() {
        return mCachedPage;
    }

    public boolean getCachedHasMore() {
        return mCachedHasMore;
    }

    public boolean getCachedFresh() {
        return mCachedFresh;
    }

    public long getCachedGeneration() {
        return mCachedGeneration;
    }

    public TopicInfo.ReplySortType getReplySortType() {
        String value = mState.get(KEY_REPLY_SORT);
        if (value == null) {
            return TopicInfo.ReplySortType.BY_TIME;
        }
        try {
            return TopicInfo.ReplySortType.valueOf(value);
        } catch (IllegalArgumentException ignored) {
            return TopicInfo.ReplySortType.BY_TIME;
        }
    }

    public void setReplySortType(TopicInfo.ReplySortType sortType) {
        mState.set(KEY_REPLY_SORT,
                (sortType == null ? TopicInfo.ReplySortType.BY_TIME : sortType).name());
    }

    public void clearCachedState() {
        mCachedItems = null;
        mCachedInfo = null;
        mCachedPage = -1;
        mCachedHasMore = false;
        mCachedFresh = false;
        mCachedGeneration = -1;
    }
}
