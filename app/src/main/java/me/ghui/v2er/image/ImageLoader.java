package me.ghui.v2er.image;

import android.content.Context;
import android.view.View;

import com.bumptech.glide.request.target.Target;

import me.ghui.v2er.general.GlideRequests;

/**
 * Thin image-loading boundary. Callers depend on this instead of the generated
 * Glide singleton so tests and future implementations can be swapped.
 */
public interface ImageLoader {
    GlideRequests with(Context context);

    GlideRequests with(View view);

    void clear(View view);

    void clear(Context context, Target<?> target);
}
