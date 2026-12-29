package me.ghui.v2er.v3.core.network.di

import dagger.BindsOptionalOf
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import me.ghui.v2er.v3.core.network.client.ApiClient
import me.ghui.v2er.v3.core.network.client.DefaultNetworkConfigProvider
import me.ghui.v2er.v3.core.network.client.HttpClientFactory
import me.ghui.v2er.v3.core.network.client.ImageClient
import me.ghui.v2er.v3.core.network.client.NetworkConfigProvider
import me.ghui.v2er.v3.core.network.client.UploadClient
import me.ghui.v2er.v3.core.network.client.V2erCookieJar
import me.ghui.v2er.v3.core.network.thirdparty.ImgurService
import me.ghui.v2er.v3.core.network.thirdparty.SoV2exService
import me.ghui.v2er.v3.core.network.thirdparty.VshareService
import me.ghui.v2er.v3.core.network.v2ex.V2exHtmlService
import me.ghui.v2er.v3.core.network.v2ex.V2exJsonService
import okhttp3.OkHttpClient
import java.util.Optional
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class NetworkModule {

    /**
     * Allows `:core:data` to bind its own [NetworkConfigProvider] without circular dependency,
     * while gracefully falling back to [DefaultNetworkConfigProvider] when absent.
     */
    @BindsOptionalOf
    abstract fun bindOptionalNetworkConfigProvider(): NetworkConfigProvider

    companion object {

        @Provides
        @Singleton
        fun provideJson(): Json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            coerceInputValues = true
            encodeDefaults = true
        }

        @Provides
        @Singleton
        fun provideV2erCookieJar(
            optionalProvider: Optional<NetworkConfigProvider>,
        ): V2erCookieJar {
            val provider = optionalProvider.orElse(DefaultNetworkConfigProvider)
            return V2erCookieJar(configProvider = provider)
        }

        @Provides
        @Singleton
        fun provideHttpClientFactory(
            optionalProvider: Optional<NetworkConfigProvider>,
            cookieJar: V2erCookieJar,
        ): HttpClientFactory {
            val provider = optionalProvider.orElse(DefaultNetworkConfigProvider)
            return HttpClientFactory(
                configProvider = provider,
                cookieJar = cookieJar,
            )
        }

        @Provides
        @Singleton
        @ApiClient
        fun provideApiClient(factory: HttpClientFactory): OkHttpClient = factory.apiClient

        @Provides
        @Singleton
        @ImageClient
        fun provideImageClient(factory: HttpClientFactory): OkHttpClient = factory.imageClient

        @Provides
        @Singleton
        @UploadClient
        fun provideUploadClient(factory: HttpClientFactory): OkHttpClient = factory.uploadClient

        @Provides
        @Singleton
        fun provideV2exHtmlService(@ApiClient client: OkHttpClient): V2exHtmlService =
            V2exHtmlService(client = client)

        @Provides
        @Singleton
        fun provideV2exJsonService(
            @ApiClient client: OkHttpClient,
            json: Json,
            optionalProvider: Optional<NetworkConfigProvider>,
        ): V2exJsonService = V2exJsonService(
            client = client,
            json = json,
            configProvider = optionalProvider.orElse(DefaultNetworkConfigProvider),
        )

        @Provides
        @Singleton
        fun provideSoV2exService(
            @ApiClient client: OkHttpClient,
            json: Json,
        ): SoV2exService = SoV2exService(client = client, json = json)

        @Provides
        @Singleton
        fun provideImgurService(
            @UploadClient client: OkHttpClient,
            json: Json,
        ): ImgurService = ImgurService(uploadClient = client, json = json)

        @Provides
        @Singleton
        fun provideVshareService(
            @ApiClient client: OkHttpClient,
            json: Json,
        ): VshareService = VshareService(client = client, json = json)
    }
}
