package me.ghui.v2er.module.settings;

import me.ghui.v2er.util.Assets;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.UserManualBinding;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.UserManualViewModel;
import me.ghui.v2er.module.topic.HtmlView;
import me.ghui.v2er.widget.BaseToolBar;

import androidx.lifecycle.ViewModelProvider;

public class UserManualActivity extends BaseActivity implements HtmlView.OnHtmlRenderListener {
    HtmlView mHtmlView;
    private UserManualBinding mBinding;
    private UserManualViewModel mViewModel;

    @Override
    protected int attachLayoutRes() {
        return R.layout.user_manual;
    }

    @Override
    protected void bindViews() {
        mBinding = UserManualBinding.bind(mContentRoot);
        mHtmlView = mBinding.htmlview;
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
    }

    @Override
    protected void init() {
        super.init();
        mViewModel = new ViewModelProvider(this).get(UserManualViewModel.class);
        mHtmlView.setOnHtmlRenderListener(this);
        String localContent = Assets.getString("html/user_manual.html", this);
        mHtmlView.loadContentView(localContent);
    }

    @Override
    public void onRenderCompleted() {
        int scrollY = mViewModel.getScrollY();
        if (scrollY != -1) {
            mHtmlView.scrollTo(0, scrollY);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (mHtmlView != null && mViewModel != null) {
            mViewModel.setScrollY(mHtmlView.getScrollY());
        }
    }

    @Override
    protected void onDestroy() {
        if (mHtmlView != null) {
            mHtmlView.destroyView();
        }
        super.onDestroy();
    }
}
