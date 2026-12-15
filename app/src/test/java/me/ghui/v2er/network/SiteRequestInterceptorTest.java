package me.ghui.v2er.network;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

public class SiteRequestInterceptorTest {

    @Test
    public void routesEveryRedirectBeforeTheTransportInterceptor() throws Exception {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        List<String> requested = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(new SiteRequestInterceptor(config))
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    requested.add(request.url().toString());
                    if (request.url().encodedPath().endsWith("/start")) {
                        return new Response.Builder()
                                .request(request)
                                .protocol(Protocol.HTTP_1_1)
                                .code(302)
                                .message("Found")
                                .header("Location",
                                        "https://www.v2ex.com/next?x=1")
                                .body(okhttp3.ResponseBody.create("", null))
                                .build();
                    }
                    return new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(okhttp3.ResponseBody.create("ok", null))
                            .build();
                })
                .build();

        Response response = client.newCall(new Request.Builder()
                .url("https://www.v2ex.com/start").build()).execute();
        try {
            assertEquals(200, response.code());
        } finally {
            response.close();
        }
        assertEquals(2, requested.size());
        assertEquals("https://mirror.example.com/proxy/start", requested.get(0));
        assertEquals("https://mirror.example.com/proxy/next?x=1", requested.get(1));
    }

    @Test
    public void keepsExternalRedirectOutsideMirror() throws Exception {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        List<String> requested = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false)
                .addInterceptor(new SiteRequestInterceptor(config))
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    requested.add(request.url().toString());
                    int code = requested.size() == 1 ? 302 : 200;
                    Response.Builder builder = new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(code)
                            .message("")
                            .body(okhttp3.ResponseBody.create("", null));
                    if (code == 302) {
                        builder.header("Location", "https://cdn.example.com/a");
                    }
                    return builder.build();
                })
                .build();

        Response response = client.newCall(new Request.Builder()
                .url("https://www.v2ex.com/start").build()).execute();
        response.close();
        assertEquals(2, requested.size());
        assertEquals("https://mirror.example.com/proxy/start", requested.get(0));
        assertEquals("https://cdn.example.com/a", requested.get(1));
    }

    @Test
    public void doesNotReplayOneShotBodyOn307() throws Exception {
        NetworkConfig config = NetworkConfig.defaults();
        List<String> requested = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false)
                .addInterceptor(new SiteRequestInterceptor(config))
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    requested.add(request.url().toString());
                    Response.Builder builder = new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(307)
                            .message("Temporary Redirect")
                            .header("Location", "https://www.v2ex.com/next")
                            .body(okhttp3.ResponseBody.create("", null));
                    return builder.build();
                })
                .build();
        RequestBody oneShot = new RequestBody() {
            @Override
            public MediaType contentType() {
                return MediaType.parse("text/plain");
            }

            @Override
            public void writeTo(BufferedSink sink) {
            }

            @Override
            public boolean isOneShot() {
                return true;
            }
        };

        Response response = client.newCall(new Request.Builder()
                .url("https://www.v2ex.com/start")
                .post(oneShot)
                .build()).execute();
        response.close();
        assertEquals(1, requested.size());
        assertEquals(307, response.code());
    }

    @Test
    public void keepsSubPathMirrorPrefixAcrossRedirectVariants() throws Exception {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        List<String> requested = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(new SiteRequestInterceptor(config))
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    requested.add(request.url().toString());
                    String location = null;
                    if (requested.size() == 1) {
                        location = "/proxy/t/2";
                    } else if (requested.size() == 2) {
                        location = "https://mirror.example.com/proxy/t/3";
                    } else if (requested.size() == 3) {
                        location = "/signin";
                    }
                    Response.Builder builder = new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(location == null ? 200 : 302)
                            .message("")
                            .body(okhttp3.ResponseBody.create("", null));
                    if (location != null) {
                        builder.header("Location", location);
                    }
                    return builder.build();
                })
                .build();

        Response response = client.newCall(new Request.Builder()
                .url("https://www.v2ex.com/t/1").build()).execute();
        response.close();

        assertEquals(4, requested.size());
        assertEquals("https://mirror.example.com/proxy/t/1", requested.get(0));
        assertEquals("https://mirror.example.com/proxy/t/2", requested.get(1));
        assertEquals("https://mirror.example.com/proxy/t/3", requested.get(2));
        assertEquals("https://mirror.example.com/proxy/signin", requested.get(3));
    }

    @Test
    public void stripsCredentialsAndRefererOnCrossOriginRedirect() throws Exception {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com/proxy", "");
        List<Headers> headers = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(new SiteRequestInterceptor(config))
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    headers.add(request.headers());
                    Response.Builder builder = new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(headers.size() == 1 ? 302 : 200)
                            .message("")
                            .body(okhttp3.ResponseBody.create("", null));
                    if (headers.size() == 1) {
                        builder.header("Location", "https://cdn.example.com/a");
                    }
                    return builder.build();
                })
                .build();

        Response response = client.newCall(new Request.Builder()
                .url("https://www.v2ex.com/start")
                .header("Authorization", "Bearer secret")
                .header("Origin", "https://www.v2ex.com")
                .header("Referer", "https://www.v2ex.com/previous")
                .header("Proxy-Authorization", "Basic proxy-secret")
                .header("Cookie", "A2=secret")
                .build()).execute();
        response.close();

        assertEquals(2, headers.size());
        assertNull(headers.get(1).get("Authorization"));
        assertNull(headers.get(1).get("Origin"));
        assertNull(headers.get(1).get("Referer"));
        assertNull(headers.get(1).get("Proxy-Authorization"));
        assertNull(headers.get(1).get("Cookie"));
    }

    @Test
    public void refusesHttpsToHttpRedirect() throws Exception {
        NetworkConfig config = NetworkConfig.defaults();
        List<String> requested = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(new SiteRequestInterceptor(config))
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    requested.add(request.url().toString());
                    return new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(302)
                            .message("")
                            .header("Location", "http://www.v2ex.com/next")
                            .body(okhttp3.ResponseBody.create("", null))
                            .build();
                })
                .build();

        try {
            client.newCall(new Request.Builder()
                    .url("https://www.v2ex.com/start").build()).execute();
            fail("Expected insecure redirect to be rejected");
        } catch (java.net.ProtocolException expected) {
            assertFalse(requested.isEmpty());
        }
        assertEquals(1, requested.size());
    }

    @Test
    public void preservesHeadMethodOn303() throws Exception {
        NetworkConfig config = NetworkConfig.defaults();
        List<String> methods = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .followRedirects(false)
                .followSslRedirects(false)
                .addInterceptor(new SiteRequestInterceptor(config))
                .addInterceptor(chain -> {
                    Request request = chain.request();
                    methods.add(request.method());
                    Response.Builder builder = new Response.Builder()
                            .request(request)
                            .protocol(Protocol.HTTP_1_1)
                            .code(methods.size() == 1 ? 303 : 200)
                            .message("")
                            .body(okhttp3.ResponseBody.create("", null));
                    if (methods.size() == 1) {
                        builder.header("Location", "https://www.v2ex.com/next");
                    }
                    return builder.build();
                })
                .build();

        Response response = client.newCall(new Request.Builder()
                .url("https://www.v2ex.com/start")
                .head()
                .build()).execute();
        response.close();

        assertEquals(2, methods.size());
        assertEquals("HEAD", methods.get(0));
        assertEquals("HEAD", methods.get(1));
    }
}
