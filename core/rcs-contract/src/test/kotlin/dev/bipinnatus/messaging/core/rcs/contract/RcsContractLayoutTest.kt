package dev.bipinnatus.messaging.core.rcs.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RcsContractLayoutTest {

    /**
     * Locks the positional AIDL layout against the frozen production copy. Insert/delete/
     * reorder flips this red while the wire is still compilable — the intended prompt to
     * either append (and bump [RcsContract.VERSION]) or consciously break the contract.
     */
    @Test
    fun providerLayout_matchesFrozenV1() {
        assertEquals(
            RcsContractLayout.PROVIDER_V1,
            RcsContractLayout.methodNames(IRcsProvider.Stub::class.java),
        )
    }

    @Test
    fun callbackLayout_matchesFrozenV1() {
        assertEquals(
            RcsContractLayout.CALLBACK_V1,
            RcsContractLayout.methodNames(IRcsProviderCallback.Stub::class.java),
        )
    }

    @Test
    fun localLayout_isAnchoredToFrozenV1() {
        assertEquals(
            RcsContractLayout.Layout(RcsContractLayout.PROVIDER_V1, RcsContractLayout.CALLBACK_V1),
            RcsContractLayout.localLayout(),
        )
    }

    @Test
    fun encodeDecode_roundTrips() {
        val layout = RcsContractLayout.Layout(
            providerMethods = RcsContractLayout.PROVIDER_V1,
            callbackMethods = RcsContractLayout.CALLBACK_V1,
        )
        assertEquals(layout, RcsContractLayout.decode(RcsContractLayout.encode(layout)))
    }

    @Test
    fun decode_rejectsMalformedOrEmptyDescriptors() {
        assertNull(RcsContractLayout.decode(null))
        assertNull(RcsContractLayout.decode(""))
        assertNull(RcsContractLayout.decode("provider=a,b"))
        assertNull(RcsContractLayout.decode("provider=;callback=b"))
        assertNull(RcsContractLayout.decode("garbage"))
    }

    @Test
    fun negotiate_acceptsOlderProviderPrefix_newAppKnowsAppendedMethod() {
        val local = RcsContractLayout.Layout(
            providerMethods = RcsContractLayout.PROVIDER_V1 + "submitOtp",
            callbackMethods = RcsContractLayout.CALLBACK_V1 + "onTosRequired",
        )
        val remote = localLayoutV1()

        val negotiation = RcsContractLayout.negotiate(remote, local)

        assertNotNull(negotiation)
        assertEquals(RcsContractLayout.PROVIDER_V1, negotiation!!.providerMethods)
        assertEquals(RcsContractLayout.CALLBACK_V1, negotiation.callbackMethods)
        assertTrue(negotiation.supportsProviderMethod("sendText"))
        assertFalse(negotiation.supportsProviderMethod("submitOtp"))
        assertFalse(negotiation.supportsCallbackMethod("onTosRequired"))
    }

    @Test
    fun negotiate_acceptsNewerProviderAppend_oldAppIgnoresUnknownTail() {
        val remote = RcsContractLayout.Layout(
            providerMethods = RcsContractLayout.PROVIDER_V1 + "submitOtp",
            callbackMethods = RcsContractLayout.CALLBACK_V1 + "onTosRequired",
        )

        val negotiation = RcsContractLayout.negotiate(remote, localLayoutV1())

        assertNotNull(negotiation)
        assertEquals(RcsContractLayout.PROVIDER_V1, negotiation!!.providerMethods)
        assertEquals(RcsContractLayout.CALLBACK_V1, negotiation.callbackMethods)
        assertFalse(negotiation.supportsProviderMethod("submitOtp"))
    }

    @Test
    fun negotiate_rejectsInsertedMethod() {
        val remote = RcsContractLayout.Layout(
            providerMethods = listOf("getContractVersion", "injected", "getContractLayout"),
            callbackMethods = RcsContractLayout.CALLBACK_V1,
        )
        assertNull(RcsContractLayout.negotiate(remote, localLayoutV1()))
    }

    @Test
    fun negotiate_rejectsReorderedMethods() {
        val reordered = RcsContractLayout.PROVIDER_V1.toMutableList().apply {
            val first = removeAt(0)
            add(1, first)
        }
        val remote = RcsContractLayout.Layout(
            providerMethods = reordered,
            callbackMethods = RcsContractLayout.CALLBACK_V1,
        )
        assertNull(RcsContractLayout.negotiate(remote, localLayoutV1()))
    }

    @Test
    fun negotiate_rejectsMissingOrSilentSide() {
        assertNull(RcsContractLayout.negotiate(null, localLayoutV1()))
        assertNull(
            RcsContractLayout.negotiate(
                RcsContractLayout.Layout(emptyList(), RcsContractLayout.CALLBACK_V1),
                localLayoutV1(),
            ),
        )
    }

    @Test
    fun negotiatedVersion_takesMinimumAndClampsNegative() {
        assertEquals(1, RcsContractLayout.negotiatedVersion(remoteVersion = 1))
        assertEquals(0, RcsContractLayout.negotiatedVersion(remoteVersion = 0))
        assertEquals(
            0,
            RcsContractLayout.negotiatedVersion(remoteVersion = 99, localVersion = -1),
        )
    }

    private fun localLayoutV1() = RcsContractLayout.Layout(
        providerMethods = RcsContractLayout.PROVIDER_V1,
        callbackMethods = RcsContractLayout.CALLBACK_V1,
    )
}
