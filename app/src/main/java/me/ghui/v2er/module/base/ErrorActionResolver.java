package me.ghui.v2er.module.base;

import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.ResultCode;

/**
 * Maps a {@link GeneralError} to a single UI action. Keeping this mapping pure
 * makes the error branches testable without Android dependencies.
 */
public final class ErrorActionResolver {

    public enum Action {
        LOGIN_EXPIRED,
        REDIRECT_HOME,
        TWO_STEP,
        NETWORK,
        MESSAGE
    }

    private ErrorActionResolver() {
    }

    public static Action resolve(GeneralError error) {
        if (error == null) {
            return Action.MESSAGE;
        }
        switch (error.getErrorCode()) {
            case ResultCode.LOGIN_EXPIRED:
            case ResultCode.LOGIN_NEEDED:
                return Action.LOGIN_EXPIRED;
            case ResultCode.REDIRECT_TO_HOME:
                return Action.REDIRECT_HOME;
            case ResultCode.LOGIN_TWO_STEP:
                return Action.TWO_STEP;
            case ResultCode.NETWORK_ERROR:
                return Action.NETWORK;
            default:
                if (error.getErrorCode() >= 400) {
                    return Action.NETWORK;
                }
                return Action.MESSAGE;
        }
    }
}
