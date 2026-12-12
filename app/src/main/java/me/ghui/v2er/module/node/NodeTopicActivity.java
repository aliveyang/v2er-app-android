package me.ghui.v2er.module.node;

import android.app.SharedElementCallback;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import androidx.annotation.Nullable;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.lifecycle.ViewModelProvider;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;

import java.util.List;
import java.util.Map;

import javax.inject.Inject;

import jp.wasabeef.glide.transformations.BlurTransformation;
import me.ghui.v2er.util.Theme;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.ActTagPageBinding;
import me.ghui.v2er.adapter.base.MultiItemTypeAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.image.ImageLoaders;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.general.ShareManager;
import me.ghui.v2er.general.Vtml;
import me.ghui.v2er.injector.component.DaggerNodeTopicComponnet;
import me.ghui.v2er.injector.module.NodeTopicModule;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.ListStateViewModel;
import me.ghui.v2er.module.base.ListScrollStateHelper;
import me.ghui.v2er.module.base.TopicListHelper;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.bean.NodeInfo;
import me.ghui.v2er.network.bean.NodeTopicInfo;
import me.ghui.v2er.network.bean.TopicBasicInfo;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.UriUtils;
import me.ghui.v2er.util.ViewUtils;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.bus.event.TopicStatusChangedEvent;
import me.ghui.v2er.util.TopicIdUtils;
import me.ghui.v2er.util.Check;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;
import me.ghui.v2er.widget.FollowProgressBtn;
import me.ghui.v2er.widget.HackRecyclerView;
import me.ghui.v2er.widget.LoadMoreRecyclerView;
import me.ghui.v2er.widget.dialog.ConfirmDialog;
import me.ghui.v2er.widget.listener.AppBarStateChangeListener;
import me.ghui.v2er.widget.richtext.RichText;

/**
 * Created by ghui on 25/05/2017.
 * 节点话题页
 */

public class NodeTopicActivity extends BaseActivity<NodeTopicContract.IPresenter> implements NodeTopicContract.IView,
        MultiItemTypeAdapter.OnItemClickListener, LoadMoreRecyclerView.OnLoadMoreListener, HackRecyclerView.AppBarTracking {
    private static final String TAG_NODE_ID_KEY = KEY("node_id_key");
    private static final String TAG_INIT_PAGE_KEY = KEY("node_init_page_key");
    private static final String TAG_BASIC_NODE_INFO = KEY("node_basic_node_info");
    HackRecyclerView mRecyclerView;
    ImageView mNodeImg;
    ImageView mBigImgBg;
    TextView mNodeText;
    TextView mNodeDesTv;
    CollapsingToolbarLayout mCollapsingToolbarLayout;
    AppBarLayout mAppBarLayout;
    BaseToolBar mToolbar;
    TextView mNodeTopicNumTv;
    TextView mNodeStarNumTv;
    FollowProgressBtn mStarBtn;
    private ActTagPageBinding mBinding;
    private NodeTopicViewModel mListState;
    @Inject
    LoadMoreRecyclerView.Adapter<NodeTopicInfo.Item> mAdapter;
    private String mTagName;
    //page value when enter
    private int mInitPage;
    private NodeInfo mNodeInfo;

    private MenuItem mLoveMenuItem;
    private NodeTopicInfo mNodeTopicInfo;
    private boolean isAppbarExpanted;
    private boolean mIsReturning;
    private final SharedElementCallback mCallback = new SharedElementCallback() {
        @Override
        public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
            if (mIsReturning && !isAppbarExpanted) {
                names.clear();
                sharedElements.clear();
            }
        }
    };
    //for bugfix start: https://stackoverflow.com/questions/45192654/how-to-avoid-collapsingtoolbarlayout-not-being-snapped-or-being-wobbly-when-sc
    private int mAppBarOffset;
    private boolean mAppBarIdle = false;
    //for bugfix end
    private int mAppBarMaxOffset;
    private LinearLayoutManager mLayoutManager;

    public static void openById(String nodeId, int page, Context context, View sourceView, NodeInfo nodeInfo) {
        if (sourceView != null && sourceView instanceof ImageView) {
            ImageView imgview = (ImageView) sourceView;
            if (ViewUtils.isSameImgRes(imgview, R.drawable.avatar_placeholder_drawable) || imgview.getDrawable() == null) {
                sourceView = null;
            }
        }
        Navigator.from(context)
                .to(NodeTopicActivity.class)
                .putExtra(NodeTopicActivity.TAG_NODE_ID_KEY, nodeId)
                .putExtra(NodeTopicActivity.TAG_INIT_PAGE_KEY, page)
                .putExtra(NodeTopicActivity.TAG_BASIC_NODE_INFO, nodeInfo)
                .shareElement(sourceView)
                .start();
    }

    public static void open(String link, int page, Context context) {
        openById(UriUtils.getLastSegment(link), page, context, null, null);
    }

    public static void open(String link, Context context) {
        openById(UriUtils.getLastSegment(link), 1, context, null, null);
    }

    public static void open(String link, Context context, View sourceView, NodeInfo nodeInfo) {
        openById(UriUtils.getLastSegment(link), 1, context, sourceView, nodeInfo);
    }

    @Override
    public void finishAfterTransition() {
        mIsReturning = true;
        super.finishAfterTransition();
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_tag_page;
    }

    @Override
    protected void bindViews() {
        mBinding = ActTagPageBinding.bind(mContentRoot);
        mRecyclerView = mContentRoot.findViewById(R.id.base_recyclerview);
        mNodeImg = mBinding.nodeImg;
        mBigImgBg = mBinding.bigImgBg;
        mNodeText = mBinding.nodeNameTv;
        mNodeDesTv = mBinding.nodeDescribtionTv;
        mCollapsingToolbarLayout = mBinding.collapsingToolbarLayout;
        mAppBarLayout = mBinding.nodeInfoAppbarLayout;
        mToolbar = mBinding.nodeInfoToobar;
        mNodeTopicNumTv = mBinding.nodeTopicNum;
        mNodeStarNumTv = mBinding.nodeStarNum;
        mStarBtn = mBinding.nodeInfoStarCt;
        mStarBtn.setOnClickListener(v -> onStarBtnClicked());
    }

    @Override
    protected BaseToolBar attachToolbar() {
        return null;
    }

    @Override
    protected ViewGroup attachStateViewHost() {
        return mContentRoot.findViewById(R.id.state_content_host);
    }

    @Override
    protected void parseExtras(Intent intent) {
        mTagName = intent.getStringExtra(TAG_NODE_ID_KEY);
        mInitPage = intent.getIntExtra(TAG_INIT_PAGE_KEY, 1);
        mNodeInfo = (NodeInfo) intent.getSerializableExtra(TAG_BASIC_NODE_INFO);
    }

    @Override
    protected void startInject() {
        DaggerNodeTopicComponnet.builder()
                .appComponent(getAppComponent())
                .nodeTopicModule(new NodeTopicModule(this))
                .build().inject(this);
    }

    @Override
    protected boolean supportShareElement() {
        return true;
    }

    @Override
    protected void init() {
        getWindow().setStatusBarColor(Color.TRANSPARENT);
        setEnterSharedElementCallback(mCallback);
        mToolbar.setOnDoubleTapListener(this);
        mToolbar.inflateMenu(R.menu.node_info_toolbar_menu);
        mLoveMenuItem = mToolbar.getMenu().findItem(R.id.action_star);
        mToolbar.setNavigationOnClickListener(view -> getOnBackPressedDispatcher().onBackPressed());
        mToolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_star) {
                onStarBtnClicked();
            } else if (item.getItemId() == R.id.action_share) {
                if (mNodeInfo == null) return false;
                String desc = mNodeInfo.getHeader();
                String title = mNodeInfo.getTitle();
//                ShareManager.shareText(title, mNodeInfo.getUrl(), this);
                ShareManager.ShareData shareData = new ShareManager.ShareData.Builder(title)
                        .content(Vtml.fromHtml(desc).toString())
                        .link(mNodeInfo.getUrl())
                        .img(mNodeInfo.getAvatar())
                        .build();
                ShareManager shareManager = new ShareManager(shareData, this);
                shareManager.showShareDialog();
            } else if (item.getItemId() == R.id.action_block) {

            }
            return true;
        });

        mRecyclerView.setAppBarTracking(this);
        mRecyclerView.setOnLoadMoreListener(this);
//        mRecyclerView.addDivider();
        mLayoutManager = new LinearLayoutManager(this);
        mRecyclerView.setLayoutManager(mLayoutManager);
        mRecyclerView.setAdapter(mAdapter);
        mAdapter.setOnItemClickListener(this);
        mListState = new ViewModelProvider(this).get(NodeTopicViewModel.class);
        mListState.prepareRestore();
        mRecyclerView.addOnScrollListener(ListScrollStateHelper.saver(mLayoutManager, mListState));
        mAppBarLayout.addOnOffsetChangedListener(new AppBarStateChangeListener() {
            @Override
            public void onStateChanged(AppBarLayout appBarLayout, State state) {
                if (state == State.EXPANDED) {
                    //展开状态
                    isAppbarExpanted = true;
                    mToolbar.setTitle(null);
                    mToolbar.setSubtitle(null);
                    mLoveMenuItem.setVisible(false);
                } else if (state == State.COLLAPSED) {
                    //折叠状态
                    isAppbarExpanted = false;
                    mLoveMenuItem.setVisible(true);
                    if (mNodeInfo != null) {
                        mToolbar.setTitle(mNodeInfo.getTitle());
                        mToolbar.setSubtitle(mNodeInfo.getTopics() + " 个主题");
                    }
                } else {
                    //中间状态
                }
            }

            @Override
            public void onOffsetChanged(AppBarLayout appBarLayout, int verticalOffset) {
                super.onOffsetChanged(appBarLayout, verticalOffset);
                mAppBarOffset = verticalOffset;
                mAppBarIdle = (mAppBarOffset >= 0) || (mAppBarOffset <= mAppBarMaxOffset);
            }
        });

        mAppBarLayout.post(() -> mAppBarMaxOffset = -mAppBarLayout.getTotalScrollRange());

        if (mNodeInfo != null) {
            fillHeaderView(mNodeInfo);
        }

    }

    @Override
    protected void autoLoad() {
        if (mListState != null && mListState.hasCachedState()) {
            renderCachedState();
            return;
        }
        if (mNodeTopicInfo == null) {
            if (mListState.getPage() > 0) {
                mListState.clearScrollState();
            }
            super.autoLoad();
        }
    }

    private void renderCachedState() {
        NodeInfo cachedNodeInfo = mListState.getCachedNodeInfo();
        if (cachedNodeInfo != null) {
            mNodeInfo = cachedNodeInfo;
            fillHeaderView(mNodeInfo);
        }
        mAdapter.setData(mListState.getCachedItems(), false);
        mRecyclerView.setWillLoadPage(mListState.getCachedPage());
        applyNodeListState(mListState.getCachedInfo(), mListState.getCachedPage(),
                mListState.getCachedHasMore());
        restoreScrollPosition();
        if (mNodeInfo == null) {
            mPresenter.loadHeader();
        }
    }

    @Override
    public String nodeName() {
        return mTagName;
    }

    @Override
    public String nodeId() {
        if (mNodeInfo == null) return null;
        return mNodeInfo.getId() + "";
    }

    @Override
    public int initPage() {
        return mInitPage;
    }


    @Override
    public void fillHeaderView(NodeInfo nodeInfo) {
        if (nodeInfo == null) {
            toast("加载出错!");
            return;
        }
        mNodeInfo = nodeInfo;
        mStarBtn.setVisibility(View.VISIBLE);
        mCollapsingToolbarLayout.setTitle(nodeInfo.getTitle());
        mNodeText.setText(nodeInfo.getTitle());
        String desc = nodeInfo.getHeader();
        RichText.from(desc).into(mNodeDesTv);
        mNodeTopicNumTv.setText(getString(R.string.node_topic_count, mNodeInfo.getTopics()));
        mNodeStarNumTv.setText(getString(R.string.node_star_count, mNodeInfo.getStars()));
        if (mNodeImg.getDrawable() == null || ViewUtils.isSameImgRes(mNodeImg, R.drawable.avatar_placeholder_drawable)) {
            ImageLoaders.with(this)
                    .load(nodeInfo.getAvatar())
                    .placeholder(R.drawable.avatar_placeholder_drawable)
                    .listener(new RequestListener<Drawable>() {
                        @Override
                        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
                            scheduleStartPostponedTransition(mNodeImg);
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                            scheduleStartPostponedTransition(mNodeImg);
                            return false;
                        }
                    }).into(mNodeImg);
            ImageLoaders.with(this)
                    .load(nodeInfo.getAvatar())
                    .placeholder(R.drawable.avatar_placeholder_drawable)
                    .transform(new BlurTransformation())
                    .into(mBigImgBg);
        }
        if (mListState != null) {
            mListState.updateNodeInfo(nodeInfo);
        }
    }

    @Override
    public void fillListView(NodeTopicInfo nodeTopicInfo, boolean isLoadMore) {
        mNodeTopicInfo = nodeTopicInfo;
        if (mNodeTopicInfo == null) {
            mAdapter.setData(null);
            mListState.clearCachedState();
            showEmptyState("该节点还没有主题");
            return;
        }
        mAdapter.setData(mNodeTopicInfo.getItems(), isLoadMore);
        int page = mPresenter.getPage() > 0 ? mPresenter.getPage() : mListState.getPage();
        boolean hasMore = mNodeTopicInfo.getTotal() > mAdapter.getContentItemCount();
        applyNodeListState(mNodeTopicInfo, page, hasMore);
        mListState.saveState(mAdapter.getDatas(), mNodeTopicInfo, mNodeInfo, page, hasMore);
        if (!isLoadMore) {
            restoreScrollPosition();
        }
    }

    private void applyNodeListState(NodeTopicInfo nodeTopicInfo, int page, boolean hasMore) {
        mNodeTopicInfo = nodeTopicInfo;
        if (page > 0) {
            mListState.setPage(page);
        }
        mRecyclerView.setHasMore(hasMore);
        if (mAdapter.getContentItemCount() == 0) {
            showEmptyState("该节点还没有主题");
        } else {
            hideStateView();
        }
        toggleStar(nodeTopicInfo.hasStared());
    }

    private void restoreScrollPosition() {
        ListScrollStateHelper.restore(mRecyclerView, mLayoutManager, mListState);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onTopicStatusChanged(TopicStatusChangedEvent event) {
        if (!event.ignored || Check.isEmpty(event.topicId) || mNodeTopicInfo == null) {
            return;
        }
        List<NodeTopicInfo.Item> data = mAdapter.getDatas();
        if (data == null) {
            return;
        }
        TopicListHelper.removeTopic(data, event.topicId,
                item -> TopicIdUtils.fromLink(item.getTopicLink()), mAdapter);
        mNodeTopicInfo.setItems(data);
        mListState.saveState(data, mNodeTopicInfo, mNodeInfo, mListState.getPage(),
                mRecyclerView.hasMore());
    }


    void onStarBtnClicked() {
        //star or unstar
        if (mNodeTopicInfo == null) {
            toast("请等待数据加载完成");
            return;
        }
        if (mNodeTopicInfo.hasStared()) {
            new ConfirmDialog.Builder(getActivity())
                    .title("取消收藏节点")
                    .msg("确定取消收藏节点吗？")
                    .positiveText(R.string.ok, dialog -> {
                        mStarBtn.startUpdate();
                        mPresenter.starNode(mNodeTopicInfo.getFavoriteLink());
                    })
                    .negativeText(R.string.cancel)
                    .build().show();
        } else {
            mPresenter.starNode(mNodeTopicInfo.getFavoriteLink());
        }
    }

    @Override
    public void afterStarNode() {
        toast("收藏成功");
        toggleStar(true);
        mNodeTopicInfo.updateStarStatus(true);
    }

    @Override
    public void afterUnStarNode() {
        toast("取消收藏成功");
        toggleStar(false);
        mNodeTopicInfo.updateStarStatus(false);
    }

    @Override
    public void afterIgnoreNode() {

    }

    @Override
    public void afterUnIgnoreNode() {

    }

    private void toggleStar(boolean isStared) {
        mLoveMenuItem.setIcon(isStared ?
                R.drawable.ic_star_selected : R.drawable.ic_star_normal);
        mLoveMenuItem.getIcon().setTint(Theme.getColor(R.attr.icon_tint_color, this));
        if (isStared) {
            mStarBtn.setStatus(FollowProgressBtn.FINISHED, "已收藏", R.drawable.progress_button_done_icon);
        } else {
            mStarBtn.setStatus(FollowProgressBtn.NORMAL, "收藏", R.drawable.progress_button_follow_normal_icon);
        }
    }

    @Override
    public void onItemClick(View view, ViewHolder holder, int position) {
        NodeTopicInfo.Item item = mAdapter.getItem(position);
        if (item == null) {
            return;
        }
        TopicBasicInfo basicInfo = new TopicBasicInfo.Builder(item.getTitle(), item.getAvatar())
                .commentNum(item.getCommentNum())
                .author(item.getUserName())
                .tag(mNodeInfo == null ? "" : mNodeInfo.getTitle())
                .tagLink(mNodeInfo == null ? "" : mNodeInfo.getUrl())
                .build();
        TopicActivity.open(mAdapter.getDatas().get(position).getTopicLink(), this, holder.getView(R.id.avatar_img), basicInfo);
    }

    @Override
    public void onLoadMore(int willLoadPage) {
        mPresenter.loadData(willLoadPage);
    }

    @Override
    public void onLoadMoreFailed() {
        if (mRecyclerView != null) {
            mRecyclerView.setLoadMoreFailed();
        }
    }

    @Override
    protected void onPause() {
        ListScrollStateHelper.saveNow(mLayoutManager, mListState);
        super.onPause();
    }

    @Override
    public boolean isAppBarExpanded() {
        return mAppBarOffset == 0;
    }

    @Override
    public boolean isAppBarIdle() {
        return mAppBarIdle;
    }
}
