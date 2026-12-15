package me.ghui.v2er.general;

import androidx.fragment.app.Fragment;

import me.ghui.v2er.R;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.PageHostViewModel;
import me.ghui.v2er.module.settings.AutoSwitchDayNightSetting;
import me.ghui.v2er.module.settings.ContactFragment;
import me.ghui.v2er.module.settings.SettingFragment;
import me.ghui.v2er.module.settings.NetworkSettingsFragment;
import me.ghui.v2er.widget.BaseToolBar;

import androidx.lifecycle.ViewModelProvider;

public class PageHost extends BaseActivity {
    public static final String PAGE_ID = "PageHost.pageId";
    private Page mPage;
    private PageHostViewModel mViewModel;

    @Override
    protected int attachLayoutRes() {
        return R.layout.host_page;
    }

    @Override
    protected void configToolBar(BaseToolBar toolBar) {
        super.configToolBar(toolBar);
    }

    @Override
    protected void init() {
        super.init();
        mViewModel = new ViewModelProvider(this).get(PageHostViewModel.class);
        String pageId = mViewModel.getPageId();
        if (pageId == null) {
            mPage = (Page) getIntent().getSerializableExtra(PAGE_ID);
            if (mPage != null) {
                mViewModel.setPageId(mPage.name());
            }
        } else {
            try {
                mPage = Page.valueOf(pageId);
            } catch (IllegalArgumentException ignored) {
                mPage = null;
            }
        }
        if (mPage == null) {
            finish();
            return;
        }
        setTitle(titleForPage(mPage));
        if (getSupportFragmentManager().findFragmentById(R.id.fragment_container) == null) {
            getSupportFragmentManager().beginTransaction()
                    .add(R.id.fragment_container, createFragment(mPage))
                    .commitAllowingStateLoss();
        }
    }

    private Fragment createFragment(Page pageID) {
        Fragment fragment;
        switch (pageID) {
            case SETTING:
                fragment = SettingFragment.newInstance();
                break;
            case CONTACT:
                fragment = ContactFragment.newInstance();
                break;
            case AUTO_SWITCH_DARK_MODE:
                fragment = AutoSwitchDayNightSetting.newInstance();
                break;
            case NETWORK_SETTINGS:
                fragment = NetworkSettingsFragment.newInstance();
                break;
            default:
                throw new RuntimeException("wrong page id: " + pageID);
        }
        return fragment;
    }

    private String titleForPage(Page pageID) {
        switch (pageID) {
            case SETTING:
                return "设置";
            case CONTACT:
                return "联系";
            case AUTO_SWITCH_DARK_MODE:
                return "深色模式";
            case NETWORK_SETTINGS:
                return "网络出口";
            default:
                throw new RuntimeException("wrong page id: " + pageID);
        }
    }

}
