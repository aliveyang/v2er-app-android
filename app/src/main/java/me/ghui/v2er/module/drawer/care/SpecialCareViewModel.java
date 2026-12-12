package me.ghui.v2er.module.drawer.care;

import androidx.lifecycle.SavedStateHandle;

import java.util.ArrayList;
import java.util.List;

import me.ghui.v2er.module.base.ListStateViewModel;
import me.ghui.v2er.network.bean.CareInfo;

public class SpecialCareViewModel extends ListStateViewModel {

    private List<CareInfo.Item> mCachedItems;
    private CareInfo mCachedInfo;
    private int mCachedPage = -1;
    private boolean mCachedHasMore;

    public SpecialCareViewModel(SavedStateHandle state) {
        super(state);
    }

    public void saveState(List<CareInfo.Item> items, CareInfo info, int page,
                          boolean hasMore) {
        mCachedItems = items == null ? null : new ArrayList<>(items);
        mCachedInfo = info;
        mCachedPage = page;
        mCachedHasMore = hasMore;
    }

    public boolean hasCachedState() {
        return mCachedItems != null && mCachedInfo != null;
    }

    public List<CareInfo.Item> getCachedItems() {
        return mCachedItems == null ? null : new ArrayList<>(mCachedItems);
    }

    public CareInfo getCachedInfo() {
        return mCachedInfo;
    }

    public int getCachedPage() {
        return mCachedPage;
    }

    public boolean getCachedHasMore() {
        return mCachedHasMore;
    }

    public void clearCachedState() {
        mCachedItems = null;
        mCachedInfo = null;
        mCachedPage = -1;
        mCachedHasMore = false;
    }
}
