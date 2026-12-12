package me.ghui.v2er.module.node;

import androidx.lifecycle.SavedStateHandle;

import java.util.ArrayList;
import java.util.List;

import me.ghui.v2er.module.base.ListStateViewModel;
import me.ghui.v2er.network.bean.NodeInfo;
import me.ghui.v2er.network.bean.NodeTopicInfo;

public class NodeTopicViewModel extends ListStateViewModel {

    private List<NodeTopicInfo.Item> mCachedItems;
    private NodeTopicInfo mCachedInfo;
    private NodeInfo mCachedNodeInfo;
    private int mCachedPage = -1;
    private boolean mCachedHasMore;

    public NodeTopicViewModel(SavedStateHandle state) {
        super(state);
    }

    public void saveState(List<NodeTopicInfo.Item> items, NodeTopicInfo info,
                          NodeInfo nodeInfo, int page, boolean hasMore) {
        mCachedItems = items == null ? null : new ArrayList<>(items);
        mCachedInfo = info;
        mCachedNodeInfo = nodeInfo;
        mCachedPage = page;
        mCachedHasMore = hasMore;
    }

    public void updateNodeInfo(NodeInfo nodeInfo) {
        mCachedNodeInfo = nodeInfo;
    }

    public boolean hasCachedState() {
        return mCachedItems != null && mCachedInfo != null;
    }

    public List<NodeTopicInfo.Item> getCachedItems() {
        return mCachedItems == null ? null : new ArrayList<>(mCachedItems);
    }

    public NodeTopicInfo getCachedInfo() {
        return mCachedInfo;
    }

    public NodeInfo getCachedNodeInfo() {
        return mCachedNodeInfo;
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
        mCachedNodeInfo = null;
        mCachedPage = -1;
        mCachedHasMore = false;
    }
}
