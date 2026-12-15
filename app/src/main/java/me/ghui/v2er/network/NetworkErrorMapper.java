package me.ghui.v2er.network;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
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
        return map(error, AppUtils.isNetworkAvailable(),
                NetworkCallContext.currentConfig().proxyEnabled);
    }

    static GeneralError map(Throwable error, boolean networkAvailable) {
        return map(error, networkAvailable, false);
    }

    static GeneralError map(Throwable error, boolean networkAvailable, boolean proxyEnabled) {
        if (error instanceof GeneralError) {
            return (GeneralError) error;
        }
        if (error instanceof HttpException) {
            return mapHttp((HttpException) error);
        }
        if (!networkAvailable) {
            return new GeneralError(ResultCode.NETWORK_ERROR, "网络连接失败，请检查网络");
        }
        if (error instanceof UnknownHostException) {
            return new GeneralError(ResultCode.NETWORK_ERROR,
                    "域名解析失败，请检查网络或代理设置");
        }
        if (error instanceof ConnectException) {
            return new GeneralError(ResultCode.NETWORK_ERROR,
                    proxyEnabled ? "无法连接到服务器，请检查代理节点"
                            : "无法连接到服务器，请检查网络");
        }
        if (error instanceof SocketTimeoutException || isCallTimeout(error)) {
            return new GeneralError(ResultCode.NETWORK_ERROR,
                    proxyEnabled ? "请求超时，代理节点可能较慢，点击重试"
                            : "请求超时，请稍后重试");
        }
        if (error instanceof EOFException || error instanceof SSLException) {
            return new GeneralError(ResultCode.NETWORK_ERROR,
                    proxyEnabled ? "安全连接中断，请检查代理后重试"
                            : "安全连接中断，请稍后重试");
        }
        if (error instanceof IOException) {
            return new GeneralError(ResultCode.NETWORK_ERROR, "网络请求失败，请稍后重试");
        }
        return new GeneralError(ResultCode.NETWORK_ERROR, "服务异常，请稍后重试");
    }

    private static boolean isCallTimeout(Throwable error) {
        if (!(error instanceof InterruptedIOException)) {
            return false;
        }
        String message = error.getMessage();
        return message != null && message.toLowerCase(java.util.Locale.ROOT)
                .contains("timeout");
    }

    private static GeneralError mapHttp(HttpException error) {
        return mapHttp(error.code());
    }

    static GeneralError mapHttp(int code) {
        String message;
        if (code == 403) {
            message = "请求被站点拦截，请尝试切换节点后重试（403）";
        } else if (code == 404) {
            message = "请求的内容不存在（404）";
        } else if (code == 429) {
            message = "请求过于频繁，请稍后再试（429）";
        } else if (code == 503) {
            message = "请求被站点拦截，请尝试切换节点后重试（503）";
        } else if (code >= 500) {
            message = "服务器错误，请稍后重试（" + code + "）";
        } else {
            message = "请求失败，请稍后重试（" + code + "）";
        }
        return new GeneralError(code, message);
    }
}
