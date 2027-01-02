package me.ghui.v2er.v3.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

class CoreModelTest {

    @Test
    fun suspendRunCatching_rethrowsCancellationAndCapturesRegularFailure() {
        assertEquals(42, suspendRunCatching { 42 }.getOrNull())

        val failed = suspendRunCatching { throw IllegalStateException("boom") }
        assertTrue(failed.isFailure)
        assertEquals("boom", failed.exceptionOrNull()?.message)

        try {
            suspendRunCatching { throw CancellationException("cancelled") }
            fail("Expected CancellationException to propagate")
        } catch (c: CancellationException) {
            assertEquals("cancelled", c.message)
        }
    }

    @Test
    fun networkExitConfig_validatesProxyPortBoundaries() {
        assertFalse(NetworkExitConfig(proxyEnabled = false, proxyHost = "127.0.0.1", proxyPort = 7897).hasValidProxy)
        assertFalse(NetworkExitConfig(proxyEnabled = true, proxyHost = "  ", proxyPort = 7897).hasValidProxy)
        assertFalse(NetworkExitConfig(proxyEnabled = true, proxyHost = "127.0.0.1", proxyPort = 0).hasValidProxy)
        assertFalse(NetworkExitConfig(proxyEnabled = true, proxyHost = "127.0.0.1", proxyPort = 65536).hasValidProxy)
        assertTrue(NetworkExitConfig(proxyEnabled = true, proxyHost = "127.0.0.1", proxyPort = 1).hasValidProxy)
        assertTrue(NetworkExitConfig(proxyEnabled = true, proxyHost = "127.0.0.1", proxyPort = 65535).hasValidProxy)
    }

    @Test
    fun homeTab_fromKeyFallsBackToAll() {
        assertEquals(HomeTab.TECH, HomeTab.fromKey("tech"))
        assertEquals(HomeTab.ALL, HomeTab.fromKey("non-existent-tab"))
    }
}
