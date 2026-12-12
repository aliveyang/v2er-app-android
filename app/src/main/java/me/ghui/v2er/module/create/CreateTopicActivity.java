package me.ghui.v2er.module.create;

import android.content.Intent;
import android.text.Editable;
import android.text.TextWatcher;
import com.google.android.material.textfield.TextInputLayout;
import androidx.appcompat.widget.Toolbar;
import android.view.MenuItem;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import me.ghui.v2er.module.imgur.ImageUploadHelper;
import io.reactivex.Observable;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.ActNewTopicBinding;
import me.ghui.v2er.injector.component.DaggerCreateTopicComponnet;
import me.ghui.v2er.injector.module.CreateTopicModule;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.bean.BaseInfo;
import me.ghui.v2er.network.bean.CreateTopicPageInfo;
import me.ghui.v2er.network.bean.NewUserBannedCreateInfo;
import me.ghui.v2er.network.bean.NodesInfo;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.util.DraftStore;
import me.ghui.v2er.util.WebUtils;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.widget.dialog.ConfirmDialog;

/**
 * Created by ghui on 04/06/2017.
 */

public class CreateTopicActivity extends BaseActivity<CreateTopicContract.IPresenter> implements CreateTopicContract.IView,
        Toolbar.OnMenuItemClickListener, NodeSelectFragment.OnSelectedListener {
    TextInputLayout mTitleTextInputLayout;
    EditText mTitleEt;
    EditText mContentEt;
    View mNodeWrappter;
    TextView mNodeTv;
    ImageButton mUploadImageBtn;
    private ActNewTopicBinding mBinding;
    private CreateTopicPageInfo mTopicPageInfo;
    private NodesInfo mNodesInfo;
    private NodesInfo.Node mSelectNode;
    private ImageUploadHelper mImageUploadHelper;

    private static final String KEY_TITLE = KEY("topic_title");
    private static final String KEY_CONTENT = KEY("topic_content");
    private static final String KEY_TOPIC_SELECT_NODE = KEY("topic_select_node");
    private static final String KEY_CREATE_TOPIC_INFO = KEY("create_topic_info");
    private static final String KEY_NODES_INFO = KEY("key_nodes_info");
    private static final String DRAFT_KEY = "create_topic";
    private boolean mSubmitting;
    private boolean mDraftCleared;
    private final Runnable mSaveDraftRunnable = () -> {
        if (!mDraftCleared) {
            DraftStore.save(this, DRAFT_KEY,
                    mTitleEt.getText().toString(), mContentEt.getText().toString());
        }
    };

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_new_topic;
    }

    @Override
    protected void bindViews() {
        mBinding = ActNewTopicBinding.bind(mContentRoot);
        mTitleTextInputLayout = mBinding.createTopicTitleLayout;
        mTitleEt = mBinding.createTopicTitleEt;
        mContentEt = mBinding.createTopicContentEt;
        mNodeWrappter = mBinding.createTopicNodeWrapper;
        mNodeTv = mBinding.createTopicNodeTv;
        mUploadImageBtn = mBinding.btnUploadImage;
        mUploadImageBtn.setOnClickListener(v -> onUploadImageClicked());
        mNodeWrappter.setOnClickListener(this::onNodeWrapperClicked);
    }

    @Override
    protected void startInject() {
        DaggerCreateTopicComponnet.builder().appComponent(getAppComponent())
                .createTopicModule(new CreateTopicModule(this))
                .build().inject(this);
    }

    @Override
    protected void init() {
        Intent intent = getIntent();
        mTitleEt.setText(intent.getStringExtra(KEY_TITLE));
        mContentEt.setText(intent.getStringExtra(KEY_CONTENT));
        if (mTitleEt.getText().length() == 0 && mContentEt.getText().length() == 0) {
            DraftStore.Draft draft = DraftStore.get(this, DRAFT_KEY);
            if (draft != null) {
                mTitleEt.setText(draft.title);
                mContentEt.setText(draft.content);
                toast("已恢复上次草稿");
            }
        }
        mSelectNode = IntentUtils.getSerializableExtra(
                intent, KEY_TOPIC_SELECT_NODE, NodesInfo.Node.class);
        if (mSelectNode != null) {
            mNodeTv.setText(mSelectNode.text);
        }
        mTopicPageInfo = IntentUtils.getSerializableExtra(
                intent, KEY_CREATE_TOPIC_INFO, CreateTopicPageInfo.class);
        mNodesInfo = IntentUtils.getSerializableExtra(
                intent, KEY_NODES_INFO, NodesInfo.class);
        mPresenter.restoreData(mTopicPageInfo, mNodesInfo);
        TextWatcher draftWatcher = new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                mTitleEt.removeCallbacks(mSaveDraftRunnable);
                mTitleEt.postDelayed(mSaveDraftRunnable, 800);
                refreshBackCallback();
            }
        };
        mTitleEt.addTextChangedListener(draftWatcher);
        mContentEt.addTextChangedListener(draftWatcher);

        // Initialize image upload helper
        mImageUploadHelper = new ImageUploadHelper(this, new ImageUploadHelper.OnUploadListener() {
            @Override
            public void onUploadStart() {
                showLoading();
                toast(R.string.uploading);
            }

            @Override
            public void onUploadSuccess(String imageLink) {
                hideLoading();
                insertImageLink(imageLink);
                toast(R.string.upload_success);
            }

            @Override
            public void onUploadFailed(String errorMsg) {
                hideLoading();
                toast(getString(R.string.upload_failed) + ": " + errorMsg);
            }
        });
    }

    void onUploadImageClicked() {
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
    protected void onDestroy() {
        mTitleEt.removeCallbacks(mSaveDraftRunnable);
        super.onDestroy();
        if (mImageUploadHelper != null) {
            mImageUploadHelper.onDestroy();
        }
    }

    private void insertImageLink(String imageLink) {
        int cursorPos = mContentEt.getSelectionStart();
        String currentText = mContentEt.getText().toString();
        cursorPos = Math.max(0, Math.min(cursorPos, currentText.length()));
        String prefix = (cursorPos == 0 || currentText.charAt(cursorPos - 1) == '\n') ? "" : "\n";
        String suffix = "\n";
        String newText = currentText.substring(0, cursorPos) + prefix + imageLink + suffix + currentText.substring(cursorPos);
        mContentEt.setText(newText);
        mContentEt.setSelection(cursorPos + prefix.length() + imageLink.length() + suffix.length());
    }

    @Override
    protected boolean supportSlideBack() {
        return false;
    }

    @Override
    protected void onPause() {
        if (!mDraftCleared) {
            DraftStore.save(this, DRAFT_KEY, mTitleEt.getText().toString(), mContentEt.getText().toString());
        }
        super.onPause();
    }


    @Override
    protected void autoLoad() {
        if (mTopicPageInfo == null) {
            mPresenter.start();
        }
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
        toolBar.inflateMenu(R.menu.post_topic_menu);//设置右上角的填充菜单
        toolBar.setOnMenuItemClickListener(this);
    }

    @Override
    public boolean onMenuItemClick(MenuItem menuItem) {
        switch (menuItem.getItemId()) {
            case R.id.action_create_topic:
                if (mSubmitting) return true;
                if (mTopicPageInfo == null) {
                    toast("页面参数加载中，请稍后...");
                    return false;
                }
                String title = mTitleEt.getText().toString();
                if (Check.isEmpty(title)) {
                    mTitleTextInputLayout.setError("请输入标题");
                    return false;
                }
                if (mSelectNode == null || Check.isEmpty(mSelectNode.id)) {
                    Toast.makeText(this, "请选择一个节点", Toast.LENGTH_SHORT).show();
                    return false;
                }
                String content = mContentEt.getText().toString();
                mSubmitting = true;
                mPresenter.sendPost(title, content, mSelectNode.id);
                return true;
        }
        return false;
    }

    void onNodeWrapperClicked(View view) {
        if (mTopicPageInfo == null) {
            toast("页面参数加载中，请稍后...");
            return;
        }
        view.setClickable(false);
        // TODO: 2019-12-28  NodesInfo
        NodeSelectFragment.newInstance(mPresenter.getNodes()).show(getFragmentManager(), null);
        view.setClickable(true);
    }

    @Override
    public void fillView(CreateTopicPageInfo topicPageInfo) {
        mTopicPageInfo = topicPageInfo;
    }


    @Override
    public void onPostSuccess(TopicInfo topicInfo) {
        mSubmitting = false;
        mDraftCleared = true;
        mTitleEt.removeCallbacks(mSaveDraftRunnable);
        DraftStore.clear(this, DRAFT_KEY);
        toast("创建成功");
        TopicActivity.open(topicInfo.getTopicLink(), this);
        finish();
    }

    @Override
    public void onPostFailure(CreateTopicPageInfo createTopicPageInfo) {
        mSubmitting = false;
        fillView(createTopicPageInfo);
        CreateTopicPageInfo.Problem problem = createTopicPageInfo.getProblem();
        String msg = "";
        if (problem == null || problem.getTips() == null) {
            msg = "发贴失败";
        } else {
            for (String tip : problem.getTips()) {
                msg = msg + tip + "\n";
            }
        }
        new ConfirmDialog.Builder(getActivity())
                .title(problem == null ? "发贴失败" : problem.getTitle())
                .msg(msg)
                .positiveText(R.string.ok, null)
                .build().show();
    }

    @Override
    public void onSelected(NodesInfo.Node node) {
        mSelectNode = node;
        mNodeTv.setText(node.text);
    }

    @Override
    protected boolean handleBackPressed() {
        if (mTitleEt.getText().length() > 0 || mContentEt.getText().length() > 0) {
            new ConfirmDialog.Builder(this)
                    .title("退出编辑")
                    .msg("当前内容已自动保存为草稿，确定退出吗？")
                    .positiveText(R.string.ok, dialog -> finish())
                    .negativeText(R.string.cancel)
                    .build().show();
            return true;
        } else {
            return super.handleBackPressed();
        }
    }

    @Override
    protected boolean hasCustomBackHandling() {
        return mTitleEt != null && mContentEt != null
                && (mTitleEt.getText().length() > 0 || mContentEt.getText().length() > 0);
    }

    @Override
    public void handleError(GeneralError generalError) {
//        super.handleError(generalError);
        mSubmitting = false;
        if (generalError == null) {
            hideLoading();
            toast("发帖失败，请稍后重试");
            return;
        }
        String response = generalError.getResponse();
        if (Check.notEmpty(response)) {
            Observable.just(response)
                    .compose(rx(null))
                    .map(s -> {
                        // First, check if this is actually a successful topic creation
                        // (V2EX may return the topic page on success, which triggers error handler due to redirects)
                        TopicInfo topicInfo = APIService.fruit().fromHtml(s, TopicInfo.class);
                        if (isSuccessfulTopicResponse(topicInfo)) {
                            return topicInfo;
                        }
                        // If not a valid topic, try parsing as error pages
                        BaseInfo resultInfo = APIService.fruit().fromHtml(s, CreateTopicPageInfo.class);
                        if (resultInfo == null || !resultInfo.isValid()) {
                            resultInfo = APIService.fruit().fromHtml(s, NewUserBannedCreateInfo.class);
                        }
                        return resultInfo;
                    })
                    .subscribe(new GeneralConsumer<BaseInfo>() {
                        @Override
                        public void onError(Throwable e) {
                            hideLoading();
                            super.onError(e);
                        }

                        @Override
                        public void onConsume(BaseInfo baseInfo) {
                            if (baseInfo instanceof TopicInfo) {
                                // Actually a success! Treat it as such
                                onPostSuccess((TopicInfo) baseInfo);
                            } else if (baseInfo instanceof CreateTopicPageInfo) {
                                onPostFailure((CreateTopicPageInfo) baseInfo);
                            } else if (baseInfo instanceof NewUserBannedCreateInfo) {
                                onBannedCreateTopic((NewUserBannedCreateInfo) baseInfo);
                            } else {
                                hideLoading();
                                toast("发帖失败，请稍后重试");
                            }
                        }
                    });
        } else {
            hideLoading();
            toast(generalError.getMessage());
        }
    }

    private void onBannedCreateTopic(NewUserBannedCreateInfo bannedCreateInfo) {
        mSubmitting = false;
        new ConfirmDialog.Builder(this)
                .title(bannedCreateInfo.getTitle())
                .msg(bannedCreateInfo.getErrorInfo())
                .cancelable(false)
                .negativeText(R.string.cancel, dialog -> CreateTopicActivity.this.finish())
                .positiveText("去了解", dialog -> {
                    WebUtils.openWap(getString(R.string.official_v2ex_about_website), getActivity());
                    CreateTopicActivity.this.finish();
                }).build().show();
    }

    private boolean isSuccessfulTopicResponse(TopicInfo topicInfo) {
        if (topicInfo == null || !topicInfo.isValid()) {
            return false;
        }
        TopicInfo.Problem problem = topicInfo.getProblem();
        return (problem == null || problem.isEmpty()) && Check.notEmpty(topicInfo.getTopicLink());
    }

}
