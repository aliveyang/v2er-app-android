package me.ghui.v2er.network;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

public class APIServiceTest {

    @Test
    public void redactsFormSecrets() {
        assertEquals("password=<REDACTED>&x=1",
                APIService.redactSensitiveLog("password=abc&x=1"));
        assertEquals("access_token=<REDACTED>&x=1",
                APIService.redactSensitiveLog("access_token=abc&x=1"));
        assertEquals("notcode=abc",
                APIService.redactSensitiveLog("notcode=abc"));
    }

    @Test
    public void redactsJsonSecrets() {
        assertEquals("{\"code\":<REDACTED>}",
                APIService.redactSensitiveLog("{\"code\":\"123456\"}"));
        assertEquals("{\"once\":<REDACTED>}",
                APIService.redactSensitiveLog("{\"once\":12345}"));
        assertEquals("{\"password\":<REDACTED>}",
                APIService.redactSensitiveLog("{\"password\":\"a\\\"b\"}"));
    }

    @Test
    public void redactsHtmlOnceFields() {
        assertEquals("<input name=\"once\" value=\"<REDACTED>\">",
                APIService.redactSensitiveLog("<input name=\"once\" value=\"abc\">"));
        assertEquals("<input value=\"<REDACTED>\" name=\"code\">",
                APIService.redactSensitiveLog("<input value=\"abc\" name=\"code\">"));
        assertEquals("<input name=\"csrf_token\" value=\"<REDACTED>\">",
                APIService.redactSensitiveLog(
                        "<input name=\"csrf_token\" value=\"abc\">"));
    }

    @Test
    public void redactsRandomSignInPasswordField() {
        String body = "POST https://edge.v2ex.com/signin\n"
                + "f0123456789abcdef0123456789abcde=plain-password&next=/mission/daily";
        String redacted = APIService.redactSignInBody(body);
        assertFalse(redacted.contains("plain-password"));
        assertEquals(body.replace("plain-password", "<REDACTED>").replace(
                "/mission/daily", "<REDACTED>"), redacted);
    }

    @Test
    public void redactsSignInBodyLinesWithoutUrlContext() {
        String line = "f0123456789=plain-password&next=/mission/daily";
        assertEquals("f0123456789=<REDACTED>&next=<REDACTED>",
                APIService.redactLogLine(line, true));
        assertEquals(line, APIService.redactLogLine(line, false));
    }
}
