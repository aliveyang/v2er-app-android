package me.ghui.v2er.network;

import java.io.IOException;
import java.net.ConnectException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;

import javax.net.ssl.SSLException;

import me.ghui.v2er.util.AppUtils;
import retrofit2.HttpException;

/**
 * Maps transport and HTTP failures to user-facing Chinese messages.
 */
public final class NetworkErrorMapper {

    private NetworkErrorMapper() {
    }

    public static GeneralError map(Throwable error) {
        return map(error, AppUtils.isNetworkAvailable());
    }

    static GeneralError map(Throwable error, boolean networkAvailable) {
        if (error instanceof GeneralError) {
            return (GeneralError) error;
        }
        if (error instanceof HttpException) {
            return mapHttp((HttpException) error);
        }
        if (!networkAvailable) {
            return new GeneralError(ResultCode.NETWORK_ERROR, "网络连接失败，请检查网络");
        }
        if (error instanceof UnknownHostException || error instanceof ConnectException) {
            return new GeneralError(ResultCode.NETWORK_ERROR, "网络连接失败，请检查网络");
        }
        if (error instanceof SocketTimeoutException) {
            return new GeneralError(ResultCode.NETWORK_ERROR, "连接超时，请稍后重试");
        }
        if (error instanceof SSLException) {
            return new GeneralError(ResultCode.NETWORK_ERROR, "安全连接失败，请检查网络环境");
        }
        if (error instanceof IOException) {
            return new GeneralError(ResultCode.NETWORK_ERROR, "网络请求失败，请稍后重试");
        }
        return new GeneralError(ResultCode.NETWORK_ERROR, "服务异常，请稍后重试");
    }

    private static GeneralError mapHttp(HttpException error) {
        return mapHttp(error.code());
    }

    static GeneralError mapHttp(int code) {
        String message;
        if (code == 403) {
            message = "请求被拒绝，请稍后重试（403）";
        } else if (code == 404) {
            message = "请求的内容不存在（404）";
        } else if (code == 429) {
            message = "请求过于频繁，请稍后重试（429）";
        } else if (code >= 500) {
            message = "服务器错误，请稍后重试（" + code + "）";
        } else {
            message = "请求失败，请稍后重试（" + code + "）";
        }
        return new GeneralError(code, message);
    }
}
