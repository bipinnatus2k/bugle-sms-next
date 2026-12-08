package dev.bipinnatus.messaging.core.rcs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RcsCapabilityCacheTest {

    private var now = 0L
    private val cache = RcsCapabilityCache(clock = { now }, ttlMillis = 1_000)

    @Test
    fun unknownDestination_isSupportedByDefault() {
        assertFalse(cache.isUnsupported("+10086"))
    }

    @Test
    fun markUnsupported_expiresAfterTtl() {
        cache.markUnsupported("+10086")

        assertTrue(cache.isUnsupported("+10086"))

        now = 1_001
        assertFalse("entry must expire so a carrier change is retried", cache.isUnsupported("+10086"))
    }

    @Test
    fun markSupported_clearsLearnedFailure() {
        cache.markUnsupported("+10086")
        cache.markSupported("+10086")

        assertFalse(cache.isUnsupported("+10086"))
    }

    @Test
    fun clear_dropsAllEntries() {
        cache.markUnsupported("+1")
        cache.markUnsupported("+2")

        cache.clear()

        assertFalse(cache.isUnsupported("+1"))
        assertFalse(cache.isUnsupported("+2"))
    }
}
