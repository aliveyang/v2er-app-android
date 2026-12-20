package me.ghui.v2er.module.drawer.star;

import android.os.Bundle;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import android.view.View;

import java.io.Serializable;

import javax.inject.Inject;

import me.ghui.v2er.R;
import me.ghui.v2er.databinding.CommonLoadMoreRecyclerviewBinding;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.injector.component.DaggerTopicStarComponent;
import me.ghui.v2er.injector.module.TopicStarModule;
import me.ghui.v2er.module.base.BaseFragment;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.bean.TopicBasicInfo;
import me.ghui.v2er.network.bean.TopicStarInfo;
import me.ghui.v2er.widget.LoadMoreRecyclerView;
import me.ghui.v2er.bus.event.TopicStatusChangedEvent;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import static me.ghui.v2er.util.Utils.KEY;

/**
 * Created by ghui on 17/05/2017.
 */

public class TopicStarFragment extends BaseFragment<TopicStarContract.IPresenter> implements TopicStarContract.IView,
        LoadMoreRecyclerView.OnLoadMoreListener, MultiItemTypeAdapter.OnItemClickListener {

    LoadMoreRecyclerView mLoadMoreRecyclerView;
    private CommonLoadMoreRecyclerviewBinding mBinding;
    @Inject
    LoadMoreRecyclerView.Adapter<TopicStarInfo.Item> mAdapter;
    private static final String KEY_DATA = KEY("page_data");
    private static final String KEY_PROMPT_LOGIN = KEY("prompt_login");
    private TopicStarInfo mTopicStarInfo;
    private LinearLayoutManager mLayoutManager;

    public static TopicStarFragment newInstance(RestoreData restoreData) {
        return newInstance(restoreData, true);
    }

    public static TopicStarFragment newInstance(RestoreData restoreData,
                                                boolean promptLogin) {
        Bundle args = new Bundle();
        if (restoreData != null) {
            args.putSerializable(KEY_DATA, restoreData);
        }
        args.putBoolean(KEY_PROMPT_LOGIN, promptLogin);
        TopicStarFragment fragment = new TopicStarFragment();
        fragment.setArguments(args);
        return fragment;
    }

    public static TopicStarFragment newInstance() {
        return newInstance(null);
    }

    public RestoreData getRestoreData() {
        int offset = mLoadMoreRecyclerView.getChildAt(0).getTop();
        int pos = mLayoutManager.findFirstVisibleItemPosition();
        if (mTopicStarInfo != null) {
            mTopicStarInfo.setItems(mAdapter.getDatas());
        }
        return new RestoreData(mPresenter.getPage(), pos, offset, mTopicStarInfo);
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.common_load_more_recyclerview;
    }

    @Override
    protected void bindViews() {
        mBinding = CommonLoadMoreRecyclerviewBinding.bind(mContentRoot);
        mLoadMoreRecyclerView = mBinding.getRoot();
    }

    @Override
    protected void startInject() {
        DaggerTopicStarComponent.builder()
                .appComponent(getAppComponent())
                .topicStarModule(new TopicStarModule(this, shouldPromptLogin()))
                .build().inject(this);
    }

    private boolean shouldPromptLogin() {
        return getArguments() == null
                || getArguments().getBoolean(KEY_PROMPT_LOGIN, true);
    }

    @Override
    protected void init() {
        mLoadMoreRecyclerView.addDivider();
        mLayoutManager = new LinearLayoutManager(getContext());
        mLoadMoreRecyclerView.setLayoutManager(mLayoutManager);
        mLoadMoreRecyclerView.setAdapter(mAdapter);
        mLoadMoreRecyclerView.setOnLoadMoreListener(this);
        mAdapter.setOnItemClickListener(this);

        RestoreData restoreData = (RestoreData) getArguments().getSerializable(KEY_DATA);
        if (restoreData != null) {
            mTopicStarInfo = restoreData.topicStarInfo;
            mLoadMoreRecyclerView.setWillLoadPage(restoreData.page);
            fillView(mTopicStarInfo, false);
            post(()-> mLayoutManager.scrollToPositionWithOffset(restoreData.scrollPos, restoreData.scrollOffset));
            hideLoading();
        }
    }

    @Override
    public void fillView(TopicStarInfo starInfo, boolean isLoadMore) {
        mTopicStarInfo = starInfo;
        if (starInfo == null) {
            mAdapter.setData(null);
            showEmptyState("还没有收藏的主题");
            return;
        }
        mAdapter.setData(starInfo.getItems(), isLoadMore);
        if (!isLoadMore) {
            if (starInfo.getItems() == null || starInfo.getItems().isEmpty()) {
                showEmptyState("还没有收藏的主题");
            } else {
                hideStateView();
            }
        }
        mLoadMoreRecyclerView.setHasMore(starInfo.getTotal() > mAdapter.getContentItemCount());
    }

    @Override
    public void onLoginRequired() {
        hideLoading();
        toast("登录后才能查看收藏");
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onTopicStatusChanged(TopicStatusChangedEvent event) {
        if (isAdded() && mPresenter != null) {
            mPresenter.start();
        }
    }

    @Override
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return () -> {
            mLoadMoreRecyclerView.resetWillLoadPage();
            mPresenter.start();
        };
    }

    @Override
    public void onLoadMore(int willLoadPage) {
        mPresenter.loadMore(willLoadPage);
    }

    @Override
    public void onLoadMoreFailed() {
        if (mLoadMoreRecyclerView != null) mLoadMoreRecyclerView.setLoadMoreFailed();
    }

    @Override
    protected void lazyLoad() {
        if (mTopicStarInfo == null) {
            super.lazyLoad();
        }
    }

    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        TopicStarInfo.Item item = mAdapter.getDatas().get(position);
        TopicBasicInfo basicInfo = new TopicBasicInfo.Builder(item.getTitle(), item.getAvatar())
                .author(item.getUserName())
                .commentNum(item.getCommentNum())
                .tag(item.getTag())
                .build();
        TopicActivity.open(item.getLink(), getContext(), holder.getView(R.id.avatar_img), basicInfo);
    }

    public static class RestoreData implements Serializable {
        public int page;
        public int scrollPos;
        public int scrollOffset;
        public TopicStarInfo topicStarInfo;

        public RestoreData(int page, int scrollPos, int scrollOffset, TopicStarInfo topicStarINfo) {
            this.page = page;
            this.scrollPos = scrollPos;
            this.scrollOffset = scrollOffset;
            this.topicStarInfo = topicStarINfo;
        }
    }
}
