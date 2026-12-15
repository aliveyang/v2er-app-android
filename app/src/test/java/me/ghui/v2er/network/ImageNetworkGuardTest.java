package me.ghui.v2er.network;

import org.junit.Test;

import okhttp3.HttpUrl;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ImageNetworkGuardTest {

    @Test
    public void allowsStandardPortsAndExactConfiguredMirrorOrigin() {
        NetworkConfig config = new NetworkConfig(false, NetworkConfig.ProxyType.HTTP,
                "", 0, "https://mirror.example.com:8443/v2ex", "");

        assertTrue(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://cdn.example.com/a.png"), config));
        assertTrue(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://mirror.example.com:8443/v2ex/a.png"), config));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://mirror.example.com:9443/a.png"), config));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("http://mirror.example.com:8443/a.png"), config));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://cdn.example.com:8443/a.png"), config));
    }

    @Test
    public void blocksPrivateLiteralsAndLocalHostNames() {
        NetworkConfig defaults = NetworkConfig.defaults();

        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://127.0.0.1/a.png"), defaults));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://192.168.1.20/a.png"), defaults));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://localhost/a.png"), defaults));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://255.255.255.255/a.png"), defaults));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://198.18.0.1/a.png"), defaults));
        assertFalse(ImageNetworkGuard.isSafeUrl(
                HttpUrl.parse("https://[::1]/a.png"), defaults));
    }
}
