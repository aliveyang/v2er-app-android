package me.ghui.v2er.network;

import org.junit.Test;

import okhttp3.Request;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public class HttpClientFactoryTest {

    @Test
    public void addsDefaultUserAgentOnlyWhenMissing() {
        Request empty = new Request.Builder().url("https://v2ex.com").build();
        Request filled = new Request.Builder()
                .url("https://v2ex.com")
                .header(HttpClientFactory.UA_KEY, "custom-agent")
                .build();

        assertEquals("custom-agent",
                HttpClientFactory.withUserAgent(filled).header(HttpClientFactory.UA_KEY));
        assertEquals(HttpClientFactory.WAP_USER_AGENT,
                HttpClientFactory.withUserAgent(empty).header(HttpClientFactory.UA_KEY));
    }

    @Test
    public void exposesDistinctPresetTimeouts() {
        assertTrue(HttpClientFactory.API_TIMEOUT_SECONDS > 0);
        assertTrue(HttpClientFactory.IMAGE_TIMEOUT_SECONDS > 0);
        assertNotNull(HttpClientFactory.WEB_USER_AGENT);
    }
}
