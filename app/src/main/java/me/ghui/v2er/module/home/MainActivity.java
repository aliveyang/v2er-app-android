package me.ghui.v2er.module.home;

import android.content.Intent;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.appcompat.widget.SwitchCompat;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.graphics.Insets;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentPagerAdapter;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager.widget.ViewPager;
import androidx.lifecycle.ViewModelProvider;

import com.bumptech.glide.request.target.Target;
import com.flyco.tablayout.listener.OnTabSelectListener;
import com.flyco.tablayout.widget.MsgView;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.navigation.NavigationView;

import org.greenrobot.eventbus.Subscribe;
import org.greenrobot.eventbus.ThreadMode;

import java.io.Serializable;

import io.reactivex.disposables.Disposable;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.ActMainBinding;
import me.ghui.v2er.bus.Bus;
import me.ghui.v2er.bus.event.TextSizeChangeEvent;
import me.ghui.v2er.image.ImageLoaders;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.general.Page;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.create.CreateTopicActivity;
import me.ghui.v2er.module.drawer.care.SpecialCareActivity;
import me.ghui.v2er.module.drawer.dailyhot.DailyHotActivity;
import me.ghui.v2er.module.drawer.star.StarActivity;
import me.ghui.v2er.module.login.LoginActivity;
import me.ghui.v2er.module.settings.UserManualActivity;
import me.ghui.v2er.module.user.UserHomeActivity;
import me.ghui.v2er.network.bean.UserInfo;
import me.ghui.v2er.util.DarkModelUtils;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.ScaleUtils;
import me.ghui.v2er.util.Theme;
import me.ghui.v2er.util.ThemeModeController;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.ViewUtils;
import me.ghui.v2er.util.FontSizeUtil;
import me.ghui.v2er.util.VshareVersionChecker;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.widget.CSlidingTabLayout;
import me.ghui.v2er.widget.FollowProgressBtn;
import me.ghui.v2er.widget.dialog.ConfirmDialog;
import me.ghui.v2er.widget.listener.AppBarStateChangeListener;
import me.ghui.v2er.module.topic.WebViewWarmup;

public class MainActivity extends BaseActivity implements View.OnClickListener,
        UpdateUnReadMsgDelegate, CheckInContract.IView, OnTabSelectListener,
        HomeFilterMenu.OnMenuItemClickListener, XnaTabFragment.Host {

    private static final String TAB_INDEX = KEY("tab_index");
    private static final String PAGE_ONE_DATA = KEY("page_one_data");
    private static final String PAGE_TWO_DATA = KEY("page_two_data");
    private static final String PAGE_THREE_DATA = KEY("page_three_data");
    private static final String PAGE_FOUR_DATA = KEY("page_four_data");
    private static final String TOPIC_IS_APPBAR_EXPANDED = KEY("toolbar_is_appbar_expanded");

    public static volatile boolean isAlive;
    private final String[] TAB_TITLES = {" 全部", "消息", "VXNA", "收藏"};
    DrawerLayout mDrawerLayout;
    NavigationView mNavigationView;
    CSlidingTabLayout mSlidingTabLayout;
    ViewPager mViewPager;
    BaseToolBar mToolbar;
    ViewGroup mTabMenuContainer;
    AppBarLayout mAppBarLayout;
    private ActMainBinding mBinding;
    private MainViewModel mViewModel;
    private NewsFragment mNewsFragment;
    private MsgFragment mMsgFragment;
    private XnaTabFragment mXnaFragment;
    private StarTabFragment mStarFragment;
    private View mNavHeaderView;
    private ImageView mAvatarImg;
    private TextView mUserNameTv;
    private FollowProgressBtn mCheckInBtn;
    private CheckInPresenter mCheckInPresenter;
    private TextView mTab1View;
    private ImageView mTab1ArrowView;
    private TextView mXnaTabView;
    private ImageView mXnaArrowView;
    private XnaSubTabMenu mXnaSubTabMenu;
    private TextView mStarTabView;
    private ImageView mStarArrowView;
    private StarSubTabMenu mStarSubTabMenu;
    private MenuItem mNightMenuItem;
    private SwitchCompat mNightSwitch;
    private HomeFilterMenu mFilterMenu;
    private boolean isAppbarExpanded = true;
    private View mVshareBadge;
    private VshareVersionChecker mVshareVersionChecker;
    private android.graphics.drawable.Drawable mOriginalNavIcon;
    private android.graphics.drawable.LayerDrawable mNavIconWithBadge;
    private Disposable mVshareCheckDisposable;
    private Runnable mDeferredStartupRunnable;
    private boolean mVshareInitialized;
    private int mNavHeaderBaseTop;

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_main;
    }

    @Override
    protected void bindViews() {
        mBinding = ActMainBinding.bind(mContentRoot);
        mDrawerLayout = mBinding.leftDrawLayout;
        mNavigationView = mBinding.navigationviewMain;
        mSlidingTabLayout = mBinding.tablayoutMain;
        mViewPager = mBinding.viewpagerMain;
        mToolbar = mBinding.mainToolbar;
        mTabMenuContainer = mBinding.tabMenuContainer;
        mAppBarLayout = mBinding.mainAppbar;
    }

    @Override
    protected boolean supportSlideBack() {
        return false;
    }

    @Override
    protected boolean useMaxContentWidth() {
        return false;
    }

    @Override
    protected void applyWindowInsets() {
        // MainActivity applies insets after its drawer and header are bound.
    }

    @Override
    protected BaseToolBar attachToolbar() {
        return null;
    }

    protected void configToolBar() {
        // Apply padding to AppBarLayout for status bar
        mToolbar.setOnDoubleTapListener(this);
        mToolbar.setElevation(0);
        mToolbar.setNavigationIcon(R.drawable.nav);
        mToolbar.setNavigationContentDescription(R.string.acc_nav_menu);
        mToolbar.getNavigationIcon().setTint(Theme.getColor(R.attr.icon_tint_color, this));
        mToolbar.inflateMenu(R.menu.main_toolbar_menu);//设置右上角的填充菜单
        mToolbar.setNavigationOnClickListener(v -> {
            if (mDrawerLayout.isDrawerOpen(GravityCompat.START)) {
                mDrawerLayout.closeDrawer(GravityCompat.START);
            } else {
                mDrawerLayout.openDrawer(GravityCompat.START);
            }
        });

        // Initialize toolbar badge support for hamburger icon
        setupNavigationIconBadge();
        mToolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_search) {
                pushFragment(SearchFragment.newInstance());
            }
            return true;
        });
    }

    private void setupNavigationIconBadge() {
        // Save the original navigation icon
        mOriginalNavIcon = AppCompatResources.getDrawable(this, R.drawable.nav).mutate();
        mOriginalNavIcon.setTint(Theme.getColor(R.attr.icon_tint_color, this));

        // Create a red dot drawable for the badge
        android.graphics.drawable.ShapeDrawable badge = new android.graphics.drawable.ShapeDrawable(
                new android.graphics.drawable.shapes.OvalShape());
        badge.getPaint().setColor(0xFFF44336); // Red color
        badge.setIntrinsicHeight(ScaleUtils.dp(8));
        badge.setIntrinsicWidth(ScaleUtils.dp(8));

        // Create a LayerDrawable with the navigation icon and badge
        android.graphics.drawable.Drawable[] layers = new android.graphics.drawable.Drawable[2];
        layers[0] = mOriginalNavIcon;
        layers[1] = badge;

        mNavIconWithBadge = new android.graphics.drawable.LayerDrawable(layers);

        // Position the badge at the top-right corner of the icon
        // Navigation icon is 24dp, badge is 8dp
        mNavIconWithBadge.setLayerSize(1, ScaleUtils.dp(8), ScaleUtils.dp(8));
        mNavIconWithBadge.setLayerGravity(1, Gravity.TOP | Gravity.END);
        mNavIconWithBadge.setLayerInsetEnd(1, -ScaleUtils.dp(4)); // Overlap with icon edge
        mNavIconWithBadge.setLayerInsetTop(1, -ScaleUtils.dp(4));  // Overlap with icon edge
    }

    private void setupMainInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(mRootView, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(
                    WindowInsetsCompat.Type.systemBars()
                            | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, 0, bars.right, bars.bottom);
            if (mAppBarLayout != null) {
                mAppBarLayout.setPadding(0, bars.top, 0, 0);
            }
            if (mNavHeaderView != null) {
                mNavHeaderView.setPadding(mNavHeaderView.getPaddingLeft(),
                        mNavHeaderBaseTop + bars.top,
                        mNavHeaderView.getPaddingRight(),
                        mNavHeaderView.getPaddingBottom());
            }
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(mRootView);
    }

    @Override
    public boolean onToolbarDoubleTaped() {
        View rootView = getCurrentFragment().getView();
        if (rootView == null) return false;
        RecyclerView recyclerView = rootView.findViewById(R.id.base_recyclerview);
        if (recyclerView != null) {
            recyclerView.scrollToPosition(0);
            return true;
        }
        return false;
    }


    private void refreshDayNightItem() {
        mNightMenuItem.setTitle(DarkModelUtils.isAutoModeEnabled() ? "深色模式(自动)" : "深色模式");
        mNightSwitch.setChecked(DarkModelUtils.isDarkMode());
    }

    @Override
    protected void init() {
        isAlive = true;
        mViewModel = new ViewModelProvider(this).get(MainViewModel.class);
        configToolBar();

        mNavigationView.setItemIconTintList(null);
        mNavHeaderView = mNavigationView.getHeaderView(0);
        mNavHeaderBaseTop = mNavHeaderView.getPaddingTop();
        mAvatarImg = mNavHeaderView.findViewById(R.id.avatar_img);
        mUserNameTv = mNavHeaderView.findViewById(R.id.user_name_tv);
        mCheckInBtn = mNavHeaderView.findViewById(R.id.check_in_progress_btn);
        mAvatarImg.setOnClickListener(this);
        mUserNameTv.setOnClickListener(this);
        mCheckInBtn.setOnClickListener(this);
        setupMainInsets();

        // Apply font size to navigation header
        mUserNameTv.setTextSize(TypedValue.COMPLEX_UNIT_PX, FontSizeUtil.getTitleSize());

        // Apply font size scaling to navigation menu items
        applyFontSizeToNavigationMenu();
        mNightMenuItem = mNavigationView.getMenu().findItem(R.id.day_night_item);

        mAvatarImg.setOnLongClickListener(v -> {
            new ConfirmDialog.Builder(getActivity())
                    .title("退出登录")
                    .msg("确定退出吗？")
                    .positiveText(R.string.ok, dialog -> {
                        UserUtils.clearLogin();
                        Navigator.from(getActivity())
                                .setFlag(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                .to(MainActivity.class).start();
                    })
                    .negativeText(R.string.cancel)
                    .build().show();
            return false;
        });

        mNightSwitch = mNightMenuItem.getActionView().findViewById(R.id.drawer_switch);
        updateDrawLayout();
        mNavigationView.setNavigationItemSelectedListener(item -> {
            switch (item.getItemId()) {
                case R.id.hot_nav_item:
                    Navigator.from(getContext()).to(DailyHotActivity.class).start();
                    break;
                case R.id.care_nav_item:
                    Navigator.from(getContext()).to(SpecialCareActivity.class).start();
                    break;
                case R.id.star_topic_nav_item:
                    StarActivity.open(getContext(), 0);
                    break;
                case R.id.star_node_nav_item:
                    StarActivity.open(getContext(), 1);
                    break;
                case R.id.setting_nav_item:
                    Navigator.from(getContext()).to(Page.SETTING).start();
                    break;
                case R.id.faq_nav_item:
                    startActivity(new Intent(getContext(), UserManualActivity.class));
                    break;
                case R.id.create_nav_item:
                    if (UserUtils.notLoginAndProcessToLogin(false, getContext())) return true;
                    Navigator.from(getContext()).to(CreateTopicActivity.class).start();
                    break;
                case R.id.vshare_nav_item:
                    me.ghui.v2er.module.vshare.VshareActivity.open(getContext());
                    mVshareVersionChecker.markAsViewed();
                    updateVshareBadge();
                    break;
                case R.id.day_night_item:
                    onNightMenuItemClicked(DarkModelUtils.isDarkMode());
                    break;
            }
            delay(50, () -> mDrawerLayout.closeDrawer(GravityCompat.START, false));
            return true;
        });



        Menu menu = mNavigationView.getMenu();
        for (int i = 0; i < menu.size(); i++) {
            menu.getItem(i).getIcon().setTint(Theme.getColor(R.attr.icon_tint_color, this));
        }
        mDrawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
            @Override
            public void onDrawerOpened(View drawerView) {
                updateDrawLayout();
                if (!mVshareInitialized) {
                    initVshareVersionChecker();
                }
                refreshBackCallback();
            }

            @Override
            public void onDrawerClosed(View drawerView) {
                refreshBackCallback();
            }
        });

        mAppBarLayout.addOnOffsetChangedListener(new AppBarStateChangeListener() {

            @Override
            public void onOffsetChanged(AppBarLayout appBarLayout, int verticalOffset) {
                super.onOffsetChanged(appBarLayout, verticalOffset);
                // Calculate toolbar's visibility based on its position
                int toolbarHeight = mToolbar.getHeight();

                // When toolbar is scrolled up and would be under status bar, hide it
                if (verticalOffset < 0 && Math.abs(verticalOffset) >= toolbarHeight) {
                    mToolbar.setVisibility(View.INVISIBLE);
                } else {
                    mToolbar.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void onStateChanged(AppBarLayout appBarLayout, AppBarStateChangeListener.State state) {
                // Only update when fully expanded or collapsed, ignore IDLE state
                if (state == State.EXPANDED) {
                    isAppbarExpanded = true;
                    mViewModel.setAppBarExpanded(true);
                    mToolbar.setVisibility(View.VISIBLE);
                } else if (state == State.COLLAPSED) {
                    isAppbarExpanded = false;
                    mViewModel.setAppBarExpanded(false);
                    mToolbar.setVisibility(View.INVISIBLE);
                }
                // IDLE state doesn't change the expanded status
            }
        });

        TAB_TITLES[0] = TabInfo.getSelectTab().title;
        mViewPager.setAdapter(new SlidePagerAdapter(getSupportFragmentManager()));
        mViewPager.setOffscreenPageLimit(3);
        mSlidingTabLayout.setViewPager(mViewPager, TAB_TITLES);
        mSlidingTabLayout.setOnTabSelectListener(this);
        configNewsTabTitle();
        configXnaTabTitle();
        configStarTabTitle();
        mDeferredStartupRunnable = () -> {
            if (!isFinishing() && !isDestroyed()) {
                initCheckIn();
            }
        };
        mViewPager.postDelayed(mDeferredStartupRunnable, 1500);

        int requestedTab = mViewModel.hasTab()
                ? mViewModel.getTab() : getIntent().getIntExtra(TAB_INDEX, 0);
        int index = Math.max(0, Math.min(requestedTab, TAB_TITLES.length - 1));
        mSlidingTabLayout.setCurrentTab(index);
        isAppbarExpanded = mViewModel.hasTab()
                ? mViewModel.isAppBarExpanded()
                : getIntent().getBooleanExtra(TOPIC_IS_APPBAR_EXPANDED, true);
        mAppBarLayout.setExpanded(isAppbarExpanded);
    }

    private void onNightMenuItemClicked(boolean isNightMode) {
        int wanttedMode = isNightMode ? DarkModelUtils.DEFAULT_MODE : DarkModelUtils.DARK_MODE;
        if (DarkModelUtils.isAutoModeEnabled()) {
            new ConfirmDialog.Builder(MainActivity.this)
                    .title("要关闭自动切换模式吗？")
                    .msg("当前为自动切换模式，确定关闭自动切换吗")
                    .positiveText("关闭", dialog -> {
                        DarkModelUtils.saveEnableAutoSwitch(false);
                        DarkModelUtils.saveModeMannually(wanttedMode);
                        ThemeModeController.refreshNow();
                    }).negativeText("暂时不用")
                    .build().show();
        } else {
            mNightSwitch.toggle();
            DarkModelUtils.saveModeMannually(wanttedMode);
            ThemeModeController.refreshNow();
        }
    }

    private void configNewsTabTitle() {
        int padding = ScaleUtils.dp(6f);
        mSlidingTabLayout.setTitleViewVerticalPadding(0, padding);
        mSlidingTabLayout.setTitleViewVerticalPadding(1, padding);
        mSlidingTabLayout.setTitleViewVerticalPadding(2, padding);
        mTab1View = mSlidingTabLayout.getTitleView(0);
        mTab1View.setCompoundDrawables(null, null, null, null);
        ViewGroup tabContainer = (ViewGroup) mTab1View.getParent();
        mTab1ArrowView = new ImageView(this);
        mTab1ArrowView.setImageResource(R.drawable.vector_triangle_down);
        mTab1ArrowView.setColorFilter(Theme.getColor(R.attr.tablayout_selected_color, this));
        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(ScaleUtils.dp(7), ScaleUtils.dp(7));
        lp.addRule(RelativeLayout.RIGHT_OF, R.id.tv_tab_title);
        lp.addRule(RelativeLayout.CENTER_VERTICAL);
        lp.leftMargin = ScaleUtils.dp(6);
        tabContainer.addView(mTab1ArrowView, lp);
    }

    private void configXnaTabTitle() {
        int padding = ScaleUtils.dp(6f);
        mSlidingTabLayout.setTitleViewVerticalPadding(2, padding);
        mXnaTabView = mSlidingTabLayout.getTitleView(2);
        mXnaTabView.setCompoundDrawables(null, null, null, null);
        mXnaTabView.setText(XnaTabFragment.getSavedTitle());
        ViewGroup tabContainer = (ViewGroup) mXnaTabView.getParent();
        mXnaArrowView = new ImageView(this);
        mXnaArrowView.setImageResource(R.drawable.vector_triangle_down);
        mXnaArrowView.setColorFilter(Theme.getColor(
                R.attr.tablayout_unselected_color, this));
        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
                ScaleUtils.dp(7), ScaleUtils.dp(7));
        lp.addRule(RelativeLayout.RIGHT_OF, R.id.tv_tab_title);
        lp.addRule(RelativeLayout.CENTER_VERTICAL);
        lp.leftMargin = ScaleUtils.dp(6);
        tabContainer.addView(mXnaArrowView, lp);
    }

    private void configStarTabTitle() {
        int padding = ScaleUtils.dp(6f);
        mSlidingTabLayout.setTitleViewVerticalPadding(3, padding);
        mStarTabView = mSlidingTabLayout.getTitleView(3);
        mStarTabView.setCompoundDrawables(null, null, null, null);
        mStarTabView.setText("收藏");
        ViewGroup tabContainer = (ViewGroup) mStarTabView.getParent();
        mStarArrowView = new ImageView(this);
        mStarArrowView.setImageResource(R.drawable.vector_triangle_down);
        mStarArrowView.setColorFilter(Theme.getColor(
                R.attr.tablayout_unselected_color, this));
        RelativeLayout.LayoutParams lp = new RelativeLayout.LayoutParams(
                ScaleUtils.dp(7), ScaleUtils.dp(7));
        lp.addRule(RelativeLayout.RIGHT_OF, R.id.tv_tab_title);
        lp.addRule(RelativeLayout.CENTER_VERTICAL);
        lp.leftMargin = ScaleUtils.dp(6);
        tabContainer.addView(mStarArrowView, lp);
    }

    private void initCheckIn() {
        mCheckInPresenter = new CheckInPresenter(this, getAppComponent().apis());
        mCheckInPresenter.start();
    }

    private void initVshareVersionChecker() {
        if (mVshareInitialized) {
            return;
        }
        mVshareInitialized = true;
        // Initialize the version checker
        mVshareVersionChecker = new VshareVersionChecker(getContext());

        // Delay to ensure menu is fully initialized
        mNavigationView.post(() -> {
            // Find vshare menu item and get the badge view
            MenuItem vshareItem = mNavigationView.getMenu().findItem(R.id.vshare_nav_item);
            if (vshareItem != null && vshareItem.getActionView() != null) {
                mVshareBadge = vshareItem.getActionView().findViewById(R.id.vshare_badge_dot);
                L.d("Vshare badge view found: " + (mVshareBadge != null));
            } else {
                L.e("Vshare menu item or action view is null");
            }

            // Check for version updates
            mVshareCheckDisposable = mVshareVersionChecker.checkForUpdate()
                    .subscribe(hasUpdate -> {
                        L.d("Vshare version check result: hasUpdate=" + hasUpdate);
                        updateVshareBadge(hasUpdate);
                    }, throwable -> {
                        // Log errors for debugging
                        L.e("VshareVersionChecker error: " + throwable.getMessage());
                        throwable.printStackTrace();
                    });
        });
    }

    private void updateVshareBadge() {
        updateVshareBadge(false);
    }

    private void updateVshareBadge(boolean show) {
        L.d("Setting vshare badge visibility: " + (show ? "VISIBLE" : "GONE"));

        // Update menu badge
        if (mVshareBadge != null) {
            mVshareBadge.setVisibility(show ? View.VISIBLE : View.GONE);
        } else {
            L.e("Cannot update menu badge: mVshareBadge is null");
        }

        // Update toolbar navigation icon with badge
        if (mNavIconWithBadge != null && mOriginalNavIcon != null) {
            mToolbar.setNavigationIcon(show ? mNavIconWithBadge : mOriginalNavIcon);
        }
    }

    private void applyFontSizeToNavigationMenu() {
        // Apply font size based on preference
        // This is better handled by setting text appearance in styles
        // We'll use a post delay to ensure the menu is fully initialized
        mNavigationView.postDelayed(() -> {
            applyFontScalingToMenuItems();
        }, 100);
    }

    private void applyFontScalingToMenuItems() {
        // Apply scaling only once to avoid repeated scaling
        View menuView = mNavigationView.getChildAt(0);
        if (menuView instanceof RecyclerView) {
            RecyclerView recyclerView = (RecyclerView) menuView;
            // Apply to currently visible items
            for (int i = 0; i < recyclerView.getChildCount(); i++) {
                View child = recyclerView.getChildAt(i);
                if (child != null && child.getTag(R.id.font_scaled_tag) == null) {
                    applyScalingToView(child);
                    child.setTag(R.id.font_scaled_tag, true);
                }
            }

            // Set up listener for future items but check if already scaled
            recyclerView.addOnChildAttachStateChangeListener(new RecyclerView.OnChildAttachStateChangeListener() {
                @Override
                public void onChildViewAttachedToWindow(View view) {
                    if (view.getTag(R.id.font_scaled_tag) == null) {
                        applyScalingToView(view);
                        view.setTag(R.id.font_scaled_tag, true);
                    }
                }

                @Override
                public void onChildViewDetachedFromWindow(View view) {
                    // No action needed
                }
            });
        }
    }

    private void applyScalingToView(View view) {
        if (view instanceof TextView) {
            TextView textView = (TextView) view;
            // Save original size if not already saved
            Object originalSize = textView.getTag(R.id.original_text_size_tag);
            if (originalSize == null) {
                textView.setTag(R.id.original_text_size_tag, textView.getTextSize());
                float baseSize = textView.getTextSize();
                float scaledSize = FontSizeUtil.getScaledSize(baseSize);
                textView.setTextSize(TypedValue.COMPLEX_UNIT_PX, scaledSize);
            }
        } else if (view instanceof ViewGroup) {
            ViewGroup viewGroup = (ViewGroup) view;
            for (int i = 0; i < viewGroup.getChildCount(); i++) {
                applyScalingToView(viewGroup.getChildAt(i));
            }
        }
    }

    private void updateDrawLayout() {
        UserInfo userInfo = UserUtils.getUserInfo();
        if (userInfo != null) {
            mUserNameTv.setText(userInfo.getUserName());
            ImageLoaders.with(getContext())
                    .load(userInfo.getAvatar())
                    .override(Target.SIZE_ORIGINAL, Target.SIZE_ORIGINAL)
                    .placeholder(R.drawable.avatar_placeholder_drawable)
                    .into(mAvatarImg);
        } else {
            mUserNameTv.setText("请先登录");
            mAvatarImg.setImageResource(R.drawable.default_avatar_drawable);
        }
        refreshDayNightItem();
    }

    @Override
    public void onClick(View v) {
        switch (v.getId()) {
            case R.id.avatar_img:
            case R.id.user_name_tv:
                if (UserUtils.isLogin()) {
                    UserHomeActivity.open(UserUtils.getUserInfo().getUserName(), this, null, UserUtils.getUserInfo().getAvatar());
                } else {
                    Navigator.from(this).to(LoginActivity.class).start();
                }
                mDrawerLayout.closeDrawers();
                break;
            case R.id.check_in_progress_btn:
                if (!UserUtils.isLogin()) {
                    toast("请先登录!");
                    return;
                }
                if (mCheckInPresenter == null) {
                    toast("签到信息加载中，请稍后...");
                    return;
                }
                if (mCheckInBtn.isNormal()) {
                    mCheckInPresenter.checkIn(true);
                } else if (mCheckInBtn.isFinished()) {
                    toast("已连续签到" + mCheckInPresenter.checkInDays() + "天");
                } else {
                    toast("正在签到请稍后...");
                }
                break;
        }
    }

    private int getCurrentTab() {
        return mSlidingTabLayout.getCurrentTab();
    }

    @Override
    protected boolean handleBackPressed() {
        if (mDrawerLayout.isDrawerOpen(GravityCompat.START)) {
            mDrawerLayout.closeDrawer(GravityCompat.START);
            return true;
        }

        if (!isBackableEmpty()) {
            return super.handleBackPressed();
        }

        if (mXnaSubTabMenu != null && mXnaSubTabMenu.isShowing()) {
            mXnaSubTabMenu.hide();
            return true;
        }
        if (mStarSubTabMenu != null && mStarSubTabMenu.isShowing()) {
            mStarSubTabMenu.hide();
            return true;
        }
        if (getCurrentTab() != 0) {
            mSlidingTabLayout.setCurrentTab(0);
            return true;
        }
        if (mFilterMenu != null && mFilterMenu.isShowing()) {
            mFilterMenu.hide();
            return true;
        }
        return false;
    }

    @Override
    protected boolean hasCustomBackHandling() {
        return (mDrawerLayout != null
                && mDrawerLayout.isDrawerOpen(GravityCompat.START))
                || (mSlidingTabLayout != null && getCurrentTab() != 0)
                || (mFilterMenu != null && mFilterMenu.isShowing())
                || (mXnaSubTabMenu != null && mXnaSubTabMenu.isShowing())
                || (mStarSubTabMenu != null && mStarSubTabMenu.isShowing());
    }

    @Override
    public void updateUnReadMsg(int position, int count) {
        if (count <= 0) {//hide
            mSlidingTabLayout.hideMsg(position);
        } else {
            mSlidingTabLayout.showMsg(position, count);
            //config sliding msgview
            float padding = getResources().getDimension(R.dimen.mediumTextSize) / 2f;
            mSlidingTabLayout.setMsgMargin(1, padding * 0.92f, padding * 0.28f);
            MsgView msgView = mSlidingTabLayout.getMsgView(1);
            float textSize = getResources().getDimension(R.dimen.tinyTextSize);
            msgView.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize);
            RelativeLayout.LayoutParams lp = (RelativeLayout.LayoutParams) msgView.getLayoutParams();
            lp.width = Math.round(textSize * (count + "").length() * 1.5f);
            lp.height = Math.round(textSize * 1.5f);
            msgView.setLayoutParams(lp);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        isAlive = true;
        ViewUtils.configToolbarScroll(mToolbar);
        WebViewWarmup.warmWhenIdle();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        isAlive = false;
        if (mDeferredStartupRunnable != null && mViewPager != null) {
            mViewPager.removeCallbacks(mDeferredStartupRunnable);
        }
        if (mVshareCheckDisposable != null) {
            mVshareCheckDisposable.dispose();
        }
        Bus.unRegister(this);
    }

    private Fragment getCurrentFragment() {
        int pos = getCurrentTab();
        switch (pos) {
            case 0:
                return mNewsFragment;
            case 1:
                return mMsgFragment;
            case 2:
                return mXnaFragment;
            case 3:
                return mStarFragment;
        }
        return null;
    }

    @Override
    public FollowProgressBtn checkInBtn() {
        return mCheckInBtn;
    }

    @Override
    public void onTabSelect(int position) {
        if (mViewModel != null) {
            mViewModel.setTab(position);
        }
        L.d("onTabSelect");
        if (position != 0 && mFilterMenu != null && mFilterMenu.isShowing()) {
            mFilterMenu.hide();
        }
        if (position != 2 && mXnaSubTabMenu != null && mXnaSubTabMenu.isShowing()) {
            mXnaSubTabMenu.hide();
        }
        if (position != 3 && mStarSubTabMenu != null && mStarSubTabMenu.isShowing()) {
            mStarSubTabMenu.hide();
        }
        mTab1ArrowView.setColorFilter(Theme.getColor(position == 0
                ? R.attr.tablayout_selected_color : R.attr.tablayout_unselected_color, this));
        if (mXnaArrowView != null) {
            mXnaArrowView.setColorFilter(Theme.getColor(position == 2
                    ? R.attr.tablayout_selected_color : R.attr.tablayout_unselected_color, this));
        }
        if (mStarArrowView != null) {
            mStarArrowView.setColorFilter(Theme.getColor(position == 3
                    ? R.attr.tablayout_selected_color : R.attr.tablayout_unselected_color, this));
        }
        refreshBackCallback();
    }

    @Override
    public void onTabReselect(int position) {
        L.d("onTabReSelect");
        if (position == 0) {
            if (mXnaSubTabMenu != null && mXnaSubTabMenu.isShowing()) {
                mXnaSubTabMenu.hide();
            }
            if (mFilterMenu == null) {
                mFilterMenu = new HomeFilterMenu(mTabMenuContainer, mTab1View, mTab1ArrowView);
                mFilterMenu.setOnItemClickListner(this);
                mFilterMenu.setOnVisibilityChangedListener(this::refreshBackCallback);
            }
            mFilterMenu.toggle();
        } else if (position == 2) {
            if (mFilterMenu != null && mFilterMenu.isShowing()) {
                mFilterMenu.hide();
            }
            if (mXnaSubTabMenu == null) {
                mXnaSubTabMenu = new XnaSubTabMenu(
                        mTabMenuContainer, mXnaTabView, mXnaArrowView);
                mXnaSubTabMenu.setOnVisibilityChangedListener(this::refreshBackCallback);
                mXnaSubTabMenu.setOnSubTabSelectedListener(value -> {
                    if (mXnaFragment != null) {
                        mXnaFragment.selectSubTab(value);
                    }
                });
            }
            mXnaSubTabMenu.toggle();
        } else if (position == 3) {
            if (mFilterMenu != null && mFilterMenu.isShowing()) {
                mFilterMenu.hide();
            }
            if (mXnaSubTabMenu != null && mXnaSubTabMenu.isShowing()) {
                mXnaSubTabMenu.hide();
            }
            if (mStarSubTabMenu == null) {
                mStarSubTabMenu = new StarSubTabMenu(mTabMenuContainer, mStarArrowView);
                mStarSubTabMenu.setOnVisibilityChangedListener(this::refreshBackCallback);
                mStarSubTabMenu.setOnSubTabSelectedListener(value -> {
                    if (mStarFragment != null) {
                        mStarFragment.selectSubTab(value);
                    }
                });
            }
            mStarSubTabMenu.toggle();
        }
    }

    @Override
    public void onXnaSubTabChanged(String value) {
        if (mXnaTabView != null) {
            mXnaTabView.setText(XnaTabFragment.SUB_TAB_NODES.equals(value) ? "节点" : "VXNA");
        }
    }

    @Override
    public void onMenuItemClicked(TabInfo tabInfo) {
        ChangeTabTypeDelegate delegate = mNewsFragment;
        delegate.changeTabType(tabInfo);
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    public void onTextSizeChanged(TextSizeChangeEvent event) {
        recreate();
    }


    public interface ChangeTabTypeDelegate {
        void changeTabType(TabInfo tabInfo);
    }

    private class SlidePagerAdapter extends FragmentPagerAdapter {

        public SlidePagerAdapter(FragmentManager fm) {
            super(fm);
        }

        @Override
        public Fragment getItem(int position) {
            Fragment fragment = null;
            BaseHomeFragment.RestoreData restoreData;
            switch (position) {
                case 0:
                    restoreData = (BaseHomeFragment.RestoreData) getIntent().getSerializableExtra(PAGE_ONE_DATA);
                    NewsFragment newsFragment = NewsFragment.newInstance(restoreData);
                    newsFragment.setUpdateUnReadMsgDelegate(MainActivity.this);
                    fragment = newsFragment;
                    break;
                case 1:
                    restoreData = (BaseHomeFragment.RestoreData) getIntent().getSerializableExtra(PAGE_TWO_DATA);
                    MsgFragment msgFragment = MsgFragment.newInstance(restoreData);
                    msgFragment.setUpdateUnReadMsgDelegate(MainActivity.this);
                    fragment = msgFragment;
                    break;
                case 2:
                    restoreData = (BaseHomeFragment.RestoreData) getIntent().getSerializableExtra(PAGE_THREE_DATA);
                    fragment = XnaTabFragment.newInstance(restoreData);
                    break;
                case 3:
                    fragment = StarTabFragment.newInstance(
                            getIntent().getSerializableExtra(PAGE_FOUR_DATA));
                    break;
            }
            return fragment;
        }

        @Override
        public Object instantiateItem(ViewGroup container, int position) {
            Fragment fragment = (Fragment) super.instantiateItem(container, position);
            switch (position) {
                case 0:
                    mNewsFragment = (NewsFragment) fragment;
                    break;
                case 1:
                    mMsgFragment = (MsgFragment) fragment;
                    break;
                case 2:
                    mXnaFragment = (XnaTabFragment) fragment;
                    break;
                case 3:
                    mStarFragment = (StarTabFragment) fragment;
                    break;
            }
            return fragment;
        }

        @Override
        public int getCount() {
            return TAB_TITLES.length;
        }
    }

    ;
}
