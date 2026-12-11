package me.ghui.v2er.network;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ImageNetworkGuardTest {

    @Test
    public void allowsPublicImageHosts() {
        assertTrue(ImageNetworkGuard.isSafeUrl("https://i.v2ex.co/a.png"));
        assertTrue(ImageNetworkGuard.isSafeUrl("http://8.8.8.8/a.png"));
        assertTrue(ImageNetworkGuard.isSafeUrl("https://example.com./a.png"));
        assertTrue(ImageNetworkGuard.isSafeUrl("https://www.youtube.com/embed/x"));
    }

    @Test
    public void blocksLocalAndPrivateHosts() {
        assertFalse(ImageNetworkGuard.isSafeUrl("http://127.0.0.1/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://169.254.169.254/latest/meta-data"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://192.168.1.1/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://10.0.0.1/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://[::1]/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://[::ffff:127.0.0.1]/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://localhost/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://foo.local/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://localhost.localdomain/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://100.64.0.1/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://0.1.2.3/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://2130706433/a.png"));
        assertFalse(ImageNetworkGuard.isSafeUrl("http://0x7f000001/a.png"));
    }

    @Test
    public void blocksUnsafeUrlParts() {
        assertFalse(ImageNetworkGuard.isSafeUrl("https://example.com:6379/a.png"));
    }
}
