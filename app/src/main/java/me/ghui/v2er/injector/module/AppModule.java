package me.ghui.v2er.injector.module;

import android.content.Context;

import javax.inject.Singleton;

import dagger.Module;
import dagger.Provides;
import me.ghui.v2er.image.GlideImageLoader;
import me.ghui.v2er.image.ImageLoader;
import me.ghui.v2er.network.APIService;
import me.ghui.v2er.network.APIs;

/**
 * Created by ghui on 25/03/2017.
 */

@Module
public class AppModule {
    Context context;

    public AppModule(Context context) {
        this.context = context;
    }

    @Provides
    @Singleton
    public Context provideContext() {
        return context;
    }

    @Provides
    @Singleton
    public APIs provideApis() {
        return APIService.get();
    }

    @Provides
    @Singleton
    public ImageLoader provideImageLoader() {
        return new GlideImageLoader();
    }

}
