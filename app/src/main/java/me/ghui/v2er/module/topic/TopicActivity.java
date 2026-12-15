package me.ghui.v2er.module.topic;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.SharedElementCallback;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.widget.ImageButton;
import java.util.Collections;
import androidx.annotation.Nullable;
import me.ghui.v2er.module.imgur.ImageUploadHelper;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import androidx.coordinatorlayout.widget.CoordinatorLayout;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.lifecycle.ViewModelProvider;
import android.text.Editable;
import android.text.Html;
import android.text.TextWatcher;
import android.transition.Transition;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewAnimationUtils;
import android.view.ViewGroup;
import android.view.animation.AnimationUtils;
import android.widget.EditText;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.inject.Inject;

import me.ghui.v2er.util.Check;
import me.ghui.v2er.bus.Bus;
import me.ghui.v2er.bus.event.TopicStatusChangedEvent;
import me.ghui.v2er.util.DraftStore;
import me.ghui.v2er.util.Theme;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.ActTopicInfoPageBinding;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.general.Pref;
import me.ghui.v2er.general.ShareElementTransitionCallBack;
import me.ghui.v2er.general.ShareManager;
import me.ghui.v2er.general.Vtml;
import me.ghui.v2er.injector.component.DaggerTopicComponent;
import me.ghui.v2er.injector.module.TopicModule;
import me.ghui.v2er.module.append.AppendTopicActivity;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.ListScrollStateHelper;
import me.ghui.v2er.module.user.UserHomeActivity;
import me.ghui.v2er.network.bean.TopicBasicInfo;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.ScaleUtils;
import me.ghui.v2er.util.UriUtils;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.Utils;
import me.ghui.v2er.util.AppUtils;
import me.ghui.v2er.util.ClipboardUtils;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.util.StringUtils;
import me.ghui.v2er.util.WebUtils;
import me.ghui.v2er.util.Voast;
import me.ghui.v2er.widget.BaseRecyclerView;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.widget.KeyboardDetectorRelativeLayout;
import me.ghui.v2er.widget.LoadMoreRecyclerView;
import me.ghui.v2er.widget.MentionedReplySheetDialog;
import me.ghui.v2er.widget.dialog.ConfirmDialog;

import static android.view.View.VISIBLE;


/**
 * Created by ghui on 04/05/2017.
 */

public class TopicActivity extends BaseActivity<TopicContract.IPresenter> implements TopicContract.IView,
        LoadMoreRecyclerView.OnLoadMoreListener, KeyboardDetectorRelativeLayout.IKeyboardChanged, TopicReplyItemDelegate.OnMemberClickListener, HtmlView.OnHtmlRenderListener, TopicReplySortHeaderDelegate.OnSortTypeChangeListener {
    public static final String TOPIC_ID_KEY = KEY("topic_id_key");
    private static final String TOPIC_BASIC_INFO = KEY("TOPIC_BASIC_INFO");
    private static final String TOPIC_AUTO_SCROLL_REPLY = KEY("TOPIC_AUTO_SCROLL_REPLY");

    public boolean isNeedAutoScroll = true;
    LoadMoreRecyclerView mLoadMoreRecyclerView;
    KeyboardDetectorRelativeLayout mReplyWrapper;
    ViewGroup mReplyInnerWrapper;
    ViewGroup mReplyLayout;
    EditText mReplyEt;
    FloatingActionButton mReplyFabBtn;
    BaseRecyclerView mReplierRecyView;
    ImageButton mReplyUploadImageBtn;
    private ActTopicInfoPageBinding mBinding;
    private TopicViewModel mViewModel;
    @Inject
    LoadMoreRecyclerView.Adapter<TopicInfo.Item> mAdapter;
    @Inject
    TopicContentItemDelegate mContentItemDelegate;
    private ImageUploadHelper mImageUploadHelper;
    @Inject
    TopicModule.TopicAtAdapter mReplierAdapter;
    private LinearLayoutManager mLinearLayoutManager;
    private LinearLayoutManager mMentionedLinearLayoutManager;
    private String mTopicId;
    private TopicBasicInfo mTopicBasicInfo;
    private String mAutoScrollReply;
    private TopicInfo mTopicInfo;
    private boolean mTopicLoaded;
    private MenuItem mLoveMenuItem;
    private MenuItem mThxMenuItem;
    private MenuItem mReportMenuItem;
    private MenuItem mAppendItem;
    private MenuItem mFadeItem;
    private MenuItem mStickyItem;
    private BottomSheetDialog mMenuSheetDialog;
    private OnBottomDialogItemClickListener mBottomSheetDialogItemClickListener;
    private List<TopicInfo.Item> repliersInfo;
    private boolean mNeedWaitForTransitionEnd = true;
    private int mPendingTopicPage;
    private final Runnable mTransitionTimeout = this::releaseTransitionWait;
    private boolean mIsReturning;
    private final SharedElementCallback mCallback = new SharedElementCallback() {
        @Override
        public void onMapSharedElements(List<String> names, Map<String, View> sharedElements) {
            if (mIsReturning) {
                if (mLoadMoreRecyclerView.computeVerticalScrollOffset() > getResources().getDimension(R.dimen.common_padding_size)) {
                    names.clear();
                    sharedElements.clear();
                }
            }
        }
    };
    private boolean mIsHideReplyBtn;
    private boolean mIsLogin = UserUtils.isLogin();
    private boolean mIsScanInOrder = !Pref.readBool(R.string.pref_key_is_scan_in_reverse, false);
    private TopicInfo.ReplySortType mReplySortType = TopicInfo.ReplySortType.BY_TIME;
    private boolean mReplySubmitting;
    private boolean mTopicFresh;
    private boolean mTopicErrorShown;
    private boolean mPendingTopicFresh = true;
    private long mTopicGeneration = -1;
    private boolean mReplaceOnNextFill;
    private boolean mPendingGenerationReload;
    private boolean mScrollToReplyAfterFill;
    private boolean mReplyDraftCleared;
    private final Runnable mSaveReplyDraftRunnable = () -> {
        if (!mReplyDraftCleared && mReplyEt != null) {
            DraftStore.save(this, replyDraftKey(), null, mReplyEt.getText().toString());
        }
    };

    /**
     * @param topicId
     * @param context
     * @param sourceView     shareElement view
     * @param topicBasicInfo pre show info
     * @param scrollToReply  auto to scrollTo the reply item
     */
    public static void openById(String topicId, Context context, View sourceView, TopicBasicInfo topicBasicInfo, String scrollToReply) {
        if (sourceView == null || topicBasicInfo == null) {
            topicBasicInfo = null;
            sourceView = null;
        }

        boolean scanInOrder = !Pref.readBool(R.string.pref_key_is_scan_in_reverse, false);
        TopicPrefetcher.prefetch(topicId, TopicPageResolver.firstPage(scanInOrder));
        Navigator.from(context)
                .to(TopicActivity.class)
                .putExtra(TopicActivity.TOPIC_ID_KEY, topicId)
                .putExtra(TOPIC_BASIC_INFO, topicBasicInfo)
                .putExtra(TOPIC_AUTO_SCROLL_REPLY, scrollToReply)
                .shareElement(sourceView)
                .start();
    }

    public static void openById(String topicId, Context context, View sourceView, TopicBasicInfo topicBasicInfo) {
        openById(topicId, context, sourceView, topicBasicInfo, null);
    }

    public static void open(String link, Context context) {
        open(link, context, null, null);
    }

    public static void open(String link, Context context, View sourceView, TopicBasicInfo topicBasicInfo) {
        openById(UriUtils.getLastSegment(link), context, sourceView, topicBasicInfo, null);
    }

    public static void openWithAutoScroll(String link, Context context, String autoScrollReply) {
        openById(UriUtils.getLastSegment(link), context, null, null, autoScrollReply);
    }

    @Override
    protected void autoLoad() {
        if (mViewModel != null && mViewModel.hasCachedState()) {
            if (mViewModel.getCachedGeneration() != TopicCache.generation()) {
                reloadForGenerationChange();
                return;
            }
            renderCachedState();
            if (!mTopicFresh) {
                int page = mViewModel.getCachedPage() > 0
                        ? mViewModel.getCachedPage()
                        : TopicPageResolver.firstPage(mIsScanInOrder);
                mPresenter.loadData(mTopicId, page);
            }
            return;
        }
        if (mTopicInfo == null) {
            if (mViewModel != null && mViewModel.getPage() > 0) {
                mViewModel.clearScrollState();
            }
            super.autoLoad();
            showLoading();
        }
    }

    private void renderCachedState() {
        mTopicInfo = mViewModel.getCachedInfo();
        mTopicLoaded = mTopicInfo != null;
        mReplaceOnNextFill = false;
        mScrollToReplyAfterFill = false;
        isNeedAutoScroll = false;
        mAdapter.setData(mViewModel.getCachedItems(), false);
        mLoadMoreRecyclerView.setWillLoadPage(mViewModel.getCachedPage());
        long savedGeneration = mViewModel.getCachedGeneration();
        mTopicFresh = mViewModel.getCachedFresh()
                && savedGeneration == TopicCache.generation();
        mTopicGeneration = TopicCache.generation();
        mPresenter.restoreState(mTopicInfo, mTopicFresh);
        applyTopicState(mTopicInfo, mViewModel.getCachedPage(),
                mViewModel.getCachedHasMore());
        hideLoading();
        restoreScrollPosition();
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_topic_info_page;
    }

    @Override
    protected void bindViews() {
        mBinding = ActTopicInfoPageBinding.bind(mContentRoot);
        mLoadMoreRecyclerView = mContentRoot.findViewById(R.id.base_recyclerview);
        mReplyWrapper = mBinding.topicReplyWrapper;
        mReplyInnerWrapper = mBinding.topicInnerReplyWrapper;
        mReplyLayout = mBinding.innerReplyWrapperContent;
        mReplyEt = mBinding.topicReplyEt;
        mReplyFabBtn = mBinding.replyFabBtn;
        mReplierRecyView = mBinding.repliersRecyclerview;
        mReplyUploadImageBtn = mBinding.replyUploadImageBtn;
        mReplyUploadImageBtn.setOnClickListener(v -> onReplyUploadImageClicked());
        mReplyFabBtn.setOnClickListener(v -> onNewReplyFlbClicked(mReplyFabBtn));
        mBinding.replySendBtn.setOnClickListener(v -> onPostBtnClicked());
    }

    @Override
    protected void startInject() {
        DaggerTopicComponent.builder()
                .appComponent(getAppComponent())
                .topicModule(new TopicModule(this))
                .build().inject(this);
    }

    @Override
    protected void parseExtras(Intent intent) {
        mTopicId = intent.getStringExtra(TOPIC_ID_KEY);
        mTopicBasicInfo = (TopicBasicInfo) intent.getSerializableExtra(TOPIC_BASIC_INFO);
        mAutoScrollReply = intent.getStringExtra(TOPIC_AUTO_SCROLL_REPLY);
        isNeedAutoScroll = Check.notEmpty(mAutoScrollReply);
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
        mToolbar.inflateMenu(R.menu.topic_info_toolbar_menu);
        Menu menu = mToolbar.getMenu();
        mLoveMenuItem = menu.findItem(R.id.action_star);
        mThxMenuItem = menu.findItem(R.id.action_thx);
        mAppendItem = menu.findItem(R.id.action_append);
        mFadeItem = menu.findItem(R.id.action_fade);
        mStickyItem = menu.findItem(R.id.action_sticky);
        mReportMenuItem = menu.findItem(R.id.action_report);
        MenuItem replyMenuItem = menu.findItem(R.id.action_reply);
        mIsHideReplyBtn = Pref.readBool(R.string.pref_key_hide_reply_btn);
        replyMenuItem.setVisible(mIsHideReplyBtn);
        MenuItem scanOrderMenuItem = menu.findItem(R.id.action_scan_order);
        scanOrderMenuItem.setTitle(mIsScanInOrder ? "顺序浏览" : "逆序浏览");
        mToolbar.setOnMenuItemClickListener(item -> {
            if (mTopicInfo == null) {
                if (item.getItemId() == R.id.action_open_in_browser) {
                    String topicLink = WebUtils.topicLinkById(mTopicId);
                    IntentUtils.openInBrowser(topicLink, this);
                } else {
                    toast("请等到加载完成");
                }
                return true;
            }
            TopicInfo.HeaderInfo headerInfo = mTopicInfo.getHeaderInfo();

            switch (item.getItemId()) {
                case R.id.action_star:
                    if (headerInfo.hadStared()) {
                        mPresenter.unStarTopic(mTopicId, mTopicInfo.getOnce());
                    } else {
                        mPresenter.starTopic(mTopicId, mTopicInfo.getOnce());
                    }
                    break;
                case R.id.action_append:
                    AppendTopicActivity.open(mTopicId, TopicActivity.this);
                    break;
                case R.id.action_thx:
                    if (UserUtils.notLoginAndProcessToLogin(false, this)) return false;
                    if (mTopicInfo.getHeaderInfo().isSelf()) {
                        toast("自己不能感谢自己");
                        return false;
                    }
                    if (!headerInfo.canSendThanks()) {
                        toast("感谢发送失败，可能因为您刚注册不久");
                        return true;
                    }
                    if (!headerInfo.hadThanked()) {
                        mPresenter.thxCreator(mTopicId, getOnce());
                    } else {
                        toast(R.string.already_thx_cannot_return);
                        return true;
                    }
                    break;
                case R.id.action_block:
                    if (UserUtils.notLoginAndProcessToLogin(false, this)) return false;
                    new ConfirmDialog.Builder(getActivity())
                            .msg("确定忽略此主题吗？")
                            .positiveText(R.string.ok, dialog -> mPresenter.ignoreTopic(mTopicId, mTopicInfo.getOnce()))
                            .negativeText(R.string.cancel)
                            .build().show();
                    break;
                case R.id.action_report:
                    if (UserUtils.notLoginAndProcessToLogin(false, this)) return false;
                    new ConfirmDialog.Builder(getActivity())
                            .msg("确定要举报这个主题吗？")
                            .positiveText(R.string.ok, dialog -> mPresenter.reportTopic())
                            .negativeText(R.string.cancel)
                            .build().show();
                    break;
                case R.id.action_sticky:
                    if (UserUtils.notLoginAndProcessToLogin(false, this)) return false;
                    new ConfirmDialog.Builder(getActivity())
                            .msg("你确认要将此主题置顶 10 分钟？该操作价格为 200 铜币。")
                            .positiveText(R.string.ok, dialog -> mPresenter.stickyTopic())
                            .negativeText(R.string.cancel)
                            .build().show();
                    break;
                case R.id.action_fade:
                    if (UserUtils.notLoginAndProcessToLogin(false, this)) return false;
                    new ConfirmDialog.Builder(getActivity())
                            .msg("你确认要将此主题下沉 1 天？")
                            .positiveText(R.string.ok, dialog -> mPresenter.fadeTopic())
                            .negativeText(R.string.cancel)
                            .build().show();
                    break;
                case R.id.action_share:
                    ShareManager.ShareData shareData = new ShareManager.ShareData.Builder(headerInfo.getTitle())
                            .content(Vtml.fromHtml(mTopicInfo.getContentInfo().getFormattedHtml()).toString())
                            .link(UriUtils.topicLink(mTopicId))
                            .img(headerInfo.getAvatar())
                            .build();
                    ShareManager shareManager = new ShareManager(shareData, this);
                    shareManager.showShareDialog();
                    break;
                case R.id.action_open_in_browser:
//                    Utils.copyToClipboard(this, mTopicInfo.getTopicLink());
//                    toast("链接已拷贝成功");
                    IntentUtils.openInBrowser(mTopicInfo.getTopicLink(), this);
                    break;
                case R.id.action_reply:
                    animateEditInnerWrapper(true);
                    break;
                case R.id.action_scan_order:
                    // reload
                    mIsScanInOrder = !mIsScanInOrder;
                    scanOrderMenuItem.setTitle(mIsScanInOrder ? "顺序浏览" : "逆序浏览");
                    Pref.saveBool(R.string.pref_key_is_scan_in_reverse, !mIsScanInOrder);
                    mLoadMoreRecyclerView.setLoadOrder(mIsScanInOrder);
                    // 重新加载
                    loadFromStart();
                    showLoading();
                    break;
            }
            return true;
        });
    }


    @Override
    protected boolean supportShareElement() {
        return mTopicBasicInfo != null && Check.notEmpty(mTopicBasicInfo.getAvatar());
    }

    private void shareElementAnimation() {
        mNeedWaitForTransitionEnd = supportShareElement();
        final Transition transition = getWindow().getSharedElementEnterTransition();
        if (transition == null) {
            mNeedWaitForTransitionEnd = false;
            return;
        }
        transition.addListener(new ShareElementTransitionCallBack() {
            @Override
            public void onTransitionStart(Transition transition) {
                if (mIsReturning) {
//                    mReplyFabBtn.setVisibility(View.GONE);
                    mReplyFabBtn.hide();
                }
            }

            @Override
            public void onTransitionEnd(Transition transition) {
                releaseTransitionWait();
            }

            @Override
            public void onTransitionCancel(Transition transition) {
                releaseTransitionWait();
            }
        });
        getWindow().getDecorView().postDelayed(mTransitionTimeout, 450);
    }

    private void releaseTransitionWait() {
        if (!mNeedWaitForTransitionEnd) {
            return;
        }
        mNeedWaitForTransitionEnd = false;
        getWindow().getDecorView().removeCallbacks(mTransitionTimeout);
        if (mTopicInfo != null && mPendingTopicPage > 0
                && !mTopicErrorShown && !isFinishing() && !isDestroyed()) {
            fillView(mTopicInfo, mPendingTopicPage, mPendingTopicFresh);
        }
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            mNeedWaitForTransitionEnd = false;
        }
    }

    @Override
    protected void init() {
        mViewModel = new ViewModelProvider(this).get(TopicViewModel.class);
        mViewModel.prepareRestore();
        mReplySortType = mViewModel.getReplySortType();
        if (mReplyEt.getText().length() == 0) {
            DraftStore.Draft draft = DraftStore.get(this, replyDraftKey());
            if (draft != null && Check.notEmpty(draft.content)) {
                mReplyEt.setText(draft.content);
                mReplyEt.setSelection(mReplyEt.getText().length());
            }
        }
        setEnterSharedElementCallback(mCallback);
        setFirstLoadingDelay(300);
        shareElementAnimation();
//        mReplyFabBtn.setVisibility(!mIsLogin || mIsHideReplyBtn ? View.GONE : VISIBLE);
        if (!mIsLogin || mIsHideReplyBtn) {
            mReplyFabBtn.hide();
        } else mReplyFabBtn.show();
        CoordinatorLayout.LayoutParams layoutParams = (CoordinatorLayout.LayoutParams) mReplyFabBtn.getLayoutParams();
        layoutParams.bottomMargin = ScaleUtils.dp(20);
        mReplyWrapper.addKeyboardStateChangedListener(this);
        mLinearLayoutManager = new LinearLayoutManager(getContext());
        mLoadMoreRecyclerView.setLoadOrder(mIsScanInOrder);
        mLoadMoreRecyclerView.setTransitionGroup(true);
        mLoadMoreRecyclerView.setLayoutManager(mLinearLayoutManager);
        mLoadMoreRecyclerView.setAdapter(mAdapter);
        mLoadMoreRecyclerView.setOnLoadMoreListener(this);
        mLoadMoreRecyclerView.addOnScrollListener(
                ListScrollStateHelper.saver(mLinearLayoutManager, mViewModel));
        mLoadMoreRecyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                int pos = mLinearLayoutManager.findFirstVisibleItemPosition();
                if (pos == 0) {
                    //title 可见
                    mToolbar.setSubtitle(null);
                } else {
                    //title 不可见
                    if (mTopicInfo != null && mTopicInfo.getHeaderInfo() != null) {
                        mToolbar.setSubtitle(mTopicInfo.getHeaderInfo().getTitle());
                    }
                }
            }

            @Override
            public void onScrollStateChanged(RecyclerView recyclerView, int newState) {
                // Layer type switching removed to prevent font style changes during scrolling
                // The constant switching between LAYER_TYPE_HARDWARE and LAYER_TYPE_SOFTWARE
                // was causing font rendering inconsistencies in WebView content
            }
        });

        if (mTopicBasicInfo != null) {
            List<TopicInfo.Item> data = new ArrayList<>();
            data.add(TopicInfo.HeaderInfo.build(mTopicBasicInfo));
            data.add(TopicSkeletonItem.INSTANCE);
            mAdapter.setData(data);
            post(() -> scheduleStartPostponedTransition($(R.id.topic_header_title_tv)));
        }
        mMentionedLinearLayoutManager = new LinearLayoutManager(this);
        mReplierRecyView.setLayoutManager(mMentionedLinearLayoutManager);
        mReplierRecyView.setAdapter(mReplierAdapter);
        mReplierAdapter.setOnItemClickListener((view, holder, position) -> {
            //do fill @username
            String selectUsername = mReplierAdapter.getItem(position).getUserName();
            String inputStr = mReplyEt.getText().toString();
            int cursorPos = mReplyEt.getSelectionStart();
            if (cursorPos < 0) {
                cursorPos = inputStr.length();
            }
            String[] cuttedStrs = StringUtils.cutString(inputStr, cursorPos);
            if (cuttedStrs == null) return;
            if (Check.isEmpty(cuttedStrs[1])) {
                //后面无文字，append
                StringBuilder inputTextBuilder = new StringBuilder(inputStr);
                int lastIndexOfAt = inputTextBuilder.lastIndexOf("@");
                if (lastIndexOfAt > 0 && inputTextBuilder.charAt(lastIndexOfAt - 1) != ' ') {
                    inputTextBuilder.insert(lastIndexOfAt, ' ');
                }
                lastIndexOfAt = inputTextBuilder.lastIndexOf("@");
                if (lastIndexOfAt < 0) return;
                inputTextBuilder.replace(lastIndexOfAt + 1, inputTextBuilder.length(), selectUsername + " ");
                mReplyEt.setText(inputTextBuilder);
                mReplyEt.setSelection(inputTextBuilder.length());
            } else {
                //后面有文字，insert
                int lastIndexOfAt = cuttedStrs[0].lastIndexOf("@");
                if (lastIndexOfAt < 0) return;
                StringBuilder result = new StringBuilder(cuttedStrs[0].substring(0, lastIndexOfAt));
                String appendStr = " @" + selectUsername;
                result.append(appendStr + " " + cuttedStrs[1]);
                mReplyEt.setText(result);
                mReplyEt.setSelection(lastIndexOfAt + appendStr.length() + 1);
            }
            mReplierRecyView.setVisibility(View.GONE);
        });
        mReplyEt.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                mReplyEt.removeCallbacks(mSaveReplyDraftRunnable);
                mReplyEt.postDelayed(mSaveReplyDraftRunnable, 800);
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                CharSequence changedText = s.subSequence(start, start + count);
                L.d("text: onTextChanged: " + changedText);
                if ("@".equals(changedText.toString())) {
                    if (repliersInfo == null || mAdapter.getContentItemCount() <= 0) {
                        return;
                    }
                    int startIndex = mLinearLayoutManager.findFirstVisibleItemPosition();
                    int endIndex = mLinearLayoutManager.findLastVisibleItemPosition() + 2;
                    endIndex = Math.min(endIndex, mAdapter.getContentItemCount() - 1);
                    if (startIndex < 0) {
                        startIndex = 0;
                    }
                    if (endIndex < startIndex) {
                        return;
                    }
                    List<String> hintNames = new ArrayList<>(endIndex - startIndex + 1);
                    List<TopicInfo.Item> items = mAdapter.getDatas();
                    if (items == null || endIndex >= items.size()) {
                        return;
                    }
                    for (int i = endIndex; i >= startIndex; i--) {
                        hintNames.add(items.get(i).getUserName());
                    }
                    for (String name : hintNames) {
                        for (int i = 0; i < repliersInfo.size(); i++) {
                            TopicInfo.Item item = repliersInfo.get(i);
                            if (item.getUserName().equals(name)) {
                                repliersInfo.remove(item);
                                repliersInfo.add(0, item);
                            }
                        }
                    }
                    mReplierRecyView.setVisibility(VISIBLE);
                }
                if (mReplierRecyView.getVisibility() != VISIBLE) return;
                String inputStr = mReplyEt.getText().toString();
                int cursorPos = mReplyEt.getSelectionStart();
                if (cursorPos < 0) {
                    cursorPos = inputStr.length();
                }
                int lastIndexOfat = 0;
                for (int i = cursorPos - 1; i >= 0; i--) {
                    if (inputStr.charAt(i) == '@') {
                        lastIndexOfat = i;
                        break;
                    }
                }
                L.e("lastIndexOfAt: " + lastIndexOfat);
                String text = inputStr.substring(lastIndexOfat, cursorPos);
                onInputQueryTextChanged(text);
            }
        });

        // Initialize image upload helper
        mImageUploadHelper = new ImageUploadHelper(this, new ImageUploadHelper.OnUploadListener() {
            @Override
            public void onUploadStart() {
                toast(R.string.uploading);
            }

            @Override
            public void onUploadSuccess(String imageLink) {
                insertImageLinkToReply(imageLink);
                toast(R.string.upload_success);
            }

            @Override
            public void onUploadFailed(String errorMsg) {
                toast(getString(R.string.upload_failed) + ": " + errorMsg);
            }
        });
    }

    void onReplyUploadImageClicked() {
        mImageUploadHelper.pickImage();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (mImageUploadHelper != null) {
            mImageUploadHelper.handleActivityResult(requestCode, resultCode, data);
        }
    }

    @Override
    protected void onPause() {
        ListScrollStateHelper.saveNow(mLinearLayoutManager, mViewModel);
        if (!mReplyDraftCleared) {
            DraftStore.save(this, replyDraftKey(), null, mReplyEt.getText().toString());
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (mPresenter != null
                && (mPendingGenerationReload
                || (mTopicInfo != null && mTopicGeneration != TopicCache.generation()))) {
            reloadForGenerationChange();
        }
    }

    private void reloadForGenerationChange() {
        int firstPage = TopicPageResolver.firstPage(mIsScanInOrder);
        mTopicInfo = null;
        mTopicLoaded = false;
        mTopicFresh = false;
        mTopicErrorShown = false;
        mPendingTopicPage = 0;
        mPendingTopicFresh = false;
        mReplaceOnNextFill = true;
        mScrollToReplyAfterFill = false;
        mPendingGenerationReload = true;
        mViewModel.clearCachedState();
        mViewModel.clearScrollState();
        mViewModel.setPage(firstPage);
        mAdapter.setData(null, false);
        mLoadMoreRecyclerView.setWillLoadPage(firstPage);
        mPresenter.restoreState(null, false);
        showLoading();
        mPresenter.loadData(mTopicId, firstPage);
    }

    private String replyDraftKey() {
        return "reply_" + (mTopicId == null ? "unknown" : mTopicId);
    }

    @Override
    protected void onDestroy() {
        getWindow().getDecorView().removeCallbacks(mTransitionTimeout);
        mReplyEt.removeCallbacks(mSaveReplyDraftRunnable);
        super.onDestroy();
        if (mImageUploadHelper != null) {
            mImageUploadHelper.onDestroy();
        }
        if (mContentItemDelegate != null) {
            mContentItemDelegate.destroy();
        }
    }

    private void insertImageLinkToReply(String imageLink) {
        int cursorPos = mReplyEt.getSelectionStart();
        String currentText = mReplyEt.getText().toString();
        cursorPos = Math.max(0, Math.min(cursorPos, currentText.length()));
        String prefix = (cursorPos == 0 || currentText.length() == 0 || currentText.charAt(cursorPos - 1) == '\n') ? "" : "\n";
        String suffix = "\n";
        String newText = currentText.substring(0, cursorPos) + prefix + imageLink + suffix + currentText.substring(cursorPos);
        mReplyEt.setText(newText);
        mReplyEt.setSelection(cursorPos + prefix.length() + imageLink.length() + suffix.length());
    }

    private void onInputQueryTextChanged(String query) {
        L.d("1Query: " + query);
        if (Check.isEmpty(query)) {
            mReplierRecyView.setVisibility(View.GONE);
            return;
        }
        if (Check.notEmpty(query) && query.startsWith("@")) {
            query = query.substring(1);
        }
        L.d("2Query: " + query);
        mReplierAdapter.getFilter().filter(query);
    }

    /**
     * 下拉刷新，重新加载页面
     */
    private void loadFromStart() {
        // TODO: 2019/4/17 逆序第一次加载完需要重置willLoadPage = totalPage -1
        int willLoadPage = mIsScanInOrder ? 1 : 999;
        mLoadMoreRecyclerView.setWillLoadPage(willLoadPage);
        mNeedWaitForTransitionEnd = false;
        mReplaceOnNextFill = true;
        mScrollToReplyAfterFill = false;
        mPresenter.loadData(mTopicId, willLoadPage);
    }


    @Override
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return () -> loadFromStart();
    }

    @Override
    public void onLoadMore(int willLoadPage) {
        mPresenter.loadMore(mTopicId, willLoadPage);
    }

    @Override
    public void onLoadMoreFailed() {
        if (mLoadMoreRecyclerView != null) {
            mLoadMoreRecyclerView.setLoadMoreFailed();
        }
    }

    @Override
    public boolean getScanOrder() {
        return mIsScanInOrder;
    }

    @Override
    public String getTopicId() {
        return mTopicId;
    }

    @Override
    public String getOnce() {
        if (mTopicInfo == null) return null;
        return mTopicInfo.getOnce();
    }

    @Override
    public void fillView(TopicInfo topicInfo, int page) {
        fillView(topicInfo, page, true);
    }

    @Override
    public void fillView(TopicInfo topicInfo, int page, boolean fresh) {
        fillViewInternal(topicInfo, page, fresh, false);
    }

    @Override
    public void fillCachedView(TopicInfo topicInfo, int page, long savedAtMillis) {
        fillViewInternal(topicInfo, page, false, false);
    }

    @Override
    public void fillMoreView(TopicInfo topicInfo, int page, boolean fresh) {
        fillViewInternal(topicInfo, page, fresh, true);
    }

    private void fillViewInternal(TopicInfo topicInfo, int page, boolean fresh,
                                  boolean loadMore) {
        long currentGeneration = TopicCache.generation();
        boolean generationChanged = mTopicGeneration >= 0
                && mTopicGeneration != currentGeneration;
        if (loadMore && generationChanged) {
            return;
        }
        boolean hadContent = mTopicLoaded
                && TopicRefreshMerger.hasDisplayedContent(mAdapter.getDatas());
        boolean manualReplace = !loadMore
                && (mReplaceOnNextFill || generationChanged);
        mTopicFresh = fresh;
        mTopicGeneration = currentGeneration;
        if (!loadMore) {
            mPendingGenerationReload = false;
        }
        mTopicErrorShown = false;
        mTopicInfo = topicInfo;
        mTopicLoaded = topicInfo != null;
        mPendingTopicPage = page;
        mPendingTopicFresh = fresh;
        if (mNeedWaitForTransitionEnd) return;
        if (topicInfo == null) {
            mAdapter.setData(null);
            mViewModel.clearCachedState();
            mReplaceOnNextFill = false;
            mScrollToReplyAfterFill = false;
            return;
        }
        hideStateView();
        // 对于逆序加载，页面第一次打开时不知道一共有多少页，自然也就不知道首先应该加载哪一页
        // 所以对于这种情况，默认要加载的页面为999，这样v2ex也会返回最后一页的内容，当内容返回
        // 后就可以拿到准确的总页面数，此时记得如果是逆序浏览要修正正确的willLoadPage
        if (page == 999) {
            // 纠正当前加载的真实页面
            page = topicInfo.getTotalPage();
            // 纠正当前加载的willLoadPage为正确值
            mLoadMoreRecyclerView.setWillLoadPage(page);
        }
        mViewModel.setPage(page);
        boolean hasMore = mIsScanInOrder ? page < mTopicInfo.getTotalPage() : page > 1;
        List<TopicInfo.Item> incoming = topicInfo.getItems(loadMore,
                mIsScanInOrder, mReplySortType);
        List<TopicInfo.Item> display;
        RenderAnchor anchor = null;
        if (loadMore) {
            display = incoming;
        } else {
            boolean replace = manualReplace || !hadContent;
            List<TopicInfo.Item> current = mAdapter.getDatas();
            if (replace) {
                display = incoming;
            } else {
                anchor = captureAnchor(current);
                display = TopicRefreshMerger.merge(current, incoming,
                        mIsScanInOrder, mReplySortType);
            }
            mReplaceOnNextFill = false;
        }
        mAdapter.setData(display, loadMore);
        applyTopicState(topicInfo, page, hasMore);
        mViewModel.saveState(mAdapter.getDatas(), topicInfo, page, hasMore, fresh,
                mTopicGeneration);
        if (!loadMore) {
            if (manualReplace) {
                int replyIndex = mScrollToReplyAfterFill
                        ? TopicRefreshMerger.indexOfNewestReply(display) : -1;
                mLoadMoreRecyclerView.scrollToPosition(
                        replyIndex >= 0 ? replyIndex : 0);
            } else if (anchor != null) {
                restoreAnchor(display, anchor);
            }
            mScrollToReplyAfterFill = false;
        }
        if (topicInfo.getContentInfo() != null && !topicInfo.getContentInfo().isValid()) {
            onRenderCompleted();
        }
        autoScroll();
        if (!manualReplace) {
            restoreScrollPosition();
        }
    }

    private void applyTopicState(TopicInfo topicInfo, int page, boolean hasMore) {
        mTopicInfo = topicInfo;
        mViewModel.setPage(page);
        // 内部会计算下一次的willLoadPage
        mLoadMoreRecyclerView.setHasMore(hasMore);
        TopicInfo.HeaderInfo headerInfo = topicInfo.getHeaderInfo();
        updateStarStatus(headerInfo.hadStared(), false);
        updateThxCreatorStatus(headerInfo.hadThanked(), false);
        updateReportMenuItem(topicInfo.hasReportPermission(), topicInfo.hasReported());
        boolean isSelf = headerInfo.isSelf();
        mAppendItem.setVisible(isSelf && headerInfo.canAppend());
        mFadeItem.setVisible(isSelf && topicInfo.canfade());
        mStickyItem.setVisible(isSelf && topicInfo.canSticky());
        if (!mIsHideReplyBtn && mIsLogin) {
//            mReplyFabBtn.setVisibility(VISIBLE);
            mReplyFabBtn.show();
        }
        fillAtList();
    }

    private void restoreScrollPosition() {
        if (isNeedAutoScroll || mViewModel == null) {
            return;
        }
        ListScrollStateHelper.restore(mLoadMoreRecyclerView, mLinearLayoutManager, mViewModel);
    }

    private RenderAnchor captureAnchor(List<TopicInfo.Item> items) {
        if (mLinearLayoutManager == null || items == null) {
            return null;
        }
        int position = mLinearLayoutManager.findFirstVisibleItemPosition();
        if (position < 0 || position >= items.size()) {
            return null;
        }
        View firstChild = mLinearLayoutManager.findViewByPosition(position);
        if (firstChild == null) {
            return null;
        }
        String nextKey = position + 1 < items.size()
                ? TopicRefreshMerger.itemKey(items.get(position + 1)) : null;
        return new RenderAnchor(TopicRefreshMerger.itemKey(items.get(position)),
                nextKey, firstChild.getTop());
    }

    private void restoreAnchor(List<TopicInfo.Item> items, RenderAnchor anchor) {
        if (mLinearLayoutManager == null || anchor == null) {
            return;
        }
        int index = TopicRefreshMerger.indexOfKey(items, anchor.itemKey);
        if (index < 0) {
            index = TopicRefreshMerger.indexOfKey(items, anchor.nextItemKey);
        }
        if (index >= 0) {
            mLinearLayoutManager.scrollToPositionWithOffset(index, anchor.offset);
        }
    }

    private void removeSkeletonItem() {
        List<TopicInfo.Item> data = mAdapter.getDatas();
        if (data == null) {
            return;
        }
        for (int i = 0; i < data.size(); i++) {
            if (data.get(i) instanceof TopicSkeletonItem) {
                data.remove(i);
                mAdapter.notifyItemRemoved(i);
                return;
            }
        }
    }

    private void autoScroll() {
        // TODO: 2019-08-11 向上滑动帖子调动
        if (!isNeedAutoScroll) return;
        List<TopicInfo.Reply> items = mTopicInfo.getReplies();
        if (Check.isEmpty(items)) return;
        int position = 0;
        for (int i = 0; i < items.size(); i++) {
            TopicInfo.Reply item = items.get(i);
            if (mAutoScrollReply.equals(item.getReplyContent())) {
                position = i;
                if (mTopicInfo.getContentInfo() != null
                        && mTopicInfo.getContentInfo().isValid()) {
                    position += 2;
                } else {
                    position += 1;
                }
                break;
            }
        }

        if (isNeedAutoScroll && position > 0) {
            isNeedAutoScroll = false;
            int finalPosition = position;
            delay(350, () -> {
                mLinearLayoutManager.scrollToPositionWithOffset(finalPosition, 0);
                post(() -> {
//                    if (mLinearLayoutManager.findFirstVisibleItemPosition() == finalPosition)
//                        return;
                    View itemView = mLinearLayoutManager.findViewByPosition(finalPosition);
                    if (itemView == null) {
                        Voast.debug("itemView is null");
                        return;
                    }
                    itemView.startAnimation(AnimationUtils.loadAnimation(TopicActivity.this, R.anim.item_shake));
                });
            });
        }
    }

    private void fillAtList() {
        List<TopicInfo.Item> datum = mAdapter.getDatas();
        if (datum == null || datum.isEmpty()) {
            mReplierAdapter.setData(null);
            repliersInfo = null;
            return;
        }
        if (repliersInfo == null) {
            repliersInfo = new ArrayList<>(Math.max(0, datum.size() - 1));
        } else {
            repliersInfo.clear();
        }

        for (TopicInfo.Item item : datum) {
            String name = item.getUserName();
            //do check...
            if (Check.notEmpty(name)) {
                boolean alreadyHas = false;
                for (TopicInfo.Item reply : repliersInfo) {
                    if (name.equals(reply.getUserName())) {
                        //already has the same username one , break
                        alreadyHas = true;
                        break;
                    }
                }
                if (!alreadyHas) {
                    repliersInfo.add(item);
                }
            }
        }
        mReplierAdapter.setData(repliersInfo);
    }

    @Override
    public List<TopicInfo.Item> topicReplyInfo() {
        return repliersInfo;
    }

    @Override
    public void finishAfterTransition() {
        mIsReturning = true;
        super.finishAfterTransition();
    }

    @Override
    protected boolean handleBackPressed() {
        if (mReplyWrapper.getVisibility() == View.VISIBLE) {
            animateEditInnerWrapper(false);
            return true;
        }
        return super.handleBackPressed();
    }

    @Override
    protected boolean hasCustomBackHandling() {
        return mReplyWrapper != null && mReplyWrapper.getVisibility() == View.VISIBLE;
    }

    @Override
    protected boolean hasContent() {
        return mTopicLoaded && super.hasContent();
    }

    void onNewReplyFlbClicked(FloatingActionButton button) {
        if (button != null) {
            button.hide();
        }
        animateEditInnerWrapper(true);
    }

    private int getRelativeY() {
        int[] loc = new int[2];
        mReplyInnerWrapper.getLocationOnScreen(loc);
        int wrapperY = loc[1];
        mReplyFabBtn.getLocationOnScreen(loc);
        int btnY = loc[1];
        int delta = btnY - wrapperY + mReplyFabBtn.getMeasuredHeight() / 2;
        return delta;
    }

    void animateEditInnerWrapper(boolean isShow) {
        if (mSlidrInterface != null) {
            if (isShow) mSlidrInterface.lock();
            else mSlidrInterface.unlock();
        }

        int cX = ScaleUtils.getScreenW() - mReplyFabBtn.getMeasuredWidth() / 2 - ScaleUtils.dp(16);
        int startRadius = ScaleUtils.dp(25);
        int endRadius = ScaleUtils.getScreenW();
        if (isShow) {//show edit wrapper
            mReplyFabBtn.hide();
            Animator animator = ViewAnimationUtils.createCircularReveal(mReplyInnerWrapper, cX, getRelativeY(), startRadius, endRadius);
            animator.setDuration(400);
            animator.setStartDelay(100);
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationStart(Animator animation) {
                    mReplyWrapper.setVisibility(View.VISIBLE);
                    refreshBackCallback();
                }
            });
            animator.start();
        } else {//hide wrapper
            if (mReplyWrapper.getVisibility() != View.VISIBLE) return;
            Animator animator = ViewAnimationUtils.createCircularReveal(mReplyInnerWrapper, cX, getRelativeY(), endRadius, startRadius);
            animator.setDuration(300);
            animator.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    mReplyWrapper.setVisibility(View.INVISIBLE);
                    if (!mIsHideReplyBtn && mIsLogin) mReplyFabBtn.show();
                    refreshBackCallback();
                }

                @Override
                public void onAnimationCancel(Animator animation) {
                    Voast.debug("TopicPage onAnimationCancel");
                    onAnimationEnd(animation);
                }
            });
            animator.start();
            mReplierRecyView.setVisibility(View.GONE);
        }
    }


    private void updateStarStatus(boolean isStared, boolean needUpdateData) {
        mLoveMenuItem.setIcon(isStared ?
                R.drawable.ic_star_selected : R.drawable.ic_star_normal);
        mLoveMenuItem.getIcon().setTint(Theme.getColor(R.attr.icon_tint_color, this));
        if (needUpdateData) {
            mTopicInfo.getHeaderInfo().updateStarStatus(isStared);
        }
    }

    private void updateThxCreatorStatus(boolean thxed, boolean needUpdateData) {
        mThxMenuItem.setTitle(thxed ? getString(R.string.thx_already_send) : getString(R.string.thx_str));
        if (needUpdateData) {
            mTopicInfo.getHeaderInfo().updateThxStatus(thxed);
        }
    }

    private void updateReportMenuItem(boolean hasReportPermission, boolean hasReported) {
        mReportMenuItem.setTitle(hasReported ? "已举报" : "举报");
        mReportMenuItem.setEnabled(!hasReported);
        mReportMenuItem.setVisible(hasReportPermission);
    }


    @Override
    public void afterStarTopic(TopicInfo topicInfo) {
        if (mTopicInfo == null) {
            toast("收藏遇到问题");
            return;
        }
        mTopicInfo.getHeaderInfo().setFavoriteLink(topicInfo.getHeaderInfo().getFavoriteLink());
        updateStarStatus(mTopicInfo.getHeaderInfo().hadStared(), true);
        Bus.post(new TopicStatusChangedEvent(mTopicId, true, false));
        toast("收藏成功");
    }

    @Override
    public void afterUnStarTopic(TopicInfo topicInfo) {
        mTopicInfo.getHeaderInfo().setFavoriteLink(topicInfo.getHeaderInfo().getFavoriteLink());
        updateStarStatus(mTopicInfo.getHeaderInfo().hadStared(), true);
        Bus.post(new TopicStatusChangedEvent(mTopicId, false, false));
        toast("取消收藏成功");
    }

    @Override
    public void afterThxCreator(boolean success) {
        if (success) {
            updateThxCreatorStatus(true, true);
            toast(R.string.thx_already_send);
        } else {
            toast(getString(R.string.send_thx_occured_error));
        }
    }

    @Override
    public void afterIgnoreTopic(boolean success) {
        if (success) {
            Bus.post(new TopicStatusChangedEvent(mTopicId, false, true));
            toast("主题已忽略");
            finish();
        } else {
            toast("忽略主题遇到问题");
        }
    }

    @Override
    public void afterIgnoreReply(int position) {
        toast("已忽略");
        List<TopicInfo.Item> datas = mAdapter.getDatas();
        if (datas == null || position < 0 || position >= datas.size()) {
            return;
        }
        datas.remove(position);
        mAdapter.notifyItemRemoved(position);
        mAdapter.notifyItemRangeChanged(position, mAdapter.getItemCount() - position);
        if (mTopicInfo != null) {
            int page = mViewModel.getPage();
            boolean hasMore = mIsScanInOrder ? page < mTopicInfo.getTotalPage() : page > 1;
            mViewModel.saveState(mAdapter.getDatas(), mTopicInfo, page, hasMore,
                    mTopicFresh, mTopicGeneration);
        }
    }

    @Override
    public void afterReportTopic(boolean success) {
        if (success) {
            toast("举报成功");
            finish();
        } else {
            toast("举报主题遇到问题");
        }
    }

    @Override
    public void afterReplyTopic(TopicInfo topicInfo) {
        mReplySubmitting = false;
        if (topicInfo.isValid()) {
            mReplyDraftCleared = true;
            mReplyEt.removeCallbacks(mSaveReplyDraftRunnable);
            DraftStore.clear(this, replyDraftKey());
            toast("回复成功");
            AppUtils.toggleKeyboard(false, mReplyEt);
            animateEditInnerWrapper(false);
            mReplaceOnNextFill = true;
            mScrollToReplyAfterFill = true;
            mLoadMoreRecyclerView.setWillLoadPage(topicInfo.getTotalPage());
            fillView(topicInfo, topicInfo.getTotalPage());
            mReplyEt.setText(null);
        } else {
            toast("回复失败");
        }
    }

    @Override
    public void handleError(GeneralError generalError) {
        mReplySubmitting = false;
        mTopicErrorShown = true;
        mReplaceOnNextFill = false;
        removeSkeletonItem();
        super.handleError(generalError);
    }

    @Override
    public void afterFadeTopic(boolean isSuccess) {
        toast(isSuccess ? "下沉成功" : "下沉失败");
    }

    @Override
    public void afterStickyTopic(boolean isSuccess) {
        toast(isSuccess ? "置顶10分钟成功" : "置顶失败");
    }


    void onPostBtnClicked() {
        if (mReplySubmitting) return;
        CharSequence text = mReplyEt.getText();
        if (Check.isEmpty(text)) {
            toast("回复不能为空");
            return;
        }
        if (mTopicInfo == null) {
            toast("页面加载失败");
            return;
        }
        mReplySubmitting = true;
        if (!mPresenter.replyTopic(mTopicId, mTopicInfo.toReplyMap(text.toString()))) {
            mReplySubmitting = false;
        }
    }

    public void onItemMoreMenuClick(int position) {
        if (mMenuSheetDialog == null) {
            mMenuSheetDialog = new BottomSheetDialog(getContext());
            mMenuSheetDialog.setContentView(R.layout.topic_reply_dialog_item);
            ViewGroup parentView = mMenuSheetDialog.findViewById(R.id.topic_reply_dialog_rootview);
            mBottomSheetDialogItemClickListener = new OnBottomDialogItemClickListener();
            for (int i = 0; i < parentView.getChildCount(); i++) {
                parentView.getChildAt(i).setOnClickListener(mBottomSheetDialogItemClickListener);
            }
        }
        mBottomSheetDialogItemClickListener.setPosition(position);
        mMenuSheetDialog.show();
    }

    @Override
    public void onKeyboardShown() {
        L.d("onKeyboardShown");
        mReplyLayout.setPadding(0, 0, 0, 0);
    }

    @Override
    public void onKeyboardHidden() {
        L.d("onKeyboardHidden");
    }

    @Override
    public void onRenderCompleted() {
        hideLoading();
    }

    @Override
    public void onSortTypeChanged(TopicInfo.ReplySortType sortType) {
        if (mReplySortType == sortType || mTopicInfo == null) {
            return;
        }
        mReplySortType = sortType;
        mViewModel.setReplySortType(sortType);
        List<TopicInfo.Item> current = mAdapter.getDatas();
        if (current == null || current.isEmpty()) {
            return;
        }
        List<TopicInfo.Item> sorted = new ArrayList<>(current);
        List<TopicInfo.Reply> replies = new ArrayList<>();
        for (TopicInfo.Item item : sorted) {
            if (item instanceof TopicInfo.Reply) {
                replies.add((TopicInfo.Reply) item);
            } else if (item instanceof TopicInfo.ReplySortHeader) {
                ((TopicInfo.ReplySortHeader) item).setSortType(sortType);
            }
        }
        if (sortType == TopicInfo.ReplySortType.BY_POPULARITY) {
            Collections.sort(replies, (first, second) -> {
                if (first.getLove() != second.getLove()) {
                    return second.getLove() - first.getLove();
                }
                return first.getFloorNumber() - second.getFloorNumber();
            });
        } else {
            Collections.sort(replies, (first, second) -> mIsScanInOrder
                    ? first.getFloorNumber() - second.getFloorNumber()
                    : second.getFloorNumber() - first.getFloorNumber());
        }
        int replyIndex = 0;
        for (int i = 0; i < sorted.size(); i++) {
            if (sorted.get(i) instanceof TopicInfo.Reply) {
                sorted.set(i, replies.get(replyIndex++));
            }
        }
        mAdapter.setData(sorted, false);
        mViewModel.saveState(mAdapter.getDatas(), mTopicInfo, mViewModel.getPage(),
                mIsScanInOrder ? mViewModel.getPage() < mTopicInfo.getTotalPage()
                        : mViewModel.getPage() > 1, mTopicFresh, mTopicGeneration);
    }

    @Override
    public void onMemberClick(String userName, int index) {
        List<TopicInfo.Item> datum = mAdapter.getDatas();
        List<TopicInfo.Reply> replies = new ArrayList<>();
        if (mIsScanInOrder) {
            for (int i = index - 1; i >= 0; i--) {
                TopicInfo.Item item = datum.get(i);
                if (item instanceof TopicInfo.Reply && item.getUserName().equals(userName)) {
                    replies.add((TopicInfo.Reply) item);
                }
            }
        } else {
            for (int i = index + 1; i < datum.size(); i++) {
                TopicInfo.Item item = datum.get(i);
                if (item instanceof TopicInfo.Reply && item.getUserName().equals(userName)) {
                    replies.add((TopicInfo.Reply) item);
                }
            }
        }
        if (Check.isEmpty(replies)) return;
        MentionedReplySheetDialog mentionedReplySheetDialog = new MentionedReplySheetDialog(this);
        mentionedReplySheetDialog.setData(replies, userName);
        mentionedReplySheetDialog.show();
    }

    private class OnBottomDialogItemClickListener implements View.OnClickListener {
        private TopicInfo.Reply item;
        private int position;

        public void setPosition(int position) {
            this.position = position;
            this.item = (TopicInfo.Reply) mAdapter.getItem(position);
        }

        @Override
        public void onClick(View v) {
            switch (v.getId()) {
                case R.id.reply_dialog_btn1:
                    //reply to the comment
                    if (UserUtils.notLoginAndProcessToLogin(false, getContext())) return;
                    animateEditInnerWrapper(true);
                    mReplyEt.setText(getString(R.string.reply_mention_format, item.getUserName()));
                    mReplyEt.setSelection(mReplyEt.getText().length());
                    AppUtils.toggleKeyboard(true, mReplyEt);
                    break;
                case R.id.reply_dialog_btn2:
                    //copy reply to clipboard
                    ClipboardUtils.copy(TopicActivity.this, Html.fromHtml(item.getReplyContent()).toString());
                    toast("拷贝成功");
                    break;
                case R.id.reply_dialog_btn3:
                    //ignore reply
                    if (UserUtils.notLoginAndProcessToLogin(false, getContext())) return;
                    new ConfirmDialog.Builder(getActivity())
                            .title("忽略回复")
                            .msg("确定不再显示来自@" + item.getUserName() + "的这条回复？")
                            .positiveText(R.string.ok, dialog -> mPresenter.ignoreReply(position, item.getReplyId(), mTopicInfo.getOnce()))
                            .negativeText(R.string.cancel)
                            .build().show();
                    break;
                case R.id.reply_dialog_btn4:
                    //homepage
                    UserHomeActivity.open(item.getUserName(), TopicActivity.this, null, item.getAvatar());
                    break;
            }
            mMenuSheetDialog.dismiss();
        }
    }

    private static final class RenderAnchor {
        final String itemKey;
        final String nextItemKey;
        final int offset;

        RenderAnchor(String itemKey, String nextItemKey, int offset) {
            this.itemKey = itemKey;
            this.nextItemKey = nextItemKey;
            this.offset = offset;
        }
    }
}
