package dev.bipinnatus.messaging.arch

import dev.bipinnatus.messaging.arch.selfcheck.SelfChecks
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppSelfCheckTest {
    @Test
    fun selfChecksAllPass() = runBlocking {
        val results = SelfChecks.run(RuntimeEnvironment.getApplication())
        val failed = results.filter { !it.passed }
        assertTrue("self checks failed: $failed", failed.isEmpty())
        assertTrue("expected at least 8 checks, got ${results.size}", results.size >= 8)
    }
}
