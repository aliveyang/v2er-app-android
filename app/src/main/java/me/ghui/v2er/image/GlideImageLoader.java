package me.ghui.v2er.image;

import android.content.Context;
import android.view.View;

import com.bumptech.glide.request.target.Target;

import me.ghui.v2er.general.GlideApp;
import me.ghui.v2er.general.GlideRequests;

public final class GlideImageLoader implements ImageLoader {

    @Override
    public GlideRequests with(Context context) {
        return GlideApp.with(context);
    }

    @Override
    public GlideRequests with(View view) {
        return GlideApp.with(view);
    }

    @Override
    public void clear(View view) {
        GlideApp.with(view).clear(view);
    }

    @Override
    public void clear(Context context, Target<?> target) {
        GlideApp.with(context).clear(target);
    }
}
