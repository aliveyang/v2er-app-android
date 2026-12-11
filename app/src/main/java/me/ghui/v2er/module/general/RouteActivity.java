package me.ghui.v2er.module.general;

import android.app.Activity;
import android.content.pm.ShortcutManager;
import android.net.Uri;
import android.os.Bundle;
import androidx.annotation.Nullable;

import java.util.Locale;

import me.ghui.v2er.R;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.module.create.CreateTopicActivity;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.drawer.dailyhot.DailyHotActivity;
import me.ghui.v2er.module.drawer.star.StarActivity;
import me.ghui.v2er.module.home.MainActivity;
import me.ghui.v2er.network.UrlInterceptor;
import me.ghui.v2er.util.DarkModelUtils;

/**
 * Created by ghui on 30/06/2017.
 */

public class RouteActivity extends Activity {
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        initTheme();
        route();
        finish();
    }

    private void initTheme() {
        int dayNightMode = DarkModelUtils.getMode();
        switch (dayNightMode) {
            case DarkModelUtils.DARK_MODE:
                setTheme(R.style.NightTheme);
                break;
            case DarkModelUtils.DEFAULT_MODE:
            default:
                setTheme(R.style.DayTheme);
                break;
        }
    }

    private void route() {
        Uri rawData = getIntent().getData();
        if (rawData == null) {
            Navigator.from(this).to(MainActivity.class).start();
            return;
        }

        Uri data = rawData.normalizeScheme();
        String scheme = data.getScheme();
        if (scheme == null) {
            Navigator.from(this).to(MainActivity.class).start();
            return;
        }
        scheme = scheme.toLowerCase(Locale.ROOT);

        switch (scheme) {
            case "https":
            case "http":
                if (!UrlInterceptor.isAllowedDeepLink(data.getHost(), data.getPath())) {
                    return;
                }
                // TODO: 15/10/2017 black window when entered
                UrlInterceptor.openWapPage(data.toString(), this);
                return;
            case "v2er":
                v2erRoute(data);
                return;
        }
    }

    private void v2erRoute(Uri data) {
        String path = data.getPath();
        if (path == null) {
            Navigator.from(this).to(MainActivity.class).start();
            return;
        }
        switch (path) {
            case "/daily_hot":
                reportShortcutUsed("dailyHot");
                openShortcut(DailyHotActivity.class);
                break;
            case "/create_topic":
                reportShortcutUsed("newPost");
                openShortcut(CreateTopicActivity.class);
                break;
            case "/my_star":
                reportShortcutUsed("myStar");
                openShortcut(StarActivity.class);
                break;
        }
    }

    private void reportShortcutUsed(String id) {
        ShortcutManager manager = getSystemService(ShortcutManager.class);
        if (manager != null) {
            manager.reportShortcutUsed(id);
        }
    }

    private <T extends Activity> void openShortcut(Class<T> target) {
        Navigator.from(this)
                .to(target)
                .putExtra(BaseActivity.EXTRA_DISABLE_SLIDE_BACK, true)
                .start();
    }
}
