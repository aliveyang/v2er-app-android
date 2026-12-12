package me.ghui.v2er.module.login;

import android.content.Intent;
import android.graphics.drawable.Drawable;

import androidx.annotation.Nullable;

import com.google.android.material.textfield.TextInputLayout;

import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.ProgressBar;

import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.engine.DiskCacheStrategy;
import com.bumptech.glide.load.engine.GlideException;
import com.bumptech.glide.request.RequestListener;
import com.bumptech.glide.request.target.Target;

import me.ghui.v2er.util.Check;
import me.ghui.v2er.util.Theme;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.ActLoginBinding;
import me.ghui.v2er.image.ImageLoaders;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.general.Vtml;
import me.ghui.v2er.injector.component.DaggerLoginComponent;
import me.ghui.v2er.injector.module.LoginModule;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.home.MainActivity;
import me.ghui.v2er.module.settings.UserManualActivity;
import me.ghui.v2er.network.Constants;
import me.ghui.v2er.network.bean.LoginParam;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.util.Voast;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.widget.dialog.ConfirmDialog;

/**
 * Created by ghui on 30/04/2017.
 */

public class LoginActivity extends BaseActivity<LoginContract.IPresenter> implements LoginContract.IView {
    TextInputLayout mUserInputLayout;
    TextInputLayout mPswInputLayout;
    Button mLoginBtn;
    ImageView mCaptchaImg;
    TextInputLayout mCaptchaInputLayout;
    ViewGroup mCaptchaWrapper;
    ProgressBar mImgLoadingView;
    private ActLoginBinding mBinding;

    //登录参数加载成功标识
    private boolean mHasLoaded;
    private LoginParam mLoginParam;

    @Override
    protected void startInject() {
        DaggerLoginComponent.builder()
                .appComponent(getAppComponent())
                .loginModule(new LoginModule(this))
                .build()
                .inject(this);
    }

    @Override
    protected void init() {
        super.init();
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
        toolBar.setElevation(0);
        toolBar.inflateMenu(R.menu.login_toolbar_menu);
        toolBar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_register) {
                IntentUtils.openInBrowser(Constants.BASE_URL + "/signup?r=ghui", this);
            } else if (item.getItemId() == R.id.action_forgot_psw) {
                IntentUtils.openInBrowser(Constants.BASE_URL + "/forgot", this);
            } else if (item.getItemId() == R.id.action_faq) {
                Navigator.from(this).to(UserManualActivity.class).start();
            } else if (item.getItemId() == R.id.action_about) {
                IntentUtils.openInBrowser(Constants.BASE_URL + "/about", this);
            }
            return true;
        });
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_login;
    }

    @Override
    protected void bindViews() {
        mBinding = ActLoginBinding.bind(mContentRoot);
        mUserInputLayout = mBinding.loginUserNameTextInputLayout;
        mPswInputLayout = mBinding.loginPswTextInputLayout;
        mLoginBtn = mBinding.loginGoBtn;
        mCaptchaImg = mBinding.captchaImg;
        mCaptchaInputLayout = mBinding.loginCaptchaTextInputLayout;
        mCaptchaWrapper = mBinding.capchaWrapper;
        mImgLoadingView = mBinding.imgLoadingView;
        mBinding.captchaImgWrapper.setOnClickListener(v -> onCatchaClicked());
        mLoginBtn.setOnClickListener(v -> onLoginClicked());
        mBinding.loginByGoogleBtn.setOnClickListener(v -> onSignInWithGoogleClicked());
    }

    @Override
    protected void autoLoad() {
        mPresenter.start();
    }

    void onCatchaClicked() {
        mCaptchaImg.setVisibility(View.INVISIBLE);
        mImgLoadingView.setVisibility(View.VISIBLE);
        mPresenter.start();
    }

    @Override
    protected int pageColor() {
        return Theme.getColor(R.attr.colorPrimary, this);
    }

    void onLoginClicked() {
        String userName = mUserInputLayout.getEditText().getText().toString();
        String psw = mPswInputLayout.getEditText().getText().toString();
        String captcha = mCaptchaInputLayout.getEditText().getText().toString();
        if (Check.isEmpty(userName)) {
            mUserInputLayout.setError("请输入用户名");
            return;
        }

        if (Check.isEmpty(psw)) {
            mPswInputLayout.setError("请输入密码");
            return;
        }
        if (!mHasLoaded) {
            toast("登录参数正在加载，请稍后...");
            return;
        }

        if (mCaptchaWrapper.getVisibility() == View.VISIBLE && Check.isEmpty(captcha)) {
            mCaptchaInputLayout.setError("请输入验证码");
            return;
        }

        mPresenter.login(userName, psw, captcha);
    }

    void onSignInWithGoogleClicked() {
        if (!mHasLoaded) {
            toast("登录参数正在加载，请稍后...");
            return;
        }
        mPresenter.signInWithGoogle();
    }

    @Override
    public void onFetchLoginParamFailure() {
        mHasLoaded = false;
        toast("加载登录参数出错");
        mLoginParam = null;
        new ConfirmDialog.Builder(getActivity())
                .title("加载登录参数出错")
                .msg("是否重试")
                .negativeText(R.string.cancel)
                .positiveText(R.string.ok, dialog -> autoLoad()).build().show();
    }

    @Override
    public void onFetchLoginParamSuccess(LoginParam loginParam) {
        L.d("加载登录参数成功");
        mLoginParam = loginParam;
        if (mLoginParam.needCaptcha()) {
            String capchaUrl = Constants.LOGIN_BASE_URL + "/_captcha?once=" + loginParam.getOnce();
            ImageLoaders.with(this).
                    load(capchaUrl)
                    .diskCacheStrategy(DiskCacheStrategy.NONE)
                    .skipMemoryCache(true)
                    .listener(new RequestListener<Drawable>() {
                        @Override
                        public boolean onLoadFailed(@Nullable GlideException e, Object model, Target<Drawable> target, boolean isFirstResource) {
                            Voast.show("验证码加载失败");
                            mImgLoadingView.setVisibility(View.INVISIBLE);
                            return false;
                        }

                        @Override
                        public boolean onResourceReady(Drawable resource, Object model, Target<Drawable> target, DataSource dataSource, boolean isFirstResource) {
                            mImgLoadingView.setVisibility(View.INVISIBLE);
                            mCaptchaImg.setVisibility(View.VISIBLE);
                            return false;
                        }
                    })
                    .into(mCaptchaImg);
        }
        mHasLoaded = true;
    }

    @Override
    public void onLoginSuccess() {
        toast("登录成功");
        Navigator.from(this)
                .to(MainActivity.class)
                .setFlag(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .start();
        finish();
    }

    @Override
    public void onOccuredTwoStep() {
        mPresenter.start();
        mHasLoaded = false;
    }

    @Override
    public void onLoginFailure(String msg, boolean withProblem) {
        if (!withProblem) {
            toast(msg);
        } else {
            new ConfirmDialog.Builder(this)
                    .msg(Vtml.fromHtml(msg))
                    .positiveText("确定", dialog -> {
                        try {
                            mCaptchaInputLayout.getEditText().setText(null);
                        } catch (Exception e) {
                            e.printStackTrace();
                        }
                        // auto refresh
                        onCatchaClicked();
                    })
                    .negativeText("取消", dialog -> finish())
                    .build().show();
        }
    }
}
