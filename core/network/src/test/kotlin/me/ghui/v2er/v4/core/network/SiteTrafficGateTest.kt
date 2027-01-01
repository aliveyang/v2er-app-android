package me.ghui.v2er.v4.core.network

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.ghui.v2er.v4.core.forum.ForumError
import me.ghui.v2er.v4.core.forum.SiteId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class SiteTrafficGateTest {

    @Test
    fun withReadPermit_capsConcurrencyPerSite_andIsolatesSites() = runTest {
        val gate = SiteTrafficGate(clock = { 0L })
        val release = CompletableDeferred<Unit>()
        val entered = AtomicInteger(0)
        val jobs = (1..4).map {
            launch {
                gate.withReadPermit(SiteId.V2EX) {
                    entered.incrementAndGet()
                    release.await()
                }
            }
        }
        runCurrent()
        assertEquals(SiteTrafficGate.DEFAULT_MAX_CONCURRENT_READS, entered.get())

        val fifthEntered = CompletableDeferred<Unit>()
        launch {
            gate.withReadPermit(SiteId.V2EX) { fifthEntered.complete(Unit) }
        }
        val otherSiteEntered = CompletableDeferred<Unit>()
        launch {
            gate.withReadPermit(SiteId.LINUX_DO) { otherSiteEntered.complete(Unit) }
        }
        runCurrent()
        assertFalse(fifthEntered.isCompleted)
        assertTrue(otherSiteEntered.isCompleted)

        release.complete(Unit)
        advanceUntilIdle()
        assertTrue(fifthEntered.isCompleted)
        jobs.forEach { it.join() }
    }

    @Test
    fun withWriteAction_coalescesSameActionKey_withoutBlockingOtherActionsOrSites() = runTest {
        val gate = SiteTrafficGate(clock = { 0L })
        val release = CompletableDeferred<String>()
        val calls = AtomicInteger(0)
        val results = mutableListOf<String>()

        val jobs = (1..3).map {
            launch {
                val result = gate.withWriteAction(SiteId.V2EX, "reply:42") {
                    calls.incrementAndGet()
                    release.await()
                }
                results += result
            }
        }
        runCurrent()
        assertEquals(1, calls.get())

        val otherAction = CompletableDeferred<String>()
        launch {
            otherAction.complete(
                gate.withWriteAction(SiteId.V2EX, "reply:43") { "other-action" },
            )
        }
        val otherSite = CompletableDeferred<String>()
        launch {
            otherSite.complete(
                gate.withWriteAction(SiteId.LINUX_DO, "reply:42") { "other-site" },
            )
        }
        runCurrent()
        assertEquals("other-action", otherAction.await())
        assertEquals("other-site", otherSite.await())
        assertEquals(1, calls.get())

        release.complete("done")
        advanceUntilIdle()
        jobs.forEach { it.join() }
        assertEquals(1, calls.get())
        assertEquals(3, results.size)
        assertTrue(results.all { it == "done" })
    }

    @Test
    fun withWriteAction_followerRetriesWhenLeaderIsCancelled() = runTest {
        val gate = SiteTrafficGate(clock = { 0L })
        val attempts = AtomicInteger(0)
        val leaderStarted = CompletableDeferred<Unit>()
        val leaderGate = CompletableDeferred<Unit>()
        val leader = launch {
            gate.withWriteAction(SiteId.V2EX, "like:1") {
                if (attempts.incrementAndGet() == 1) {
                    leaderStarted.complete(Unit)
                    leaderGate.await()
                    "leader"
                } else {
                    "unexpected"
                }
            }
        }
        runCurrent()
        leaderStarted.await()

        val followerResult = CompletableDeferred<String>()
        val follower = launch {
            val value = gate.withWriteAction(SiteId.V2EX, "like:1") {
                val attempt = attempts.incrementAndGet()
                if (attempt == 2) "follower" else "unexpected"
            }
            followerResult.complete(value)
        }
        runCurrent()
        leader.cancel()
        advanceUntilIdle()

        assertEquals("follower", followerResult.await())
        assertEquals(2, attempts.get())
        leader.join()
        follower.join()
    }

    @Test
    fun rateLimit_explicitRetryAfter_isClampedAndIsolatedPerSite() {
        val now = 10_000L
        val gate = SiteTrafficGate(clock = { now })
        val explicitSite = SiteId("explicit")

        assertEquals(1L, gate.recordRateLimit(explicitSite, retryAfterSeconds = 0L))
        assertEquals(1L, gate.remainingCooldownSeconds(explicitSite))
        assertEquals(120L, gate.recordRateLimit(explicitSite, retryAfterSeconds = 999L))
        assertEquals(120L, gate.remainingCooldownSeconds(explicitSite))
        assertEquals(30L, gate.recordRateLimit(explicitSite, retryAfterSeconds = 30L))
        assertEquals(120L, gate.remainingCooldownSeconds(explicitSite))

        assertEquals(0L, gate.remainingCooldownSeconds(SiteId.V2EX))
        gate.checkNotCoolingDown(SiteId.V2EX)
    }

    @Test
    fun rateLimit_defaultBackoff_isExponential_andRecordSuccessResets() {
        var now = 20_000L
        val gate = SiteTrafficGate(clock = { now })

        assertEquals(15L, gate.recordRateLimit(SiteId.V2EX))
        assertEquals(15L, gate.remainingCooldownSeconds(SiteId.V2EX))
        val error = runCatching { gate.checkNotCoolingDown(SiteId.V2EX) }.exceptionOrNull()
        assertTrue(error is ForumError.RateLimited)
        assertEquals(15L, (error as ForumError.RateLimited).retryAfterSeconds)
        assertEquals(SiteId.V2EX, error.siteId)

        now += 5_000L
        assertEquals(10L, gate.remainingCooldownSeconds(SiteId.V2EX))
        // Repeat hits inside the active cooldown window return the remaining cooldown without
        // escalating consecutiveHits or extending the deadline.
        assertEquals(10L, gate.recordRateLimit(SiteId.V2EX))
        assertEquals(10L, gate.remainingCooldownSeconds(SiteId.V2EX))
        // An in-flight success that predates the 429 must not clear the new cooldown.
        gate.recordSuccess(SiteId.V2EX)
        assertEquals(10L, gate.remainingCooldownSeconds(SiteId.V2EX))

        now += 10_000L
        assertEquals(0L, gate.remainingCooldownSeconds(SiteId.V2EX))
        gate.checkNotCoolingDown(SiteId.V2EX)
        assertEquals(30L, gate.recordRateLimit(SiteId.V2EX))
        now += 30_000L
        assertEquals(60L, gate.recordRateLimit(SiteId.V2EX))
        now += 60_000L
        assertEquals(120L, gate.recordRateLimit(SiteId.V2EX))
        now += 120_000L
        assertEquals(120L, gate.recordRateLimit(SiteId.V2EX))

        now += 120_000L
        assertEquals(0L, gate.remainingCooldownSeconds(SiteId.V2EX))
        gate.checkNotCoolingDown(SiteId.V2EX)

        gate.recordSuccess(SiteId.V2EX)
        assertEquals(15L, gate.recordRateLimit(SiteId.V2EX))
    }

    @Test
    fun rateLimit_concurrentHitsInsideActiveWindow_doNotEscalateCooldown() {
        val now = 30_000L
        val gate = SiteTrafficGate(clock = { now })

        val first = gate.recordRateLimit(SiteId.V2EX)
        assertEquals(15L, first)
        // Four concurrent callers observe the same active window; only the first hit counts.
        repeat(3) {
            val seconds = gate.recordRateLimit(SiteId.V2EX)
            assertEquals(15L, seconds)
        }
        assertEquals(15L, gate.remainingCooldownSeconds(SiteId.V2EX))

        // Explicit longer Retry-After may still extend the active deadline.
        assertEquals(60L, gate.recordRateLimit(SiteId.V2EX, retryAfterSeconds = 60L))
        assertEquals(60L, gate.remainingCooldownSeconds(SiteId.V2EX))
    }

    @Test
    fun withWriteAction_failureRemovesInFlight_andAllowsImmediateRetry() = runTest {
        val gate = SiteTrafficGate(clock = { 0L })
        val calls = AtomicInteger(0)

        val failure = runCatching {
            gate.withWriteAction(SiteId.V2EX, "reply:9") {
                calls.incrementAndGet()
                throw IllegalStateException("boom")
            }
        }.exceptionOrNull()
        assertTrue(failure is IllegalStateException)

        val retried = gate.withWriteAction(SiteId.V2EX, "reply:9") {
            calls.incrementAndGet()
            "ok"
        }
        assertEquals("ok", retried)
        assertEquals(2, calls.get())
    }

    @Test
    fun parseRetryAfterSeconds_convertsUnixEpochRateLimitResetToDeltaSeconds() {
        val nowMs = 1_735_700_000_000L
        val resetEpochSeconds = (nowMs / 1_000L) + 7L
        val parsed = SiteTrafficGate.parseRetryAfterSeconds(
            headers = mapOf("X-RateLimit-Reset" to resetEpochSeconds.toString()),
            nowMs = nowMs,
        )
        assertEquals(7L, parsed)
    }

    @Test
    fun withWriteAction_leaderTimeoutDoesNotTriggerFollowerDuplicateSubmit() = runTest {
        val gate = SiteTrafficGate(clock = { 0L })
        val calls = AtomicInteger(0)
        val leaderEntered = kotlinx.coroutines.CompletableDeferred<Unit>()

        val leader = async {
            runCatching {
                gate.withWriteAction(SiteId.V2EX, "reply:timeout") {
                    calls.incrementAndGet()
                    leaderEntered.complete(Unit)
                    kotlinx.coroutines.withTimeout(10L) {
                        kotlinx.coroutines.delay(1_000L)
                    }
                    "never"
                }
            }
        }
        leaderEntered.await()
        val follower = async {
            runCatching {
                gate.withWriteAction(SiteId.V2EX, "reply:timeout") {
                    calls.incrementAndGet()
                    "duplicate"
                }
            }
        }

        val leaderResult = leader.await()
        val followerResult = follower.await()
        assertTrue(leaderResult.exceptionOrNull() is kotlinx.coroutines.TimeoutCancellationException)
        assertTrue(followerResult.exceptionOrNull() is kotlinx.coroutines.TimeoutCancellationException)
        assertEquals(1, calls.get())
    }
}
