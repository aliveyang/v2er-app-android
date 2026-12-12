package me.ghui.v2er.image;

import android.content.Context;
import android.view.View;

import com.bumptech.glide.request.target.Target;

import me.ghui.v2er.general.App;
import me.ghui.v2er.general.GlideRequests;

/**
 * View-layer entry point for the injected image loader. Presenters can inject
 * {@link ImageLoader} directly; adapters and custom views use this facade.
 */
public final class ImageLoaders {

    private ImageLoaders() {
    }

    public static ImageLoader get() {
        return App.get().getAppComponent().imageLoader();
    }

    public static GlideRequests with(Context context) {
        return get().with(context);
    }

    public static GlideRequests with(View view) {
        return get().with(view);
    }

    public static void clear(Context context, Target<?> target) {
        get().clear(context, target);
    }

    public static void clear(View view) {
        get().clear(view);
    }
}
