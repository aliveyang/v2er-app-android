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
import me.ghui.v2er.util.L;

import java.util.Arrays;
import java.util.List;

/**
 * Created by ghui on 05/03/2017.
 */

public class App extends Application {
    private static App sInstance;
    private AppComponent mAppComponent;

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
        APIService.init();
        initShortcuts();
    }

    private void rxjava() {
        RxJavaPlugins.setErrorHandler(e -> {
            L.e("globalHandler: " + e.getMessage());
//            V2er.capture("globalHandler: " + e.getMessage());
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
        } catch (RuntimeException e) {
            L.w("Failed to install dynamic shortcuts");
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
