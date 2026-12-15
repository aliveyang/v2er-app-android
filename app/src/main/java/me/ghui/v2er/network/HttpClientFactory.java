package me.ghui.v2er.network;

import java.util.concurrent.TimeUnit;

import io.reactivex.schedulers.Schedulers;

import me.ghui.v2er.network.imgur.ImgurConstants;
import me.ghui.v2er.util.Check;
import okhttp3.OkHttpClient;
import okhttp3.ConnectionPool;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Central place for the three OkHttp presets used by the app. Each preset keeps
 * its own cookie, logging and DNS semantics.
 */
public final class HttpClientFactory {

    public static final String WAP_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; V2er) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    public static final String WEB_USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7; V2er) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    public static final String UA_KEY = "user-agent";
    public static final long API_CONNECT_TIMEOUT_SECONDS = 10;
    public static final long API_READ_TIMEOUT_SECONDS = 12;
    public static final long API_WRITE_TIMEOUT_SECONDS = 12;
    public static final long API_CALL_TIMEOUT_SECONDS = 25;
    public static final long API_TIMEOUT_SECONDS = API_READ_TIMEOUT_SECONDS;
    public static final long IMAGE_CONNECT_TIMEOUT_SECONDS = 10;
    public static final long IMAGE_READ_TIMEOUT_SECONDS = 15;
    public static final long IMAGE_WRITE_TIMEOUT_SECONDS = 15;
    public static final long IMAGE_CALL_TIMEOUT_SECONDS = 30;
    public static final long IMAGE_TIMEOUT_SECONDS = IMAGE_READ_TIMEOUT_SECONDS;

    private static volatile OkHttpClient sApiClient;
    private static volatile OkHttpClient sImageClient;
    private static volatile OkHttpClient sUploadClient;

    private HttpClientFactory() {
    }

    public static OkHttpClient apiClient() {
        OkHttpClient client = sApiClient;
        if (client == null) {
            synchronized (HttpClientFactory.class) {
                client = sApiClient;
                if (client == null) {
                    ConnectionPool connectionPool = new ConnectionPool();
                    OkHttpClient.Builder builder = new OkHttpClient.Builder()
                            .connectTimeout(API_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .readTimeout(API_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .writeTimeout(API_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .callTimeout(API_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .cookieJar(APIService.cookieJar())
                            .proxySelector(DynamicNetwork.PROXY_SELECTOR)
                            .dns(DynamicNetwork.DNS)
                            .retryOnConnectionFailure(false)
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .connectionPool(connectionPool)
                            .addInterceptor(new SiteRequestInterceptor())
                            .addInterceptor(new UaInterceptor())
                            .addInterceptor(new IdempotentRetryInterceptor());
                    okhttp3.Interceptor logging = NetworkLogging.bodyInterceptor();
                    if (logging != null) {
                        builder.addInterceptor(logging);
                    }
                    client = builder.build();
                    sApiClient = client;
                }
            }
        }
        return client;
    }

    public static OkHttpClient imageClient() {
        OkHttpClient client = sImageClient;
        if (client == null) {
            synchronized (HttpClientFactory.class) {
                client = sImageClient;
                if (client == null) {
                    client = new OkHttpClient.Builder()
                            .connectTimeout(IMAGE_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .readTimeout(IMAGE_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .writeTimeout(IMAGE_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .callTimeout(IMAGE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(false)
                            .followRedirects(false)
                            .followSslRedirects(false)
                            .proxySelector(DynamicNetwork.PROXY_SELECTOR)
                            .dns(DynamicNetwork.IMAGE_DNS)
                            .addInterceptor(new SiteRequestInterceptor())
                            .addInterceptor(ImageNetworkGuard.INSTANCE)
                            .build();
                    sImageClient = client;
                }
            }
        }
        return client;
    }

    public static OkHttpClient uploadClient() {
        OkHttpClient client = sUploadClient;
        if (client == null) {
            synchronized (HttpClientFactory.class) {
                client = sUploadClient;
                if (client == null) {
                    OkHttpClient.Builder builder = new OkHttpClient.Builder()
                            .connectTimeout(ImgurConstants.UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .writeTimeout(ImgurConstants.UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .readTimeout(ImgurConstants.UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                            .retryOnConnectionFailure(false)
                            .proxySelector(DynamicNetwork.PROXY_SELECTOR)
                            .dns(DynamicNetwork.DNS)
                            .addInterceptor(new NetworkContextInterceptor());
                    okhttp3.Interceptor logging = NetworkLogging.basicInterceptor();
                    if (logging != null) {
                        builder.addInterceptor(logging);
                    }
                    client = builder.build();
                    sUploadClient = client;
                }
            }
        }
        return client;
    }

    public static void evictIdleConnections() {
        OkHttpClient api = sApiClient;
        if (api != null) {
            api.connectionPool().evictAll();
        }
        OkHttpClient image = sImageClient;
        if (image != null) {
            image.connectionPool().evictAll();
        }
        OkHttpClient upload = sUploadClient;
        if (upload != null) {
            upload.connectionPool().evictAll();
        }
        DynamicNetwork.evictIdleConnections();
    }

    public static void onNetworkConfigChanged() {
        Schedulers.io().scheduleDirect(HttpClientFactory::evictIdleConnections);
        Schedulers.io().scheduleDirect(
                HttpClientFactory::evictIdleConnections, 35, TimeUnit.SECONDS);
    }

    static Request withUserAgent(Request request) {
        if (Check.isEmpty(request.header(UA_KEY))) {
            return request.newBuilder().addHeader(UA_KEY, WAP_USER_AGENT).build();
        }
        return request;
    }

    private static final class UaInterceptor implements okhttp3.Interceptor {
        @Override
        public Response intercept(Chain chain) throws java.io.IOException {
            return chain.proceed(withUserAgent(chain.request()));
        }
    }
}
