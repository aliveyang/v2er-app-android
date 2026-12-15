package me.ghui.v2er.module.home;

import android.os.Bundle;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import android.view.View;

import java.util.List;

import javax.inject.Inject;

import me.ghui.v2er.R;
import me.ghui.v2er.databinding.CommonLoadMoreRecyclerviewBinding;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.injector.component.DaggerNewsComponent;
import me.ghui.v2er.injector.module.NewsModule;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.bean.NewsInfo;
import me.ghui.v2er.network.bean.TopicBasicInfo;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.widget.LoadMoreRecyclerView;
import me.ghui.v2er.bus.event.TopicStatusChangedEvent;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.module.base.TopicListHelper;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/**
 * Created by ghui on 22/03/2017.
 */

public class NewsFragment extends BaseHomeFragment<NewsContract.IPresenter> implements NewsContract.IView,
        MultiItemTypeAdapter.OnItemClickListener, MainActivity.ChangeTabTypeDelegate {

    LoadMoreRecyclerView mRecyclerView;
    private CommonLoadMoreRecyclerviewBinding mBinding;
    @Inject
    LoadMoreRecyclerView.Adapter<NewsInfo.Item> mAdapter;
    private TabInfo mCurrentTab;
    private UpdateUnReadMsgDelegate mUpdateUnReadMsgDelegate;
    private NewsInfo mNewsInfo;
    private LinearLayoutManager mLayoutManager;
    private long mLoadedGeneration = -1;
    private boolean mGenerationRefreshPending;

    public static NewsFragment newInstance(NewsFragment.RestoreData restoreData) {
        Bundle args = new Bundle();
        if (restoreData != null) {
            args.putSerializable(KEY_DATA, restoreData);
        }
        NewsFragment fragment = new NewsFragment();
        fragment.setArguments(args);
        return fragment;
    }

    public static NewsFragment newInstance() {
        return newInstance(null);
    }

    public RestoreData getRestoreData() {
        if (mNewsInfo == null) {
            return null;
        }
        int pos = mLayoutManager.findFirstVisibleItemPosition();
        int offset = 0;
        View firstChild = mRecyclerView.getChildAt(0);
        if (firstChild != null) {
            offset = firstChild.getTop();
        }
        mNewsInfo.setItems(mAdapter.getDatas());
        RestoreData<NewsInfo> data =
                new RestoreData<>(mPresenter.getPage(), pos, offset, mNewsInfo);
        data.generation = mLoadedGeneration;
        return data;
    }

    public void setUpdateUnReadMsgDelegate(UpdateUnReadMsgDelegate updateUnReadMsgDelegate) {
        mUpdateUnReadMsgDelegate = updateUnReadMsgDelegate;
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.common_load_more_recyclerview;
    }

    @Override
    protected void bindViews() {
        mBinding = CommonLoadMoreRecyclerviewBinding.bind(mContentRoot);
        mRecyclerView = mBinding.getRoot();
    }

    @Override
    protected void startInject() {
        DaggerNewsComponent.builder()
                .appComponent(getAppComponent())
                .newsModule(new NewsModule(this))
                .build()
                .inject(this);
    }

    @Override
    protected void init() {
        mCurrentTab = TabInfo.getSelectTab();
        mAdapter.setOnItemClickListener(this);
        mRecyclerView.addDivider();
        mRecyclerView.setLayoutManager(mLayoutManager = new LinearLayoutManager(getContext()));
        mRecyclerView.setAdapter(mAdapter);
        mRecyclerView.setOnLoadMoreListener(willLoadPage -> {
            L.d("onLoadMore.willLoadPage: " + willLoadPage);

            if (!mCurrentTab.isDefaultTab()) {
                toast("只有全部标签支持加载更多");
                mRecyclerView.setHasMore(false);
                return;
            }

            if (!UserUtils.isLogin()) {
                toast("登录后才能加载更多");
                mRecyclerView.setHasMore(false);
                return;
            }

            mPresenter.loadMore(willLoadPage);
        });

        RestoreData<NewsInfo> restoreData = (RestoreData) getArguments().getSerializable(KEY_DATA);
        if (restoreData != null) {
            mNewsInfo = restoreData.info;
            mRecyclerView.setWillLoadPage(restoreData.page);
            fillView(mNewsInfo, false);
            mLoadedGeneration = restoreData.generation;
            mGenerationRefreshPending =
                    mLoadedGeneration != NewsCache.generation();
            post(() -> mLayoutManager.scrollToPositionWithOffset(restoreData.scrollPos, restoreData.scrollOffset));
            hideLoading();
        }
    }

    @Override
    protected void lazyLoad() {
        if (mNewsInfo == null) {
            super.lazyLoad();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (mPresenter != null
                && (mGenerationRefreshPending
                || (mNewsInfo != null
                && mLoadedGeneration != NewsCache.generation()))) {
            mGenerationRefreshPending = true;
            mRecyclerView.resetWillLoadPage();
            if (mNewsInfo != null) {
                mNewsInfo = null;
                mAdapter.setData(null, false);
            }
            showLoading();
            mPresenter.start(true, false);
        }
    }

    @Override
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return () -> {
            mRecyclerView.resetWillLoadPage();
            mPresenter.start(true);
        };
    }

    @Override
    public void fillView(NewsInfo newsInfo, boolean isLoadMore) {
        fillView(newsInfo, isLoadMore, false);
    }

    @Override
    public void fillView(NewsInfo newsInfo, boolean isLoadMore, boolean backgroundRefresh) {
        int firstVisible = -1;
        int firstOffset = 0;
        String anchorId = null;
        String nextAnchorId = null;
        if (backgroundRefresh && mLayoutManager != null) {
            firstVisible = mLayoutManager.findFirstVisibleItemPosition();
            View firstChild = mLayoutManager.findViewByPosition(firstVisible);
            firstOffset = firstChild == null ? 0 : firstChild.getTop();
            List<NewsInfo.Item> current = mAdapter.getDatas();
            if (current != null && firstVisible >= 0 && firstVisible < current.size()) {
                anchorId = current.get(firstVisible).getId();
                if (firstVisible + 1 < current.size()) {
                    nextAnchorId = current.get(firstVisible + 1).getId();
                }
            }
        }
        mNewsInfo = newsInfo;
        if (!isLoadMore) {
            mLoadedGeneration = NewsCache.generation();
            mGenerationRefreshPending = false;
        }
        if (mUpdateUnReadMsgDelegate != null) {
            mUpdateUnReadMsgDelegate.updateUnReadMsg(1, newsInfo.getUnReadCount());
        }

        List<NewsInfo.Item> items = newsInfo.getItems();
        mAdapter.setData(items, isLoadMore);
        mRecyclerView.setHasMore(mCurrentTab.isDefaultTab());
        if (!isLoadMore) {
            boolean empty = items == null || items.isEmpty();
            if (empty) {
                showEmptyState("暂时没有内容");
            } else {
                hideStateView();
            }
            if (empty || !backgroundRefresh || firstVisible < 0
                    || (firstVisible == 0 && firstOffset == 0)) {
                mRecyclerView.scrollToPosition(0);
            } else {
                restoreAnchor(anchorId, nextAnchorId, firstOffset);
            }
        }
    }

    private void restoreAnchor(String anchorId, String nextAnchorId, int offset) {
        List<NewsInfo.Item> items = mAdapter.getDatas();
        if (anchorId != null && items != null) {
            for (int i = 0; i < items.size(); i++) {
                if (anchorId.equals(items.get(i).getId())) {
                    mLayoutManager.scrollToPositionWithOffset(i, offset);
                    return;
                }
            }
        }
        if (nextAnchorId != null && items != null) {
            for (int i = 0; i < items.size(); i++) {
                if (nextAnchorId.equals(items.get(i).getId())) {
                    mLayoutManager.scrollToPositionWithOffset(Math.max(0, i - 1), offset);
                    toast("列表已更新");
                    return;
                }
            }
        }
        toast("列表已更新");
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onTopicStatusChanged(TopicStatusChangedEvent event) {
        if (!event.ignored || Check.isEmpty(event.topicId)) {
            return;
        }
        List<NewsInfo.Item> data = mAdapter.getDatas();
        if (data == null) {
            return;
        }
        TopicListHelper.removeTopic(data, event.topicId, NewsInfo.Item::getId, mAdapter);
        if (mNewsInfo != null) {
            mNewsInfo.setItems(data);
        }
        if (data.isEmpty()) {
            showEmptyState("暂时没有内容");
        }
        NewsCache.clearAll(getContext());
        mLoadedGeneration = NewsCache.generation();
    }

    @Override
    public List<NewsInfo.Item> getNewsInfo() {
        return mAdapter.getDatas();
    }

    @Override
    public TabInfo getCurrentTab() {
        return mCurrentTab;
    }

    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        List<NewsInfo.Item> items = mAdapter.getDatas();
        if (position < 0 || items == null || position >= items.size()) {
            return;
        }
        View shareView = holder.getView(R.id.avatar_img);
        NewsInfo.Item item = items.get(position);
        TopicBasicInfo basicInfo = new TopicBasicInfo.Builder(item.getTitle(), item.getAvatar())
                .author(item.getUserName())
                .tag(item.getTagName())
                .tagLink(item.getTagLink())
                .commentNum(item.getReplies())
                .build();
        TopicActivity.open(item.getLinkPath(),
                getContext(), shareView, basicInfo);
    }


    @Override
    public void changeTabType(TabInfo tabInfo) {
        mCurrentTab = tabInfo;
        mRecyclerView.resetWillLoadPage();
        mPresenter.start(false, false);
    }

    @Override
    public void onLoadMoreFailed() {
        if (mRecyclerView != null) mRecyclerView.setLoadMoreFailed();
    }

}
