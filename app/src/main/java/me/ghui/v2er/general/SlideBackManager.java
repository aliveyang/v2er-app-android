package me.ghui.v2er.general;

import android.app.Activity;
import android.os.Build;
import android.provider.Settings;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.r0adkll.slidr.Slidr;
import com.r0adkll.slidr.model.SlidrConfig;
import com.r0adkll.slidr.model.SlidrInterface;
import com.r0adkll.slidr.model.SlidrListenerAdapter;

import me.ghui.v2er.R;

/**
 * Created by ghui on 18/09/2017.
 */

public class SlideBackManager {

    public static boolean isGestureNavigation(Activity activity) {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(
                activity.getWindow().getDecorView());
        if (insets == null) return true;
        androidx.core.graphics.Insets gestures = insets.getInsets(
                WindowInsetsCompat.Type.systemGestures());
        return gestures.left > 0 || gestures.right > 0;
    }

    public static boolean isGestureNavigationEnabled(Activity activity) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && Settings.Secure.getInt(activity.getContentResolver(),
                "navigation_mode", 2) == 2;
    }

    public static SlidrInterface attach(Activity activity, Runnable onClosed) {
        boolean edgeBack = !Pref.readBool(R.string.pref_key_fullscreen_back);
        SlidrConfig config = new SlidrConfig.Builder()
                .sensitivity(0.5f)
                .distanceThreshold(0.25f)
                .edge(edgeBack)
                .listener(new SlidrListenerAdapter() {
                    @Override
                    public boolean onSlideClosed() {
                        onClosed.run();
                        return true;
                    }
                })
                .build();
        return Slidr.attach(activity, config);
    }
}
