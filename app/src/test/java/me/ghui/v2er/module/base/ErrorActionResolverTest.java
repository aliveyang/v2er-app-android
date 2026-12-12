package me.ghui.v2er.module.base;

import org.junit.Test;

import me.ghui.v2er.network.GeneralError;
import me.ghui.v2er.network.ResultCode;

import static org.junit.Assert.assertEquals;

public class ErrorActionResolverTest {

    @Test
    public void mapsErrorCodesToActions() {
        assertEquals(ErrorActionResolver.Action.LOGIN_EXPIRED,
                ErrorActionResolver.resolve(new GeneralError(ResultCode.LOGIN_EXPIRED, "")));
        assertEquals(ErrorActionResolver.Action.LOGIN_EXPIRED,
                ErrorActionResolver.resolve(new GeneralError(ResultCode.LOGIN_NEEDED, "")));
        assertEquals(ErrorActionResolver.Action.REDIRECT_HOME,
                ErrorActionResolver.resolve(new GeneralError(ResultCode.REDIRECT_TO_HOME, "")));
        assertEquals(ErrorActionResolver.Action.TWO_STEP,
                ErrorActionResolver.resolve(new GeneralError(ResultCode.LOGIN_TWO_STEP, "")));
        assertEquals(ErrorActionResolver.Action.NETWORK,
                ErrorActionResolver.resolve(new GeneralError(ResultCode.NETWORK_ERROR, "")));
        assertEquals(ErrorActionResolver.Action.NETWORK,
                ErrorActionResolver.resolve(new GeneralError(500, "")));
        assertEquals(ErrorActionResolver.Action.NETWORK,
                ErrorActionResolver.resolve(new GeneralError(403, "")));
        assertEquals(ErrorActionResolver.Action.NETWORK,
                ErrorActionResolver.resolve(new GeneralError(404, "")));
        assertEquals(ErrorActionResolver.Action.NETWORK,
                ErrorActionResolver.resolve(new GeneralError(429, "")));
    }

    @Test
    public void nullErrorFallsBackToMessage() {
        assertEquals(ErrorActionResolver.Action.MESSAGE, ErrorActionResolver.resolve(null));
    }
}
