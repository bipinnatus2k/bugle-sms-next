package dev.bipinnatus.messaging.core.rcs.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsContractLayoutTest {

    @Test
    fun providerLayout_isAppendOnlyAndAnchored() {
        assertEquals(
            listOf(
                "getContractVersion",
                "getContractLayout",
                "getProviderCaps",
                "attach",
                "detach",
                "startForSub",
                "stopForSub",
                "canServeSub",
                "sendText",
                "ackInboundMessages",
            ),
            RcsContractLayout.methodNames(IRcsProvider.Stub::class.java),
        )
    }

    @Test
    fun callbackLayout_isAppendOnlyAndAnchored() {
        assertEquals(
            listOf(
                "onRegistrationStateChanged",
                "onProvisioningStateChanged",
                "onIncomingMessage",
                "onMessageStatus",
                "onOtpRequired",
            ),
            RcsContractLayout.methodNames(IRcsProviderCallback.Stub::class.java),
        )
    }

    @Test
    fun localDigest_isStableAndNotNone() {
        val first = RcsContractLayout.localDigest()
        assertEquals(first, RcsContractLayout.localDigest())
        assertFalse(first.contains("none"))
    }
}
