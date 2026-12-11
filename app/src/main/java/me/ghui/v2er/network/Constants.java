package me.ghui.v2er.network;

/**
 * Created by ghui on 25/03/2017.
 */

public interface Constants {
    String HTTPS_SCHEME = "https:";
    String HTTP_SCHEME = "http:";
    String MAIN_HOST_NAME = "www.v2ex.com";
    String LOGIN_HOST_NAME = "edge.v2ex.com";
    String BASE_URL = HTTPS_SCHEME + "//" + MAIN_HOST_NAME;
    String LOGIN_BASE_URL = HTTPS_SCHEME + "//" + LOGIN_HOST_NAME;
    String HOST_NAME = "v2ex.com";
    String PACKAGE_NAME = "me.ghui.v2ex";
}
