package me.ghui.v2er.module.drawer.care;

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.lifecycle.ViewModelProvider;
import android.view.View;

import javax.inject.Inject;

import me.ghui.v2er.R;
import me.ghui.v2er.databinding.CommonLoadMoreRecyclerviewBinding;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.injector.component.DaggerSpecialCareComponent;
import me.ghui.v2er.injector.module.SpecialCareModule;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.ListScrollStateHelper;
import me.ghui.v2er.module.base.TopicListHelper;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.bean.CareInfo;
import me.ghui.v2er.network.bean.TopicBasicInfo;
import me.ghui.v2er.util.L;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.widget.LoadMoreRecyclerView;
import me.ghui.v2er.bus.event.TopicStatusChangedEvent;
import me.ghui.v2er.util.TopicIdUtils;
import me.ghui.v2er.util.Check;

import java.util.List;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

/**
 * Created by ghui on 16/05/2017.
 */

public class SpecialCareActivity extends BaseActivity<SpecialCareContract.IPresenter> implements SpecialCareContract.IView,
        LoadMoreRecyclerView.OnLoadMoreListener, MultiItemTypeAdapter.OnItemClickListener {
    LoadMoreRecyclerView mLoadMoreRecyclerView;
    private CommonLoadMoreRecyclerviewBinding mBinding;
    private SpecialCareViewModel mListState;
    @Inject
    LoadMoreRecyclerView.Adapter<CareInfo.Item> mAdapter;
    private LinearLayoutManager mLinearLayoutManager;
    private CareInfo mCareInfo;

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
        DaggerSpecialCareComponent.builder()
                .appComponent(getAppComponent())
                .specialCareModule(new SpecialCareModule(this))
                .build().inject(this);
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
    }

    @Override
    protected void init() {
        mLoadMoreRecyclerView.addDivider();
        mLinearLayoutManager = new LinearLayoutManager(getContext());
        mLoadMoreRecyclerView.setLayoutManager(mLinearLayoutManager);
        mLoadMoreRecyclerView.setAdapter(mAdapter);
        mLoadMoreRecyclerView.setOnLoadMoreListener(this);
        mAdapter.setOnItemClickListener(this);
        mListState = new ViewModelProvider(this).get(SpecialCareViewModel.class);
        mListState.prepareRestore();
        mLoadMoreRecyclerView.addOnScrollListener(
                ListScrollStateHelper.saver(mLinearLayoutManager, mListState));
    }

    @Override
    protected void autoLoad() {
        if (mListState != null && mListState.hasCachedState()) {
            renderCachedState();
            return;
        }
        if (mCareInfo == null) {
            if (mListState.getPage() > 0) {
                mListState.clearScrollState();
            }
            super.autoLoad();
        }
    }

    private void renderCachedState() {
        mCareInfo = mListState.getCachedInfo();
        mAdapter.setData(mListState.getCachedItems(), false);
        mLoadMoreRecyclerView.setWillLoadPage(mListState.getCachedPage());
        mLoadMoreRecyclerView.setHasMore(mListState.getCachedHasMore());
        mListState.setPage(mListState.getCachedPage());
        if (mAdapter.getContentItemCount() == 0) {
            showEmptyState("还没有特别关注的主题");
        } else {
            hideStateView();
        }
        restoreScrollPosition();
    }

    @Override
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return () -> {
            mLoadMoreRecyclerView.resetWillLoadPage();
            mPresenter.start();
        };
    }

    @Override
    protected void onPause() {
        ListScrollStateHelper.saveNow(mLinearLayoutManager, mListState);
        super.onPause();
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
    public void fillView(CareInfo careInfo, boolean isLoadMore) {
        mCareInfo = careInfo;
        if (careInfo == null) {
            mAdapter.setData(null);
            mListState.clearCachedState();
            showEmptyState("还没有特别关注的主题");
            return;
        }
        mAdapter.setData(careInfo.getItems(), isLoadMore);
        int page = mPresenter.getPage() > 0 ? mPresenter.getPage() : mListState.getPage();
        if (page > 0) {
            mListState.setPage(page);
        }
        if (!isLoadMore) {
            if (careInfo.getItems() == null || careInfo.getItems().isEmpty()) {
                showEmptyState("还没有特别关注的主题");
            } else {
                hideStateView();
            }
        }
        boolean hasMore = mAdapter.getContentItemCount() < careInfo.getTotal();
        mLoadMoreRecyclerView.setHasMore(hasMore);
        mListState.saveState(mAdapter.getDatas(), careInfo, page, hasMore);
        if (!isLoadMore) {
            restoreScrollPosition();
        }
    }

    private void restoreScrollPosition() {
        ListScrollStateHelper.restore(mLoadMoreRecyclerView, mLinearLayoutManager, mListState);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onTopicStatusChanged(TopicStatusChangedEvent event) {
        if (!event.ignored || Check.isEmpty(event.topicId) || mCareInfo == null) {
            return;
        }
        List<CareInfo.Item> data = mAdapter.getDatas();
        if (data == null) {
            return;
        }
        TopicListHelper.removeTopic(data, event.topicId,
                item -> TopicIdUtils.fromLink(item.getLink()), mAdapter);
        mCareInfo.setItems(data);
        mListState.saveState(data, mCareInfo, mListState.getPage(),
                mLoadMoreRecyclerView.hasMore());
    }


    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        CareInfo.Item item = mAdapter.getItem(position);
        TopicBasicInfo basicInfo = new TopicBasicInfo.Builder(item.getTitle(), item.getAvatar())
                .author(item.getUserName())
                .tag(item.getTagName())
                .commentNum(item.getComentNum())
                .build();
        TopicActivity.open(mAdapter.getDatas().get(position).getLink(), this, holder.getView(R.id.avatar_img), basicInfo);
    }
}
