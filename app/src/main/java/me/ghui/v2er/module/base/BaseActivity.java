package me.ghui.v2er.module.base;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.Bundle;
import android.os.Build;

import androidx.annotation.CallSuper;
import androidx.annotation.ColorInt;
import androidx.annotation.LayoutRes;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.activity.EdgeToEdge;

import com.google.android.material.appbar.AppBarLayout;

import androidx.fragment.app.Fragment;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import com.r0adkll.slidr.model.SlidrInterface;
import com.trello.rxlifecycle3.LifecycleTransformer;


import javax.inject.Inject;

import io.reactivex.ObservableTransformer;
import me.ghui.v2er.util.Theme;
import me.ghui.v2er.R;
import me.ghui.v2er.bus.Bus;
import me.ghui.v2er.general.App;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.general.SlideBackManager;
import me.ghui.v2er.injector.component.AppComponent;
import me.ghui.v2er.module.home.MainActivity;
import me.ghui.v2er.module.login.LoginActivity;
import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.util.RxUtils;
import me.ghui.v2er.util.ThemeModeController;
import me.ghui.v2er.util.UserUtils;
import me.ghui.v2er.util.Utils;
import me.ghui.v2er.util.Voast;
import me.ghui.v2er.widget.BaseToolBar;
import me.ghui.v2er.widget.LoadMoreRecyclerView;
import me.ghui.v2er.widget.MaxWidthFrameLayout;

/**
 * Created by ghui on 05/03/2017.
 */

public abstract class BaseActivity<T extends BaseContract.IPresenter> extends RxActivity implements BaseContract.IView,
        IBindToLife, IBackHandler, BaseToolBar.OnDoubleTapListener {
    public static long FIRST_LOADING_DELAY = 100;
    public static final String EXTRA_DISABLE_SLIDE_BACK = "extra_disable_slide_back";
    @Inject
    public T mPresenter;
    protected FrameLayout mRootView;
    protected FrameLayout mStateHost;
    protected ViewGroup mContentView;
    protected View mContentRoot;
    @Nullable
    protected BaseToolBar mToolbar;
    protected AppBarLayout mToolbarWrapper;
    @Nullable
    protected SlidrInterface mSlidrInterface;
    private BackStackController mBackStackController;
    private LoadingController mLoadingController;
    private StateViewDelegate mStateViewDelegate;
    private ErrorUiDelegate mErrorUiDelegate;
    private final Handler mUiHandler = new Handler(Looper.getMainLooper());


    protected static String KEY(String key) {
        return Utils.KEY(key);
    }

    public void setFirstLoadingDelay(long delay) {
        if (mLoadingController != null) {
            mLoadingController.setFirstLoadingDelay(delay);
        }
    }

    /**
     * bind a layout resID to the content of this page
     *
     * @return layout res id
     */
    @LayoutRes
    protected abstract int attachLayoutRes();

    /**
     * Set a default Toolbar, if you don't want certain page to have a toolbar,
     * just return null;
     * The toolbar must has a id and value is : inner_toolbar
     *
     * @return
     */
    protected BaseToolBar attachToolbar() {
        int layoutId = attachToolBar() == 0 ? R.layout.appbar_wrapper_toolbar : attachToolBar();
        mToolbarWrapper = (AppBarLayout) getLayoutInflater().inflate(layoutId, null);
        return (BaseToolBar) mToolbarWrapper.findViewById(R.id.inner_toolbar);
    }

    @LayoutRes
    protected int attachToolBar() {
        return 0;
    }

    /**
     * config toolbar here
     */
    protected void configToolBar(BaseToolBar toolBar) {
        if (toolBar == null) return;
        toolBar.setTitle(getTitle());
        toolBar.setNavigationOnClickListener(view -> {
            if (isTaskRoot()) finishToHome();
            else getOnBackPressedDispatcher().onBackPressed();
        });
        toolBar.setOnDoubleTapListener(this);
    }

    @Override
    public boolean onToolbarDoubleTaped() {
        RecyclerView recyclerView = $(R.id.base_recyclerview);
        if (recyclerView != null) {
            // todo
//            recyclerView.smoothScrollToPosition(0);
            recyclerView.scrollToPosition(0);
            return true;
        }
        return false;
    }

    protected void setTitle(String title, String subTitle) {
        if (mToolbar != null) {
            mToolbar.setTitle(title);
            mToolbar.setSubtitle(subTitle);
        }
    }

    protected void setTitle(String title) {
        setTitle(title, null);
    }

    /**
     * if you want to support ptr, then attach a PtrHandler to it
     *
     * @return PtrHandler
     */
    protected SwipeRefreshLayout.OnRefreshListener attachOnRefreshListener() {
        return null;
    }

    @Override
    public void handleBackable(IBackable backable) {
        if (mBackStackController != null) {
            mBackStackController.handleBackable(backable);
        }
    }

    @Override
    public IBackable popBackable(IBackable backable) {
        if (mBackStackController != null) {
            mBackStackController.popBackable(backable);
        }
        return backable;
    }

    protected boolean hasCustomBackHandling() {
        return false;
    }

    protected void refreshBackCallback() {
        if (mBackStackController != null) {
            mBackStackController.refresh();
        }
    }

    protected boolean handleBackPressed() {
        return mBackStackController != null && mBackStackController.pop();
    }

    protected boolean isBackableEmpty() {
        return mBackStackController == null || mBackStackController.isEmpty();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        Bus.unregisterIfNeeded(this);
        if (mBackStackController != null) {
            mBackStackController.clear();
        }
        if (mLoadingController != null) {
            mLoadingController.clear();
        }
        mUiHandler.removeCallbacksAndMessages(null);
    }

    /**
     * push a fragment to the fragment stack
     *
     * @param fragment
     */
    public void pushFragment(Fragment fragment) {
        getSupportFragmentManager().beginTransaction()
                .add(mRootView.getId(), fragment)
                .addToBackStack(null)
                .commitAllowingStateLoss();
    }

    /**
     * just add a fragment to the top of the activity, unbackable
     *
     * @param fragment
     */
    public void addFragment(Fragment fragment) {
        getSupportFragmentManager().beginTransaction()
                .add(mRootView.getId(), fragment)
                .commitAllowingStateLoss();
    }

    /**
     * init Dagger2 injector
     */
    protected void startInject() {

    }

    /**
     * parse the intent extra data
     */
    protected void parseExtras(Intent intent) {

    }

    /**
     * init views in this page
     */
    protected void init() {

    }

    /**
     * Bind child views through generated ViewBinding classes.
     */
    protected void bindViews() {

    }


    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mBackStackController = new BackStackController(new BackStackController.Host() {
            @Override
            public boolean hasCustomBackHandling() {
                return BaseActivity.this.hasCustomBackHandling();
            }

            @Override
            public boolean handleBackPressed() {
                return BaseActivity.this.handleBackPressed();
            }
        });
        mBackStackController.attach(this, getOnBackPressedDispatcher());
        mErrorUiDelegate = new ErrorUiDelegate(new ErrorUiDelegate.Host() {
            @Override
            public Context getContext() {
                return BaseActivity.this;
            }

            @Override
            public android.app.Activity getActivity() {
                return BaseActivity.this;
            }

            @Override
            public void toast(String message) {
                BaseActivity.this.toast(message);
            }

            @Override
            public void hideLoading() {
                BaseActivity.this.hideLoading();
            }

            @Override
            public void showErrorState(String message, Runnable retryAction) {
                BaseActivity.this.showErrorState(message, retryAction);
            }

            @Override
            public void retry() {
                if (mPresenter != null) {
                    mPresenter.start();
                }
            }

            @Override
            public boolean hasContent() {
                return BaseActivity.this.hasContent();
            }

            @Override
            public boolean supportShareElement() {
                return BaseActivity.this.supportShareElement();
            }

            @Override
            public void startPostponedTransition() {
                BaseActivity.this.startPostponedEnterTransition();
            }

            @Override
            public void onLoginExpired(String message) {
                handleNotLoginError(0, message);
            }
        });
        edge2edge();
        Bus.registerIfNeeded(this);
        setContentView(onCreateRootView());
        mStateViewDelegate = new StateViewDelegate(attachStateViewHost());
        mLoadingController = new LoadingController(new LoadingController.Host() {
            @Override
            public ViewGroup root() {
                return mRootView;
            }

            @Override
            public SwipeRefreshLayout ptrLayout() {
                return getPtrLayout();
            }

            @Override
            public View createLoadingView() {
                return onCreateLoadingView();
            }

            @Override
            public void onLoadingViewCreated(View view) {
            }
        });
        mLoadingController.setFirstLoadingDelay(FIRST_LOADING_DELAY);
        applyWindowInsets();
        if (supportSlideBack()) {
            mRootView.post(() -> {
                if (isFinishing() || isDestroyed()) {
                    return;
                }
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                        && !SlideBackManager.isGestureNavigation(this)
                        && !SlideBackManager.isGestureNavigationEnabled(this)) {
                    mSlidrInterface = configSlideBack();
                }
            });
        }
        bindViews();
        startInject();
        parseExtras(getIntent());
        if (supportShareElement()) {
            postponeEnterTransition();
        }
        configToolBar(mToolbar);
        init();
        autoLoad();
        refreshBackCallback();
    }

    private void edge2edge() {
        EdgeToEdge.enable(this);
    }

    protected void applyWindowInsets() {
        InsetsController.apply(mRootView);
    }

    @Override
    @SuppressLint("GestureBackNavigation")
    public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            onToolbarDoubleTaped();
        }
        return super.onKeyLongPress(keyCode, event);
    }

    @Override
    @CallSuper
    protected void onResume() {
        super.onResume();
        ThemeModeController.refresh();
    }

    protected SlidrInterface configSlideBack() {
        return SlideBackManager.attach(this,
                () -> getOnBackPressedDispatcher().onBackPressed());
    }

    protected boolean supportSlideBack() {
        return !getIntent().getBooleanExtra(EXTRA_DISABLE_SLIDE_BACK, false);
    }

    protected boolean supportShareElement() {
        return false;
    }

    protected void autoLoad() {
        if (mPresenter != null) {
            mPresenter.start();
        }
    }

    protected void showEmptyState(String message) {
        mStateViewDelegate.showEmpty("暂无内容", message);
    }

    protected void showErrorState(String message, Runnable retryAction) {
        mStateViewDelegate.showError(message, retryAction);
    }

    protected void hideStateView() {
        mStateViewDelegate.hide();
    }

    protected ViewGroup attachStateViewHost() {
        return mStateHost;
    }

    protected boolean hasContent() {
        if (mContentRoot == null) {
            return true;
        }
        RecyclerView recyclerView = mContentRoot.findViewById(R.id.base_recyclerview);
        if (recyclerView == null) {
            return true;
        }
        RecyclerView.Adapter<?> adapter = recyclerView.getAdapter();
        if (adapter instanceof LoadMoreRecyclerView.Adapter) {
            return ((LoadMoreRecyclerView.Adapter<?>) adapter).getContentItemCount() > 0;
        }
        return adapter != null && adapter.getItemCount() > 0;
    }

    protected ViewGroup onCreateRootView() {
        if ((mToolbar = attachToolbar()) != null) {
            LinearLayout rootView = new LinearLayout(this);
            rootView.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            rootView.setOrientation(LinearLayout.VERTICAL);
            rootView.addView(mToolbarWrapper == null ? mToolbar : mToolbarWrapper, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            mContentView = rootView;
        }

        ViewGroup viewBelowToolbar;
        if (attachOnRefreshListener() != null) {
            SwipeRefreshLayout ptrLayout = new SwipeRefreshLayout(this);
            View content = getLayoutInflater().inflate(attachLayoutRes(), ptrLayout, false);
            ptrLayout.addView(content);
            ptrLayout.setOnRefreshListener(attachOnRefreshListener());
            mContentRoot = content;
            viewBelowToolbar = ptrLayout;
        } else {
            viewBelowToolbar = (ViewGroup) getLayoutInflater().inflate(attachLayoutRes(), null);
            mContentRoot = viewBelowToolbar;
        }

        mStateHost = new FrameLayout(this);
        mStateHost.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mStateHost.addView(viewBelowToolbar, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        if (mContentView != null) { //has toolbar
            mContentView.addView(mStateHost, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            mContentView = mStateHost;
            mContentView.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mRootView = new FrameLayout(this);
        mRootView.setId(R.id.act_root_view_framelayout);
        mRootView.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (useMaxContentWidth()) {
            MaxWidthFrameLayout contentContainer = new MaxWidthFrameLayout(this);
            contentContainer.addView(mContentView, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            FrameLayout.LayoutParams containerParams = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            containerParams.gravity = Gravity.CENTER_HORIZONTAL;
            mRootView.addView(contentContainer, containerParams);
        } else {
            mRootView.addView(mContentView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        mRootView.setBackgroundColor(pageColor());
        return mRootView;
    }

    protected boolean useMaxContentWidth() {
        return true;
    }

    @ColorInt
    protected int pageColor() {
        return Theme.getColor(R.attr.page_bg_color, this);
    }

    @Nullable
    protected SwipeRefreshLayout getPtrLayout() {
        if (attachOnRefreshListener() == null) return null;
        if (mStateHost == null || mStateHost.getChildCount() == 0) return null;
        return (SwipeRefreshLayout) mStateHost.getChildAt(0);
    }

    protected AppCompatActivity getActivity() {
        return this;
    }

    @Override
    public Context getContext() {
        return this;
    }

    protected AppComponent getAppComponent() {
        return App.get().getAppComponent();
    }

    protected View onCreateLoadingView() {
        View loadingView = LayoutInflater.from(this)
                .inflate(R.layout.base_loading_view, mRootView, false);
        mRootView.addView(loadingView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
        loadingView.bringToFront();
        return loadingView;
    }

    @Override
    public void showLoading() {
        mLoadingController.show();
    }

    @Override
    public void hideLoading() {
        mLoadingController.hide();
    }

    protected void toast(@StringRes int msgId) {
        toast(getString(msgId));
    }

    @Override
    public void toast(String msg) {
        Voast.show(msg);
    }

    public void toast(String msg, boolean isToastLong) {
        Voast.show(msg, isToastLong);
    }

    @Override
    public <K> LifecycleTransformer<K> bindToLife() {
        return bindToLifecycle();
    }

    @Override
    public <K> ObservableTransformer<K, K> rx() {
        return rx(this);
    }

    @Override
    public <K> ObservableTransformer<K, K> rx(int page) {
        return this.rx(page == 1 ? this : null);
    }

    @Override
    public <K> ObservableTransformer<K, K> rx(IViewLoading viewLoading) {
        return RxUtils.rxActivity(this, viewLoading);
    }

    @Override
    public void delay(long millisecond, Runnable runnable) {
        mUiHandler.postDelayed(runnable, millisecond);
    }

    protected void post(Runnable runnable) {
        delay(0, runnable);
    }

    protected void cancleRunnable(Runnable runnable) {
        mUiHandler.removeCallbacks(runnable);
    }

    @SuppressWarnings("unchecked")
    public <V extends View> V $(int id) {
        return (V) findViewById(id);
    }

    @Override
    public void handleError(GeneralError generalError) {
        mErrorUiDelegate.handle(generalError);
    }

    protected void handleNotLoginError(int errCode, String errorMsg) {
        toast(errorMsg);
        UserUtils.clearLogin();
        Navigator.from(getContext())
                .to(LoginActivity.class).start();
    }

    public void scheduleStartPostponedTransition(final View sharedElement) {
        if (sharedElement == null) return;
        sharedElement.getViewTreeObserver().addOnPreDrawListener(
                new ViewTreeObserver.OnPreDrawListener() {
                    @Override
                    public boolean onPreDraw() {
                        sharedElement.getViewTreeObserver().removeOnPreDrawListener(this);
                        startPostponedEnterTransition();
                        return true;
                    }
                });
    }

    protected void finishToHome() {
        if (!MainActivity.isAlive) {
            Navigator.from(getActivity())
                    .addFlag(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    .to(MainActivity.class).start();
        }
        super.finish();
    }

}
