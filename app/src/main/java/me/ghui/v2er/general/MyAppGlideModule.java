package me.ghui.v2er.general;

import android.content.Context;

import androidx.annotation.NonNull;

import com.bumptech.glide.Glide;
import com.bumptech.glide.GlideBuilder;
import com.bumptech.glide.Registry;
import com.bumptech.glide.annotation.GlideModule;
import com.bumptech.glide.integration.okhttp3.OkHttpUrlLoader;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.module.AppGlideModule;

import java.io.InputStream;

import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.ImageNetworkGuard;
import okhttp3.OkHttpClient;

/**
 * Created by ghui on 13/09/2017.
 */

@GlideModule
public class MyAppGlideModule extends AppGlideModule {
    
    @Override
    public boolean isManifestParsingEnabled() {
        return false;
    }

    @Override
    public void registerComponents(Context context, Glide glide, Registry registry) {
        OkHttpClient imageClient = APIService.httpClient().newBuilder()
                .dns(ImageNetworkGuard.INSTANCE)
                .addNetworkInterceptor(ImageNetworkGuard.INSTANCE)
                .build();
        OkHttpUrlLoader.Factory factory = new OkHttpUrlLoader.Factory(imageClient);
        registry.replace(GlideUrl.class, InputStream.class, factory);
    }

    @Override
    public void applyOptions(@NonNull  Context context, @NonNull  GlideBuilder builder) {
        super.applyOptions(context, builder);
//        builder.setDefaultRequestOptions(new RequestOptions()
//                .format(DecodeFormat.DEFAULT)
//        );
    }
}
