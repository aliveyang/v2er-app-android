package me.ghui.v2er.general;

import android.app.Application;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.net.Uri;

import androidx.annotation.Nullable;

import com.orhanobut.logger.AndroidLogAdapter;
import com.orhanobut.logger.FormatStrategy;
import com.orhanobut.logger.Logger;
import com.orhanobut.logger.PrettyFormatStrategy;

import io.reactivex.plugins.RxJavaPlugins;
import me.ghui.v2er.BuildConfig;
import me.ghui.v2er.R;
import me.ghui.v2er.injector.component.AppComponent;
import me.ghui.v2er.injector.component.DaggerAppComponent;
import me.ghui.v2er.injector.module.AppModule;
import me.ghui.v2er.module.general.RouteActivity;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.ConnectionHealthMonitor;
import me.ghui.v2er.network.NetworkConfig;
import me.ghui.v2er.network.NetworkConfigStore;
import me.ghui.v2er.util.L;
import me.ghui.v2er.util.ThemeModeController;
import me.ghui.v2er.util.CacheEpochStore;
import me.ghui.v2er.module.home.NewsCache;
import me.ghui.v2er.module.topic.TopicCache;

import java.util.Arrays;
import java.util.List;

import io.reactivex.schedulers.Schedulers;

/**
 * Created by ghui on 05/03/2017.
 */

public class App extends Application {
    private static final String PREF_SHORTCUT_VERSION = "dynamic_shortcut_version";
    private static App sInstance;
    private AppComponent mAppComponent;
    private int mCookieTransition = -1;

    public static App get() {
        return sInstance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        init();
    }

    private void init() {
        sInstance = this;
        mAppComponent = DaggerAppComponent.builder().appModule(new AppModule(sInstance))
                .build();
        rxjava();
        initLogger();
        CacheEpochStore.init(this);
        NetworkConfigStore.init(this);
        NetworkConfigStore.addListener(new NetworkConfigStore.Listener() {
            @Override
            public void beforeNetworkConfigChanged(NetworkConfig oldConfig,
                                                   NetworkConfig newConfig) {
                boolean mirrorChanged =
                        !oldConfig.mirrorOrigin.equals(newConfig.mirrorOrigin);
                mCookieTransition = APIService.cookieJar()
                        .beginNetworkConfigChange(mirrorChanged);
            }

            @Override
            public void onNetworkConfigChanged(NetworkConfig oldConfig,
                                               NetworkConfig newConfig) {
                CacheEpochStore.advanceAll(App.this);
                NewsCache.clearAllWithoutAdvance(App.this);
                TopicCache.clearAllWithoutAdvance(App.this);
                boolean mirrorChanged =
                        !oldConfig.mirrorOrigin.equals(newConfig.mirrorOrigin);
                if (mirrorChanged) {
                    final int transition = mCookieTransition;
                    Schedulers.single().scheduleDirect(() -> {
                        try {
                            okhttp3.HttpUrl oldMirror = oldConfig.mirrorUrl();
                            if (oldMirror != null) {
                                APIService.cookieJar().expireCookies(oldMirror);
                            }
                            okhttp3.HttpUrl newMirror = newConfig.mirrorUrl();
                            if (newMirror != null) {
                                APIService.cookieJar().syncCookiesToMirror(newMirror);
                            }
                        } finally {
                            APIService.cookieJar()
                                    .finishNetworkConfigChange(transition);
                        }
                    });
                }
            }
        });
        APIService.init();
        okhttp3.HttpUrl initialMirror = NetworkConfigStore.get().mirrorUrl();
        if (initialMirror != null) {
            Schedulers.single().scheduleDirect(() ->
                    APIService.cookieJar().syncCookiesToMirror(initialMirror));
        }
        ConnectionHealthMonitor.install(this);
        ThemeModeController.apply();
        Schedulers.io().scheduleDirect(this::initShortcuts);
    }

    private void rxjava() {
        RxJavaPlugins.setErrorHandler(e -> {
            L.e("globalHandler: " + e.getMessage());
        });
    }

    private void initLogger() {
        FormatStrategy formatStrategy = PrettyFormatStrategy.newBuilder()
                .showThreadInfo(false)  // (Optional) Whether to show thread info or not. Default true
                .methodCount(0)         // (Optional) How many method line to show. Default 2
                .methodOffset(7)        // (Optional) Hides internal method calls up to offset. Default 5
                .tag("V2er.Log")   // (Optional) Global tag for every log. Default PRETTY_LOGGER
                .build();
        Logger.addLogAdapter(new AndroidLogAdapter(formatStrategy) {
            @Override
            public boolean isLoggable(int priority, @Nullable String tag) {
                return BuildConfig.DEBUG;
            }
        });
    }

    private void initShortcuts() {
        ShortcutManager manager = getSystemService(ShortcutManager.class);
        if (manager == null) return;
        try {
            if (Pref.readInt(PREF_SHORTCUT_VERSION, -1) == BuildConfig.VERSION_CODE
                    && hasAllShortcuts(manager)) {
                return;
            }
            List<ShortcutInfo> shortcuts = Arrays.asList(
                    buildShortcut("dailyHot", R.string.shortcuts_daily_hot,
                            R.drawable.ic_shortcuts_hot,
                            "v2er://me.ghui.v2er/daily_hot", 0),
                    buildShortcut("myStar", R.string.shortcuts_star,
                            R.drawable.ic_shortcuts_star,
                            "v2er://me.ghui.v2er/my_star", 1),
                    buildShortcut("newPost", R.string.shortcuts_new_post,
                            R.drawable.ic_shortcuts_new,
                            "v2er://me.ghui.v2er/create_topic", 2)
            );
            manager.setDynamicShortcuts(shortcuts);
            Pref.save(PREF_SHORTCUT_VERSION, BuildConfig.VERSION_CODE);
        } catch (RuntimeException e) {
            L.w("Failed to install dynamic shortcuts");
        }
    }

    private boolean hasAllShortcuts(ShortcutManager manager) {
        try {
            List<ShortcutInfo> current = manager.getDynamicShortcuts();
            if (current == null || current.size() < 3) return false;
            boolean dailyHot = false;
            boolean myStar = false;
            boolean newPost = false;
            for (ShortcutInfo info : current) {
                String id = info.getId();
                dailyHot |= "dailyHot".equals(id);
                myStar |= "myStar".equals(id);
                newPost |= "newPost".equals(id);
            }
            return dailyHot && myStar && newPost;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private ShortcutInfo buildShortcut(String id, int labelRes, int iconRes,
                                       String uri, int rank) {
        Intent intent = new Intent(this, RouteActivity.class)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse(uri));
        String label = getString(labelRes);
        return new ShortcutInfo.Builder(this, id)
                .setShortLabel(label)
                .setLongLabel(label)
                .setIcon(Icon.createWithResource(this, iconRes))
                .setIntent(intent)
                .setRank(rank)
                .build();
    }

    public AppComponent getAppComponent() {
        return mAppComponent;
    }

}
