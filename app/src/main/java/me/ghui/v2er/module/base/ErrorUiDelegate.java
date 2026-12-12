package me.ghui.v2er.module.base;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;

import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.module.home.MainActivity;
import me.ghui.v2er.module.login.TwoStepLoginActivity;
import me.ghui.v2er.module.settings.UserManualActivity;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.bean.TwoStepLoginInfo;
import me.ghui.v2er.util.L;
import me.ghui.v2er.widget.dialog.ConfirmDialog;

/**
 * Single place for turning an error into navigation, dialogs or inline state.
 */
public final class ErrorUiDelegate {

    public interface Host {
        Context getContext();

        Activity getActivity();

        void toast(String message);

        void hideLoading();

        void showErrorState(String message, Runnable retryAction);

        void retry();

        boolean hasContent();

        boolean supportShareElement();

        void startPostponedTransition();

        void onLoginExpired(String message);
    }

    private final Host mHost;

    public ErrorUiDelegate(Host host) {
        mHost = host;
    }

    public void handle(GeneralError error) {
        if (mHost.supportShareElement()) {
            mHost.startPostponedTransition();
        }
        switch (ErrorActionResolver.resolve(error)) {
            case LOGIN_EXPIRED:
                mHost.onLoginExpired(error == null ? "" : error.getMessage());
                break;
            case REDIRECT_HOME:
                showRedirectHomeDialog();
                break;
            case TWO_STEP:
                openTwoStep(error);
                break;
            case NETWORK:
                mHost.hideLoading();
                if (mHost.hasContent()) {
                    if (error != null) {
                        mHost.toast(error.toast());
                    }
                } else {
                    mHost.showErrorState(error == null ? "" : error.toast(), mHost::retry);
                }
                break;
            case MESSAGE:
            default:
                mHost.hideLoading();
                if (error != null) {
                    mHost.toast(error.toast());
                }
                break;
        }
    }

    private void showRedirectHomeDialog() {
        Activity activity = mHost.getActivity();
        if (activity == null) {
            return;
        }
        new ConfirmDialog.Builder(activity)
                .title("遇到错误")
                .msg("可能的原因：\n" +
                        "1. 新注册用户无回复及发帖权限\n" +
                        "2. 查看的帖子已被删除\n" +
                        "3. 查看的帖子需要登录或你无查看权限\n" +
                        "4. 其它可能的账户权限问题")
                .positiveText("回到首页", dialog -> {
                    Navigator.from(activity)
                            .setFlag(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            .to(MainActivity.class)
                            .start();
                    activity.finish();
                })
                .negativeText("查看详情", dialog -> {
                    Navigator.from(activity).to(UserManualActivity.class).start();
                    activity.finish();
                })
                .build()
                .show();
    }

    private void openTwoStep(GeneralError error) {
        if (error == null || error.getResponse() == null) {
            mHost.toast("两步验证信息解析失败");
            return;
        }
        try {
            TwoStepLoginInfo info = APIService.fruit()
                    .fromHtml(error.getResponse(), TwoStepLoginInfo.class);
            if (info == null || info.getOnce() == null) {
                mHost.toast("两步验证信息解析失败");
                return;
            }
            TwoStepLoginActivity.open(info.getOnce(), mHost.getActivity());
        } catch (RuntimeException e) {
            L.w("Failed to parse two-step login info");
            mHost.toast("两步验证信息解析失败");
        }
    }
}
