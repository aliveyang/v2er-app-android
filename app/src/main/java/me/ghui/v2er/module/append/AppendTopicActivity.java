package me.ghui.v2er.module.append;

import android.content.Context;
import android.content.Intent;
import android.text.TextUtils;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.ImageButton;

import me.ghui.v2er.module.imgur.ImageUploadHelper;
import io.reactivex.Observable;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.ActAppendTopicBinding;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.injector.component.DaggerAppendTopicComponnet;
import me.ghui.v2er.injector.module.AppendTopicModule;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.topic.TopicActivity;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.bean.AppendTopicPageInfo;
import me.ghui.v2er.network.bean.BaseInfo;
import me.ghui.v2er.network.bean.TopicInfo;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.util.DraftStore;
import me.ghui.v2er.util.AppUtils;
import me.ghui.v2er.util.Voast;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.widget.dialog.ConfirmDialog;

public class AppendTopicActivity extends BaseActivity<AppendTopicContract.IPresenter> implements AppendTopicContract.IView {
    public static final String KEY_TOPIC_ID = KEY("topic_id_key");
    private static final String KEY_CONTENT = KEY("append_content");
    private String mTopicId;
    private AppendTopicPageInfo mPageInfo;
    private boolean mSubmitting;
    private boolean mDraftCleared;

    EditText mContentET;
    ImageButton mUploadImageBtn;
    private ActAppendTopicBinding mBinding;
    private ImageUploadHelper mImageUploadHelper;
    private final Runnable mSaveDraftRunnable = () -> {
        if (!mDraftCleared) {
            DraftStore.save(this, draftKey(), null, mContentET.getText().toString());
        }
    };


    public static void open(String topicId, Context context) {
        Navigator.from(context)
                .to(AppendTopicActivity.class)
                .putExtra(KEY_TOPIC_ID, topicId)
                .start();
    }

    @Override
    protected void parseExtras(Intent intent) {
        mTopicId = intent.getStringExtra(KEY_TOPIC_ID);
        mPresenter.setTopicId(mTopicId);
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_append_topic;
    }

    @Override
    protected void bindViews() {
        mBinding = ActAppendTopicBinding.bind(mContentRoot);
        mContentET = mBinding.appendTopicContentEt;
        mUploadImageBtn = mBinding.appendUploadImageBtn;
        mUploadImageBtn.setOnClickListener(v -> onUploadImageClicked());
    }

    @Override
    protected void startInject() {
        DaggerAppendTopicComponnet.builder().appComponent(getAppComponent())
                .appendTopicModule(new AppendTopicModule(this))
                .build().inject(this);
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
        //设置右上角的填充菜单
        toolBar.inflateMenu(R.menu.append_topic_menu);
        toolBar.setOnMenuItemClickListener(item -> {
            if (mSubmitting) return true;
            if (mPageInfo == null) {
                toast("页面参数加载中，请稍后...");
                return false;
            }
            String content = mContentET.getText().toString();
            if (Check.isEmpty(content)) {
                Voast.show("请输入附言内容");
                return false;
            }
            mSubmitting = true;
            mPresenter.sendAppend(content);
            return true;
        });
    }

    @Override
    protected boolean handleBackPressed() {
        if (!TextUtils.isEmpty(mContentET.getText().toString())) {
            DraftStore.save(this, draftKey(), null, mContentET.getText().toString());
            new ConfirmDialog.Builder(this)
                    .title("退出编辑")
                    .msg("当前附言已自动保存为草稿，确定退出吗？")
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
        return mContentET != null && !TextUtils.isEmpty(mContentET.getText().toString());
    }

    @Override
    protected void init() {
        Intent intent = getIntent();
        mContentET.setText(intent.getStringExtra(KEY_CONTENT));
        mTopicId = intent.getStringExtra(KEY_TOPIC_ID);
        if (mContentET.getText().length() == 0) {
            DraftStore.Draft draft = DraftStore.get(this, draftKey());
            if (draft != null && !Check.isEmpty(draft.content)) {
                mContentET.setText(draft.content);
                toast("已恢复上次草稿");
            }
        }
        mContentET.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                mContentET.removeCallbacks(mSaveDraftRunnable);
                mContentET.postDelayed(mSaveDraftRunnable, 800);
                refreshBackCallback();
            }
        });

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

    @Override
    protected void autoLoad() {
        if (mPageInfo == null) {
            super.autoLoad();
        }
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
        mContentET.removeCallbacks(mSaveDraftRunnable);
        super.onDestroy();
        if (mImageUploadHelper != null) {
            mImageUploadHelper.onDestroy();
        }
    }

    private void insertImageLink(String imageLink) {
        int cursorPos = mContentET.getSelectionStart();
        String currentText = mContentET.getText().toString();
        cursorPos = Math.max(0, Math.min(cursorPos, currentText.length()));
        String prefix = (cursorPos == 0 || currentText.charAt(cursorPos - 1) == '\n') ? "" : "\n";
        String suffix = "\n";
        String newText = currentText.substring(0, cursorPos) + prefix + imageLink + suffix + currentText.substring(cursorPos);
        mContentET.setText(newText);
        mContentET.setSelection(cursorPos + prefix.length() + imageLink.length() + suffix.length());
    }

    @Override
    protected boolean supportSlideBack() {
        return false;
    }

    @Override
    protected void onPause() {
        if (!mDraftCleared) {
            DraftStore.save(this, draftKey(), null, mContentET.getText().toString());
        }
        super.onPause();
    }

    private String draftKey() {
        return "append_" + (mTopicId == null ? "unknown" : mTopicId);
    }

    @Override
    public void fillView(AppendTopicPageInfo pageInfo) {
        if (pageInfo == null) {
            mPageInfo = null;
            hideLoading();
            toast("页面参数加载失败");
            return;
        }
        mPageInfo = pageInfo;
        StringBuilder hint = new StringBuilder("在此输入附言内容...\n\n");
        if (mPageInfo.getTips() == null) {
            mContentET.setHint(hint.toString());
            return;
        }
        for (int i = 0; i < mPageInfo.getTips().size(); i++) {
            hint.append(i + 1 + ". " + mPageInfo.getTips().get(i).text + "\n");
        }
        mContentET.setHint(hint.toString());
    }

    @Override
    public void handleError(GeneralError generalError) {
        mSubmitting = false;
        String response = generalError.getResponse();
        if (Check.isEmpty(response)) {
            hideLoading();
            toast(generalError.getMessage());
            return;
        }
        Observable.just(response)
                .compose(rx(null))
                .map(s -> {
                    // First, check if this is actually a successful append
                    // (V2EX may return the topic page on success, which triggers error handler due to redirects)
                    TopicInfo topicInfo = APIService.fruit().fromHtml(s, TopicInfo.class);
                    if (isSuccessfulTopicResponse(topicInfo)) {
                        return topicInfo;
                    }
                    // If not a valid topic, try parsing as error page
                    return APIService.fruit().fromHtml(s, AppendTopicPageInfo.class);
                })
                .subscribe(new GeneralConsumer<BaseInfo>() {
                    @Override
                    public void onConsume(BaseInfo baseInfo) {
                        if (baseInfo instanceof TopicInfo) {
                            // Actually a success! Treat it as such
                            onAfterAppendTopic((TopicInfo) baseInfo);
                        } else if (baseInfo instanceof AppendTopicPageInfo) {
                            AppendTopicPageInfo pageInfo = (AppendTopicPageInfo) baseInfo;
                            AppendTopicPageInfo.Problem problem = pageInfo.getProblem();
                            if (problem != null) {
                                StringBuilder msg = new StringBuilder();
                                if (problem.getTips() != null) {
                                    for (int i = 0; i < problem.getTips().size(); i++) {
                                        msg.append(i + 1).append(". ")
                                                .append(problem.getTips().get(i)).append("\n");
                                    }
                                }
                                new ConfirmDialog.Builder(getActivity())
                                        .title(problem.getTitle())
                                        .msg(msg.toString())
                                        .positiveText(R.string.ok)
                                        .build().show();
                            } else {
                                hideLoading();
                                toast("附言失败，请稍后重试");
                            }
                        }
                    }
                });
    }

    private boolean isSuccessfulTopicResponse(TopicInfo topicInfo) {
        if (topicInfo == null || !topicInfo.isValid()) {
            return false;
        }
        TopicInfo.Problem problem = topicInfo.getProblem();
        return (problem == null || problem.isEmpty()) && Check.notEmpty(topicInfo.getTopicLink());
    }

    @Override
    public void onAfterAppendTopic(TopicInfo topicInfo) {
        mSubmitting = false;
        mDraftCleared = true;
        mContentET.removeCallbacks(mSaveDraftRunnable);
        DraftStore.clear(this, draftKey());
        AppUtils.toggleKeyboard(false, mContentET);
        Navigator.from(this)
                .to(TopicActivity.class)
                .addFlag(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(TopicActivity.TOPIC_ID_KEY, mTopicId)
                .start();
        // TODO: 2020-01-10 你不能为一个创建30分钟内的主题添加附言
    }

}
