package dev.bipinnatus.messaging.core.rcs

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class RcsReconnectPolicyTest {

    @Test
    fun delaysFollowExponentialSequenceAndSaturate() {
        val policy = RcsReconnectPolicy(listOf(100L, 200L, 400L))

        assertEquals(100L, policy.nextDelayMillis())
        assertEquals(200L, policy.nextDelayMillis())
        assertEquals(400L, policy.nextDelayMillis())
        assertEquals("saturates at the longest step", 400L, policy.nextDelayMillis())
        assertEquals(4, policy.attempts())
    }

    @Test
    fun resetReturnsToShortestStep() {
        val policy = RcsReconnectPolicy(listOf(100L, 200L))
        policy.nextDelayMillis()
        policy.nextDelayMillis()

        policy.reset()

        assertEquals(100L, policy.nextDelayMillis())
    }
}

class RcsReconnectLoopTest {

    @Test
    fun retriesWithBackoffUntilConnectSucceeds_thenResetsPolicy() = runTest {
        val policy = RcsReconnectPolicy(listOf(100L, 200L, 400L))
        var attempts = 0
        val loop = RcsReconnectLoop(
            scope = backgroundScope,
            policy = policy,
            connect = {
                attempts += 1
                attempts >= 3
            },
        )

        loop.start()

        advanceTimeBy(99)
        runCurrent()
        assertEquals(0, attempts)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, attempts)
        advanceTimeBy(200)
        runCurrent()
        assertEquals(2, attempts)
        advanceTimeBy(400)
        runCurrent()
        assertEquals(3, attempts)
        assertEquals("a successful handshake resets the backoff", 0, policy.attempts())
    }

    @Test
    fun stopsWhenProviderIsNoLongerInstalled() = runTest {
        val policy = RcsReconnectPolicy(listOf(100L, 200L))
        var attempts = 0
        var terminal = false
        val loop = RcsReconnectLoop(
            scope = backgroundScope,
            policy = policy,
            connect = {
                attempts += 1
                terminal = true
                false
            },
            shouldStop = { terminal },
        )

        loop.start()
        advanceTimeBy(100)
        runCurrent()
        advanceTimeBy(10_000)
        runCurrent()

        assertEquals("no retries after NOT_INSTALLED", 1, attempts)
    }

    @Test
    fun startTwice_runsASingleLoop() = runTest {
        val policy = RcsReconnectPolicy(listOf(100L))
        var attempts = 0
        val loop = RcsReconnectLoop(
            scope = backgroundScope,
            policy = policy,
            connect = {
                attempts += 1
                false
            },
            shouldStop = { false },
        )

        loop.start()
        loop.start()
        advanceTimeBy(100)
        runCurrent()

        assertEquals(1, attempts)
    }
}
