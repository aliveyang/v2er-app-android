package me.ghui.v2er.module.home;

import android.os.Bundle;
import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import javax.inject.Inject;

import me.ghui.v2er.R;
import me.ghui.v2er.databinding.CommonLoadMoreRecyclerviewBinding;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.injector.component.DaggerXnaComponent;
import me.ghui.v2er.injector.module.XnaModule;
import me.ghui.v2er.network.UrlInterceptor;
import me.ghui.v2er.network.bean.XnaInfo;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.WebUtils;
import me.ghui.v2er.widget.LoadMoreRecyclerView;

public class XnaFragment extends BaseHomeFragment<XnaContract.IPresenter>
        implements XnaContract.IView, MultiItemTypeAdapter.OnItemClickListener {

    LoadMoreRecyclerView mRecyclerView;
    private CommonLoadMoreRecyclerviewBinding mBinding;
    @Inject
    LoadMoreRecyclerView.Adapter<XnaInfo.Item> mAdapter;
    private XnaInfo mXnaInfo;
    private LinearLayoutManager mLayoutManager;

    public static XnaFragment newInstance(RestoreData restoreData) {
        Bundle args = new Bundle();
        if (restoreData != null) {
            args.putSerializable(KEY_DATA, restoreData);
        }
        XnaFragment fragment = new XnaFragment();
        fragment.setArguments(args);
        return fragment;
    }

    public RestoreData getRestoreData() {
        if (mXnaInfo == null) {
            return null;
        }
        int pos = mLayoutManager.findFirstVisibleItemPosition();
        int offset = 0;
        View firstChild = mRecyclerView.getChildAt(0);
        if (firstChild != null) {
            offset = firstChild.getTop();
        }
        mXnaInfo.setItems(mAdapter.getDatas());
        return new RestoreData<>(mPresenter.getPage(), pos, offset, mXnaInfo);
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
        DaggerXnaComponent.builder()
                .appComponent(getAppComponent())
                .xnaModule(new XnaModule(this))
                .build()
                .inject(this);
    }

    @Override
    protected void init() {
        mAdapter.setOnItemClickListener(this);
        mRecyclerView.addDivider();
        mRecyclerView.setLayoutManager(mLayoutManager = new LinearLayoutManager(getContext()));
        mRecyclerView.setAdapter(mAdapter);
        mRecyclerView.setOnLoadMoreListener(willLoadPage -> {
            L.d("xna load more: " + willLoadPage);
            mPresenter.loadMore(willLoadPage);
        });

        RestoreData<XnaInfo> restoreData = (RestoreData) getArguments().getSerializable(KEY_DATA);
        if (restoreData != null) {
            mXnaInfo = restoreData.info;
            mRecyclerView.setWillLoadPage(restoreData.page);
            fillView(mXnaInfo, false);
            post(() -> mLayoutManager.scrollToPositionWithOffset(
                    restoreData.scrollPos, restoreData.scrollOffset));
            hideLoading();
        }
    }

    @Override
    protected void lazyLoad() {
        if (mXnaInfo == null) {
            super.lazyLoad();
        }
    }

    @Override
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return () -> {
            mRecyclerView.resetWillLoadPage();
            mPresenter.start();
        };
    }

    @Override
    public void fillView(XnaInfo info, boolean isLoadMore) {
        mXnaInfo = info;
        mAdapter.setData(info.getItems(), isLoadMore);
        mRecyclerView.setHasMore(info.hasMore());
        if (!isLoadMore) {
            if (info.getItems() == null || info.getItems().isEmpty()) {
                showEmptyState("暂时没有内容");
            } else {
                hideStateView();
            }
            mRecyclerView.scrollToPosition(0);
        }
    }

    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        if (position < 0 || position >= mAdapter.getDatas().size()) {
            return;
        }
        String link = mAdapter.getDatas().get(position).getLink();
        if (Check.isEmpty(link) || !UrlInterceptor.hasWebScheme(link)) {
            toast("链接无效");
            return;
        }
        WebUtils.openWap(link, getContext());
    }

    @Override
    public void onLoadMoreFailed() {
        if (mRecyclerView != null) mRecyclerView.setLoadMoreFailed();
    }
}
