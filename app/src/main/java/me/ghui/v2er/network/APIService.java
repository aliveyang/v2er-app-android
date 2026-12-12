package me.ghui.v2er.network;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import me.ghui.fruit.Fruit;
import me.ghui.fruit.converter.retrofit.FruitConverterFactory;
import me.ghui.retrofit.converter.GlobalConverterFactory;
import me.ghui.retrofit.converter.annotations.Html;
import me.ghui.retrofit.converter.annotations.Json;
import me.ghui.v2er.util.Check;
import okhttp3.OkHttpClient;
import retrofit2.Retrofit;
import retrofit2.adapter.rxjava2.RxJava2CallAdapterFactory;
import retrofit2.converter.gson.GsonConverterFactory;


/**
 * Created by ghui on 25/03/2017.
 */

public class APIService {
    public static final String WAP_USER_AGENT = HttpClientFactory.WAP_USER_AGENT;
    public static final String WEB_USER_AGENT = HttpClientFactory.WEB_USER_AGENT;
    public static final String UA_KEY = HttpClientFactory.UA_KEY;
    public static final long TIMEOUT_LENGTH = HttpClientFactory.API_TIMEOUT_SECONDS;
    private static APIs mAPI_SERVICE;
    private static Gson sGson;
    private static Fruit sFruit;
    private static WebkitCookieManagerProxy sCookieJar;


    public static void init() {
        if (mAPI_SERVICE == null) {
            Retrofit retrofit = new Retrofit.Builder()
                    .client(httpClient())
                    .addConverterFactory(GlobalConverterFactory
                            .create()
                            .add(FruitConverterFactory.create(fruit()), Html.class)
                            .add(GsonConverterFactory.create(gson()), Json.class))
                    .addCallAdapterFactory(RxJava2CallAdapterFactory.create())
                    .baseUrl(Constants.BASE_URL)
                    .build();
            mAPI_SERVICE = retrofit.create(APIs.class);
        }
    }

    public static APIs get() {
        return mAPI_SERVICE;
    }

    public static Gson gson() {
        if (sGson == null) {
            sGson = new GsonBuilder()
                    .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
                    .create();
        }
        return sGson;
    }

    public static Fruit fruit() {
        if (sFruit == null) {
            sFruit = new Fruit();
        }
        return sFruit;
    }

    public static OkHttpClient httpClient() {
        return HttpClientFactory.apiClient();
    }

    static String redactSensitiveLog(String message) {
        if (Check.isEmpty(message)) return message;
        String redacted = message.replaceAll(
                "(?i)\\b(password|passwd|pwd|pass|code|once|token|access_token"
                        + "|refresh_token|auth|authorization|csrf|csrf_token|nonce"
                        + "|secret|session|api_key|apikey)=([^&\\s]+)",
                "$1=<REDACTED>");
        redacted = redacted.replaceAll(
                "(?i)(\"(?:password|passwd|pwd|pass|code|once|token|access_token"
                        + "|refresh_token|auth|authorization|csrf|csrf_token|nonce"
                        + "|secret|session|api_key|apikey)\"\\s*:\\s*)"
                        + "(\"(?:\\\\.|[^\"\\\\])*\"|[^,}\\s]+)",
                "$1<REDACTED>");
        redacted = redacted.replaceAll(
                "(?i)(<input\\b[^>]*name\\s*=\\s*[\"'](?:password|passwd|pwd|pass|code|once"
                        + "|token|access_token|refresh_token|auth|authorization|csrf"
                        + "|csrf_token|nonce|secret|session|api_key|apikey)"
                        + "[\"'][^>]*value\\s*=\\s*[\"'])[^\"']*([\"'])",
                "$1<REDACTED>$2");
        return redacted.replaceAll(
                "(?i)(<input\\b[^>]*value\\s*=\\s*[\"'])[^\"']*"
                        + "([\"'][^>]*name\\s*=\\s*[\"'](?:password|passwd|pwd|pass|code|once"
                        + "|token|access_token|refresh_token|auth|authorization|csrf"
                        + "|csrf_token|nonce|secret|session|api_key|apikey)"
                        + "[\"'])",
                "$1<REDACTED>$2");
    }

    public static WebkitCookieManagerProxy cookieJar() {
        if (sCookieJar == null) {
//            sCookieJar = new PersistentCookieJar(new SetCookieCache(), new SharedPrefsCookiePersistor(App.get()));
            sCookieJar = new WebkitCookieManagerProxy();
        }
        return sCookieJar;
    }

}
