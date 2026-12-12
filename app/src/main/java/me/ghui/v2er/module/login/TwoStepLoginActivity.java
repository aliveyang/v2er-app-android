package me.ghui.v2er.module.login;

import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import com.google.android.material.textfield.TextInputLayout;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;


import java.util.HashMap;
import java.util.Map;

import me.ghui.v2er.databinding.ActTwoStepLoginBinding;
import io.reactivex.Observable;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.R;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.home.MainActivity;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.general.App;
import me.ghui.v2er.network.GeneralConsumer;
import me.ghui.v2er.network.LoginResultInfo;
import me.ghui.v2er.network.bean.NewsInfo;
import me.ghui.v2er.network.bean.UserInfo;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.widget.BaseToolBar;

/**
 * Created by ghui on 16/08/2017.
 */

public class TwoStepLoginActivity extends BaseActivity implements ClipboardManager.OnPrimaryClipChangedListener {
    private static String KEY_TWO_STEP_LOGIN_ONCE = KEY("two_step_login_once");
    TextInputLayout mTextInputLayout;
    Button mPositiveBtn;
    private ActTwoStepLoginBinding mBinding;
    private String mOnce;
    private ClipboardManager mClipboardManager;
    private boolean mMonitoringClipboard;

    public static void open(String once, Context context) {
        Navigator.from(context)
                .putExtra(KEY_TWO_STEP_LOGIN_ONCE, once)
                .addFlag(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .to(TwoStepLoginActivity.class)
                .start();
    }

    @Override
    protected void parseExtras(Intent intent) {
        super.parseExtras(intent);
        mOnce = intent.getStringExtra(KEY_TWO_STEP_LOGIN_ONCE);
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_two_step_login;
    }

    @Override
    protected void bindViews() {
        mBinding = ActTwoStepLoginBinding.bind(mContentRoot);
        mTextInputLayout = mBinding.loginCodeTextInputLayout;
        mPositiveBtn = mBinding.positiveBtn;
        mBinding.negativeBtn.setOnClickListener(v -> onCancleBtnClicked());
        mPositiveBtn.setOnClickListener(v -> onPositiveBtnClicked());
    }

    @Override
    protected BaseToolBar attachToolbar() {
        return null;
    }

    @Override
    protected boolean supportSlideBack() {
        return false;
    }

    @Override
    protected void init() {
        super.init();
        setFinishOnTouchOutside(false);
        mRootView.setBackgroundColor(getResources().getColor(R.color.transparent));
        mTextInputLayout.getEditText().addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {
            }

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                if (Check.isEmpty(getInput())) {
                    mPositiveBtn.setText("去复制");
                } else {
                    mPositiveBtn.setText("验证");
                }
            }

            @Override
            public void afterTextChanged(Editable editable) {
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        parseExtras(intent);
        toast("验证失败，请重试");
    }

    void onCancleBtnClicked() {
//        UserUtils.clearLogin();
        finish();
    }

    public String getInput() {
        return mTextInputLayout.getEditText().getText().toString();
    }

    private void startMonitor() {
        if (mMonitoringClipboard) return;
        if (mClipboardManager == null) {
            mClipboardManager = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        }
        if (mClipboardManager == null) return;
        mClipboardManager.addPrimaryClipChangedListener(this);
        mMonitoringClipboard = true;
    }

    private void stopMonitor() {
        if (mClipboardManager != null) {
            mClipboardManager.removePrimaryClipChangedListener(this);
        }
        mMonitoringClipboard = false;
    }

    @Override
    public void onPrimaryClipChanged() {
        if (mClipboardManager.hasPrimaryClip()) {
            CharSequence text = mClipboardManager.getPrimaryClip().getItemAt(0).getText();
            String code = text == null ? "" : text.toString();
            if (code.matches("[0-9]{6}")) {
                mTextInputLayout.getEditText().setText(text);
                mTextInputLayout.getEditText().setSelection(text.length());
            }
        }
    }

    void onPositiveBtnClicked() {
        String input = getInput();
        if (Check.isEmpty(input)) {
            IntentUtils.openApp(this, "com.google.android.apps.authenticator2");
            startMonitor();
            return;
        }
        stopMonitor();

        Map<String, String> map = new HashMap<>();
        map.put("once", mOnce);
        map.put("code", input);
        App.get().getAppComponent().apis()
                .signInTwoStep(map)
                .compose(rx())
                .subscribe(new GeneralConsumer<NewsInfo>(this) {
                    @Override
                    public void onConsume(NewsInfo resultInfo) {
                        Observable.just(resultInfo.getResponse())
                                .map(s -> APIService.fruit().fromHtml(s, LoginResultInfo.class))
                                .subscribe(new GeneralConsumer<LoginResultInfo>() {
                                    @Override
                                    public void onConsume(LoginResultInfo resultInfo) {
                                        toast("登录成功");
                                        UserUtils.saveLogin(UserInfo.build(resultInfo.getUserName(), resultInfo.getAvatar()));
                                        finish();
                                        Navigator.from(TwoStepLoginActivity.this)
                                                .setFlag(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                                .to(MainActivity.class).start();
                                    }
                                });
                    }
                });
    }

    @Override
    protected void onDestroy() {
        stopMonitor();
        super.onDestroy();
    }

}
