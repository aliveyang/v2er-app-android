package me.ghui.v2er.module.drawer.dailyhot;

import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.lifecycle.ViewModelProvider;
import android.view.View;

import javax.inject.Inject;

import me.ghui.v2er.R;
import me.ghui.v2er.databinding.CommonRecyclerviewLayoutBinding;
import me.ghui.v2er.adapter.base.CommonAdapter;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.injector.component.DaggerDailyHotComponent;
import me.ghui.v2er.injector.module.DailyHotModule;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.ListStateViewModel;
import me.ghui.v2er.module.base.ListScrollStateHelper;
import me.ghui.v2er.module.base.TopicListHelper;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.bean.DailyHotInfo;
import me.ghui.v2er.network.bean.TopicBasicInfo;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.util.L;
import me.ghui.v2er.widget.BaseRecyclerView;
import me.ghui.v2er.bus.event.TopicStatusChangedEvent;
import me.ghui.v2er.util.Check;

import java.util.List;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import me.ghui.v2er.widget.BaseToolBar;

/**
 * Created by ghui on 27/03/2017.
 */

public class DailyHotActivity extends BaseActivity<DailyHotContract.IPresenter> implements DailyHotContract.IView, MultiItemTypeAdapter.OnItemClickListener {

    BaseRecyclerView mRecyclerView;
    private CommonRecyclerviewLayoutBinding mBinding;
    private ListStateViewModel mListState;
    @Inject
    CommonAdapter<DailyHotInfo.Item> mDailyHotAdapter;
    private static final String TOPIC_PAGE_Y_POS_KEY = KEY("TOPIC_PAGE_Y_POS_KEY");
    private static final String TOPIC_Y_POS_OFFSET_KEY = KEY("topic_y_pos_offset");
    private static final String TOPIC_DATA_KEY = KEY("topic_data");
    private LinearLayoutManager mLayoutManager;
    private DailyHotInfo mData;


    @Override
    protected void startInject() {
        DaggerDailyHotComponent.builder()
                .appComponent(getAppComponent())
                .dailyHotModule(new DailyHotModule(DailyHotActivity.this))
                .build()
                .inject(this);
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.common_recyclerview_layout;
    }

    @Override
    protected void bindViews() {
        mBinding = CommonRecyclerviewLayoutBinding.bind(mContentRoot);
        mRecyclerView = mBinding.baseRecyclerview;
    }

    @Override
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return () -> mPresenter.start();
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
    }

    @Override
    protected void init() {
        mRecyclerView.addDivider();
        mLayoutManager = new LinearLayoutManager(this);
        mRecyclerView.setLayoutManager(mLayoutManager);
        mRecyclerView.setAdapter(mDailyHotAdapter);
        mListState = new ViewModelProvider(this).get(ListStateViewModel.class);
        mListState.prepareRestore();
        mRecyclerView.addOnScrollListener(ListScrollStateHelper.saver(mLayoutManager, mListState));
        mDailyHotAdapter.setOnItemClickListener(this);
        DailyHotInfoWrapper dailyHotInfoWrapper = IntentUtils.getSerializableExtra(
                getIntent(), TOPIC_DATA_KEY, DailyHotInfoWrapper.class);
        if (dailyHotInfoWrapper != null) {
            mData = dailyHotInfoWrapper.dailyHotInfo;
            fillView(mData);
            int count = mDailyHotAdapter.getItemCount();
            if (count > 0) {
                int pos = Math.max(0, Math.min(
                        getIntent().getIntExtra(TOPIC_PAGE_Y_POS_KEY, 0), count - 1));
                int maxOffset = getResources().getDisplayMetrics().heightPixels;
                int offset = Math.max(-maxOffset, Math.min(
                        getIntent().getIntExtra(TOPIC_Y_POS_OFFSET_KEY, 0), maxOffset));
                L.d("1findFirstCompletelyVisibleItemPosition: " + pos + ", offset: " + offset);
                post(() -> mLayoutManager.scrollToPositionWithOffset(pos, offset));
            }
        }
    }

    @Override
    public void fillView(DailyHotInfo dailyHotInfo) {
        mData = dailyHotInfo;
        mDailyHotAdapter.setData(dailyHotInfo);
        if (dailyHotInfo == null || dailyHotInfo.isEmpty()) {
            showEmptyState("今天还没有热榜内容");
        } else {
            hideStateView();
        }
        ListScrollStateHelper.restore(mRecyclerView, mLayoutManager, mListState);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onTopicStatusChanged(TopicStatusChangedEvent event) {
        if (!event.ignored || Check.isEmpty(event.topicId) || mData == null) {
            return;
        }
        List<DailyHotInfo.Item> data = mDailyHotAdapter.getDatas();
        if (data == null) {
            return;
        }
        TopicListHelper.removeTopic(data, event.topicId,
                DailyHotInfo.Item::getId, mDailyHotAdapter);
        mData.clear();
        mData.addAll(data);
    }

    @Override
    protected void onPause() {
        ListScrollStateHelper.saveNow(mLayoutManager, mListState);
        super.onPause();
    }

    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        DailyHotInfo.Item item = mDailyHotAdapter.getDatas().get(position);
        TopicBasicInfo basicInfo = new TopicBasicInfo.Builder(item.getTitle(), item.getMember().getAvatar())
                .author(item.getMember().getUserName())
                .tag(item.getNode().getTitle())
                .commentNum(item.getReplies())
                .build();
        TopicActivity.openById(item.getId(), this, holder.getView(R.id.avatar_img), basicInfo);
    }


}
